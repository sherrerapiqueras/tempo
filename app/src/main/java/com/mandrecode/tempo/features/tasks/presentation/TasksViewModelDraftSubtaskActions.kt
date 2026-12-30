package com.mandrecode.tempo.features.tasks.presentation

import androidx.annotation.StringRes
import androidx.lifecycle.viewModelScope
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.domain.model.ScheduleResult
import com.mandrecode.tempo.core.ui.util.toUserFacingMessage
import com.mandrecode.tempo.features.tasks.domain.model.DraftSubtask
import com.mandrecode.tempo.features.tasks.domain.model.Task
import com.mandrecode.tempo.features.tasks.domain.model.TaskAttachment
import com.mandrecode.tempo.features.tasks.domain.usecase.CreateTaskUseCase
import com.mandrecode.tempo.features.tasks.domain.usecase.CreateTaskWithSubtasksUseCase
import com.mandrecode.tempo.features.tasks.presentation.TasksContract.SubtaskDraft
import com.mandrecode.tempo.features.tasks.presentation.TasksContract.SubtaskEditorState
import com.mandrecode.tempo.features.tasks.presentation.TasksContract.TaskFormState
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal fun TasksViewModel.saveDraftSubtask(
    subtaskEditor: SubtaskEditorState,
    title: String,
    description: String,
    autoSave: Boolean,
) {
    mutableUiState.update { state ->
        val form = state.taskForm
        val existingTempId = subtaskEditor.editingDraftTempId
        val trimmedTitle = title.trim()
        val trimmedDescription = description.trim()
        val updatedDrafts =
            if (existingTempId != null) {
                form.draftSubtasks.map { draft ->
                    if (draft.tempId == existingTempId) {
                        draft.copy(
                            title = trimmedTitle,
                            description = trimmedDescription,
                            priority = subtaskEditor.priority,
                            reminderDate = subtaskEditor.reminderDate,
                            isCompleted = subtaskEditor.isCompleted,
                            attachments = subtaskEditor.attachments,
                        )
                    } else {
                        draft
                    }
                }
            } else {
                form.draftSubtasks +
                    SubtaskDraft(
                        tempId = nextDraftSubtaskTempId++,
                        title = trimmedTitle,
                        description = trimmedDescription,
                        priority = subtaskEditor.priority,
                        reminderDate = subtaskEditor.reminderDate,
                        isCompleted = subtaskEditor.isCompleted,
                        attachments = subtaskEditor.attachments,
                    )
            }
        val nextSubtaskEditor =
            if (autoSave && existingTempId != null) {
                subtaskEditor.copy(title = trimmedTitle, description = trimmedDescription)
            } else {
                null
            }
        state.copy(
            taskForm =
                form.copy(
                    draftSubtasks = updatedDrafts.toPersistentList(),
                    subtaskEditor = nextSubtaskEditor,
                ),
        )
    }
}

internal fun TasksViewModel.toggleDraftSubtaskCompletion(tempId: Long) {
    mutableUiState.update { state ->
        val form = state.taskForm
        val updatedDrafts =
            form.draftSubtasks.map { draft ->
                if (draft.tempId == tempId) draft.copy(isCompleted = !draft.isCompleted) else draft
            }
        val updatedSubtaskEditor =
            form.subtaskEditor?.let { sub ->
                if (sub.editingDraftTempId == tempId) sub.copy(isCompleted = !sub.isCompleted) else sub
            }
        state.copy(
            taskForm =
                form.copy(
                    draftSubtasks = updatedDrafts.toPersistentList(),
                    subtaskEditor = updatedSubtaskEditor,
                ),
        )
    }
}

internal fun TasksViewModel.reorderDraftSubtasks(
    fromIndex: Int,
    toIndex: Int,
) {
    mutableUiState.update { state ->
        val drafts = state.taskForm.draftSubtasks
        if (fromIndex !in drafts.indices || toIndex !in drafts.indices || fromIndex == toIndex) {
            return@update state
        }
        val mutable = drafts.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)
        state.copy(taskForm = state.taskForm.copy(draftSubtasks = mutable.toPersistentList()))
    }
}

