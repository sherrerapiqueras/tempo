package com.mandrecode.tempo.features.tasks.presentation

import androidx.lifecycle.viewModelScope
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.domain.model.ScheduleResult
import com.mandrecode.tempo.core.domain.util.TitleDescriptionValidationResult
import com.mandrecode.tempo.core.domain.util.ValidationUtils
import com.mandrecode.tempo.features.tasks.domain.model.Task
import com.mandrecode.tempo.features.tasks.domain.usecase.CreateTaskUseCase
import com.mandrecode.tempo.features.tasks.domain.usecase.UpdateTaskUseCase
import com.mandrecode.tempo.features.tasks.presentation.TasksContract.SubtaskEditorState
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal fun TasksViewModel.openSubtaskEditor(
    subtask: Task,
    parentTitle: String,
    parentDescription: String,
    parentCategoryId: Long,
) {
    stashParentDraft(parentTitle, parentDescription, parentCategoryId)
    val sessionId = ++nextEditorSessionId
    mutableUiState.update { state ->
        state.copy(
            taskForm =
                state.taskForm.copy(
                    subtaskEditor =
                        SubtaskEditorState(
                            editorSessionId = sessionId,
                            enteredFromParent = true,
                            editingSubtask = subtask,
                            title = subtask.title,
                            description = subtask.description,
                            priority = subtask.priority,
                            reminderDate = subtask.reminderDate,
                            isCompleted = subtask.isCompleted,
                        ),
                ),
        )
    }
}

internal fun TasksViewModel.openDraftSubtaskEditor(
    draftTempId: Long,
    parentTitle: String,
    parentDescription: String,
    parentCategoryId: Long,
) {
    val draft =
        mutableUiState.value.taskForm.draftSubtasks
            .firstOrNull { it.tempId == draftTempId } ?: return
    stashParentDraft(parentTitle, parentDescription, parentCategoryId)
    val sessionId = ++nextEditorSessionId
    mutableUiState.update { state ->
        state.copy(
            taskForm =
                state.taskForm.copy(
                    subtaskEditor =
                        SubtaskEditorState(
                            editorSessionId = sessionId,
                            enteredFromParent = true,
                            editingDraftTempId = draft.tempId,
                            title = draft.title,
                            description = draft.description,
                            priority = draft.priority,
                            reminderDate = draft.reminderDate,
                            isCompleted = draft.isCompleted,
                            attachments = draft.attachments,
                        ),
                ),
        )
    }
}

internal fun TasksViewModel.openNewSubtaskEditor(
    parentTitle: String,
    parentDescription: String,
    parentCategoryId: Long,
) {
    stashParentDraft(parentTitle, parentDescription, parentCategoryId)
    val sessionId = ++nextEditorSessionId
    mutableUiState.update { state ->
        state.copy(
            taskForm =
                state.taskForm.copy(
                    subtaskEditor = SubtaskEditorState(editorSessionId = sessionId, enteredFromParent = true),
                ),
        )
    }
}

internal fun TasksViewModel.returnToParentTask() {
    val subtaskEditor = mutableUiState.value.taskForm.subtaskEditor ?: return
    val isUnsavedNewSubtask = subtaskEditor.editingSubtask == null && subtaskEditor.editingDraftTempId == null
    if (isUnsavedNewSubtask && subtaskEditor.attachments.isNotEmpty()) {
        val attachmentsToDiscard = subtaskEditor.attachments
        viewModelScope.launch { attachmentsToDiscard.forEach { discardQuietly(it) } }
    }
    mutableUiState.update { state ->
        state.copy(taskForm = state.taskForm.copy(subtaskEditor = null))
    }
}

internal fun TasksViewModel.saveSubtask(
    title: String,
    description: String,
    autoSave: Boolean,
) {
    val form = mutableUiState.value.taskForm
    val subtaskEditor = form.subtaskEditor ?: return
    val validation = ValidationUtils.validateTitleAndDescription(title, description)
    if (applySubtaskValidationError(validation)) return

    val editingSubtask = subtaskEditor.editingSubtask
    when {
        editingSubtask != null -> {
            saveExistingSubtask(editingSubtask, subtaskEditor, title, description, autoSave)
        }

        form.editingTask != null -> {
            saveNewSubtaskForPersistedParent(
                parentTask = form.editingTask,
                categoryId = form.draftCategoryId ?: form.editingTask.categoryId,
                subtaskEditor = subtaskEditor,
                title = title,
                description = description,
            )
        }

        else -> {
            saveDraftSubtask(subtaskEditor, title, description, autoSave)
        }
    }
}