internal fun TasksViewModel.deleteDraftSubtask(tempId: Long) {
    val draft =
        mutableUiState.value.taskForm.draftSubtasks
            .firstOrNull { it.tempId == tempId } ?: return
    val attachmentsToDiscard = draft.attachments
    mutableUiState.update { state ->
        val form = state.taskForm
        state.copy(
            taskForm =
                form.copy(
                    draftSubtasks = form.draftSubtasks.filterNot { it.tempId == tempId }.toPersistentList(),
                    subtaskEditor = if (form.subtaskEditor?.editingDraftTempId == tempId) null else form.subtaskEditor,
                ),
        )
    }
    if (attachmentsToDiscard.isNotEmpty()) {
        viewModelScope.launch { attachmentsToDiscard.forEach { discardQuietly(it) } }
    }
}

internal fun TasksViewModel.addTaskWithDraftSubtasks(
    parentTask: Task,
    parentPendingAttachments: List<TaskAttachment>,
    draftSubtasks: List<SubtaskDraft>,
) {
    val domainDrafts =
        draftSubtasks.map { draft ->
            DraftSubtask(
                title = draft.title,
                description = draft.description,
                priority = draft.priority,
                reminderDate = draft.reminderDate,
                isCompleted = draft.isCompleted,
                pendingAttachments = draft.attachments,
            )
        }
    launchSubtaskAction(R.string.msg_task_add_failed) {
        when (val result = createTaskWithSubtasksUseCase(parentTask, parentPendingAttachments, domainDrafts)) {
            is CreateTaskWithSubtasksUseCase.Result.ValidationError -> {
                showSnackbar(result.type.toSubtaskValidationMessageResId())
            }

            is CreateTaskWithSubtasksUseCase.Result.Forbidden -> {
                mutableUiState.update { it.copy(taskForm = TaskFormState()) }
                showSnackbar(R.string.msg_viewer_read_only)
            }

            is CreateTaskWithSubtasksUseCase.Result.Success -> {
                val messageResId =
                    subtaskAddMessageResId(
                        result.scheduleResult,
                        result.reminderAdvanced,
                        result.pastReminderWontFire,
                    )
                mutableUiState.update { it.copy(taskForm = TaskFormState()) }
                showSnackbar(messageResId)
            }
        }
    }
}

internal fun TasksViewModel.discardUnsavedAttachmentsForClosedForm(form: TaskFormState) {
    val toDiscard =
        buildList {
            if (form.editingTask == null) {
                addAll(form.attachments.filterNot { it.isSaved })
                form.draftSubtasks.forEach { draft -> addAll(draft.attachments.filterNot { it.isSaved }) }
            }
            val sub = form.subtaskEditor
            if (sub != null && sub.editingSubtask == null) {
                addAll(sub.attachments.filterNot { it.isSaved })
            }
        }.distinctBy { it.storedName }
    if (toDiscard.isNotEmpty()) {
        viewModelScope.launch { toDiscard.forEach { discardQuietly(it) } }
    }
}

internal fun TasksViewModel.launchSubtaskAction(
    @StringRes errorMessageResId: Int,
    block: suspend () -> Unit,
) {
    viewModelScope.launch {
        runCatching { block() }.onFailure { error ->
            if (error is CancellationException) throw error
            showSnackbar(errorMessageResId, listOf(error.toUserFacingMessage()))
        }
    }
}

internal fun TasksViewModel.subtaskAddMessageResId(
    scheduleResult: ScheduleResult,
    reminderAdvanced: Boolean,
    pastReminderWontFire: Boolean,
): Int =
    when {
        scheduleResult is ScheduleResult.PermissionError -> {
            requestReminderPermission()
            R.string.msg_permission_needed
        }

        scheduleResult is ScheduleResult.Failure -> {
            R.string.msg_task_added_failed_scheduling
        }

        reminderAdvanced -> {
            R.string.msg_task_added_reminder_advanced
        }

        pastReminderWontFire -> {
            R.string.msg_task_added_past_reminder
        }

        else -> {
            R.string.msg_task_added_success
        }
    }

internal fun CreateTaskUseCase.ValidationErrorType.toSubtaskValidationMessageResId(): Int =
    when (this) {
        CreateTaskUseCase.ValidationErrorType.TITLE_EMPTY -> R.string.task_title_required
        CreateTaskUseCase.ValidationErrorType.TITLE_TOO_LONG -> R.string.error_task_title_too_long
        CreateTaskUseCase.ValidationErrorType.DESCRIPTION_TOO_LONG -> R.string.error_task_description_too_long
    }