private fun TasksViewModel.saveExistingSubtask(
    editingSubtask: Task,
    subtaskEditor: SubtaskEditorState,
    title: String,
    description: String,
    autoSave: Boolean,
) {
    val updated =
        if (editingSubtask.isCompleted) {
            editingSubtask.copy(title = title, description = description)
        } else {
            editingSubtask.copy(
                title = title,
                description = description,
                priority = subtaskEditor.priority,
                reminderDate = subtaskEditor.reminderDate,
            )
        }
    launchSubtaskAction(R.string.msg_task_update_failed) {
        applySaveExistingSubtaskResult(updated, autoSave, updateTaskUseCase(updated))
    }
}

private suspend fun TasksViewModel.applySaveExistingSubtaskResult(
    updated: Task,
    autoSave: Boolean,
    result: UpdateTaskUseCase.Result,
) {
    when (result) {
        is UpdateTaskUseCase.Result.ValidationError -> {
            showSnackbar(result.type.toSubtaskValidationMessageResId())
        }

        is UpdateTaskUseCase.Result.Forbidden -> {
            showSnackbar(R.string.msg_viewer_read_only)
        }

        is UpdateTaskUseCase.Result.Success -> {
            mutableUiState.update { state ->
                val currentSub = state.taskForm.subtaskEditor
                if (currentSub?.editingSubtask?.id == updated.id) {
                    val nextSub =
                        if (autoSave) {
                            currentSub.copy(
                                editingSubtask = updated,
                                title = updated.title,
                                description = updated.description,
                            )
                        } else {
                            null
                        }
                    state.copy(taskForm = state.taskForm.copy(subtaskEditor = nextSub))
                } else {
                    state
                }
            }
            when {
                result.scheduleResult is ScheduleResult.PermissionError -> {
                    requestReminderPermission()
                    showSnackbar(R.string.msg_permission_needed)
                }

                result.scheduleResult is ScheduleResult.Failure -> {
                    showSnackbar(R.string.msg_task_updated_failed_scheduling)
                }

                !autoSave -> {
                    showSnackbar(R.string.msg_task_updated_success)
                }
            }
        }
    }
}

private fun TasksViewModel.saveNewSubtaskForPersistedParent(
    parentTask: Task,
    categoryId: Long,
    subtaskEditor: SubtaskEditorState,
    title: String,
    description: String,
) {
    val newSubtask =
        Task(
            title = title,
            description = description,
            categoryId = categoryId,
            priority = subtaskEditor.priority,
            reminderDate = subtaskEditor.reminderDate,
            parentTaskId = parentTask.id,
            sectionId = null,
        )
    val pendingAttachments = subtaskEditor.attachments
    launchSubtaskAction(R.string.msg_task_add_failed) {
        when (val result = createTaskUseCase(newSubtask)) {
            is CreateTaskUseCase.Result.ValidationError -> {
                showSnackbar(result.type.toSubtaskValidationMessageResId())
            }

            is CreateTaskUseCase.Result.Forbidden -> {
                showSnackbar(R.string.msg_viewer_read_only)
            }

            is CreateTaskUseCase.Result.Success -> {
                if (!attachPendingAttachments(pendingAttachments, result.taskId)) {
                    showSnackbar(R.string.msg_attachment_failed)
                }
                expandTask(parentTask.id)
                mutableUiState.update { state ->
                    state.copy(taskForm = state.taskForm.copy(subtaskEditor = null))
                }
                showSnackbar(
                    subtaskAddMessageResId(
                        result.scheduleResult,
                        result.reminderAdvanced,
                        result.pastReminderWontFire,
                    ),
                )
            }
        }
    }
}

private fun TasksViewModel.stashParentDraft(
    parentTitle: String,
    parentDescription: String,
    parentCategoryId: Long,
) {
    mutableUiState.update { state ->
        state.copy(
            taskForm =
                state.taskForm.copy(
                    draftTitle = parentTitle,
                    draftDescription = parentDescription,
                    draftCategoryId = parentCategoryId,
                ),
        )
    }
}

private fun TasksViewModel.applySubtaskValidationError(validationResult: TitleDescriptionValidationResult): Boolean {
    val (titleError, descriptionError) =
        when (validationResult) {
            TitleDescriptionValidationResult.TitleEmpty -> R.string.task_title_required to null
            TitleDescriptionValidationResult.TitleTooLong -> R.string.error_task_title_too_long to null
            TitleDescriptionValidationResult.DescriptionTooLong -> null to R.string.error_task_description_too_long
            TitleDescriptionValidationResult.Valid -> return false
        }
    mutableUiState.update { state ->
        val sub = state.taskForm.subtaskEditor ?: return@update state
        state.copy(
            taskForm =
                state.taskForm.copy(
                    subtaskEditor = sub.copy(titleError = titleError, descriptionError = descriptionError),
                ),
        )
    }
    return true
}
