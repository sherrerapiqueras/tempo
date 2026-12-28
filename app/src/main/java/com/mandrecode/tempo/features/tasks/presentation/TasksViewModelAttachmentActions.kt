package com.mandrecode.tempo.features.tasks.presentation

import androidx.annotation.StringRes
import androidx.lifecycle.viewModelScope
import com.mandrecode.tempo.R
import com.mandrecode.tempo.features.tasks.domain.model.AttachmentImportResult
import com.mandrecode.tempo.features.tasks.domain.model.TaskAttachment
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Keeps the open editor's attachments in step with the database while a saved task is being
 * edited, whichever way the editor was opened (list, notification, Focus). A new task has nothing
 * saved to follow; its attachments are the ones picked into the form.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun TasksViewModel.observeEditedTaskAttachments() {
    viewModelScope.launch {
        // Keyed on the editor session too: reopening the task already being edited (from its
        // notification, say) replaces the form with an empty list, and only a fresh subscription
        // fills it again — the rows themselves have not changed, so Room has nothing new to emit.
        uiState
            .map { state ->
                val form = state.taskForm
                val sub = form.subtaskEditor
                if (sub != null) {
                    sub.editorSessionId to sub.editingSubtask?.id
                } else {
                    form.editorSessionId to form.editingTask?.id
                }
            }.distinctUntilChanged()
            .flatMapLatest { (sessionId, taskId) ->
                if (taskId == null) {
                    emptyFlow()
                } else {
                    taskAttachmentRepository.observeAttachments(taskId).map { Triple(sessionId, taskId, it) }
                }
            }.collect { (sessionId, taskId, attachments) ->
                mutableUiState.update { state ->
                    val form = state.taskForm
                    val sub = form.subtaskEditor
                    when {
                        sub != null && sub.editorSessionId == sessionId && sub.editingSubtask?.id == taskId -> {
                            state.copy(
                                taskForm =
                                    form.copy(
                                        subtaskEditor = sub.copy(attachments = attachments.toPersistentList()),
                                    ),
                            )
                        }

                        sub == null && form.editorSessionId == sessionId && form.editingTask?.id == taskId -> {
                            state.copy(taskForm = form.copy(attachments = attachments.toPersistentList()))
                        }

                        else -> {
                            state
                        }
                    }
                }
            }
    }
}

/**
 * Copies each picked file in. On a saved task it is attached at once, like every other edit made
 * there; on a new task it waits in the form until the task is saved.
 */
internal fun TasksViewModel.addAttachments(uris: List<String>) {
    if (uris.isEmpty()) return
    val initialForm = uiState.value.taskForm
    val targetSubtaskSessionId = initialForm.subtaskEditor?.editorSessionId
    val activeSessionId = targetSubtaskSessionId ?: initialForm.editorSessionId
    clearAttachmentErrors()
    viewModelScope.launch {
        val imported = mutableListOf<TaskAttachment>()
        var tooLarge = 0
        var unreadable = 0
        uris.forEach { uri ->
            when (val result = importAttachment(uri)) {
                is AttachmentImportResult.Imported -> imported += result.attachment
                AttachmentImportResult.TooLarge -> tooLarge++
                AttachmentImportResult.Unreadable -> unreadable++
            }
        }

        val form = uiState.value.taskForm
        val attachFailed =
            applyImportedAttachments(
                form = form,
                imported = imported,
                targetSubtaskSessionId = targetSubtaskSessionId,
                activeSessionId = activeSessionId,
            )

        // Every kind of rejection is reported: a pick with an oversized file and an unreadable
        // one names both, rather than the second going unmentioned.
        val problems =
            buildList {
                if (tooLarge > 0) add(R.string.msg_attachment_too_large)
                if (unreadable > 0 || attachFailed) add(R.string.msg_attachment_failed)
            }
        reportAttachmentProblems(activeSessionId, problems)
    }
}

private suspend fun TasksViewModel.applyImportedAttachments(
    form: TasksContract.TaskFormState,
    imported: List<TaskAttachment>,
    targetSubtaskSessionId: Long?,
    activeSessionId: Long,
): Boolean {
    val sub = form.subtaskEditor
    val currentActiveSessionId = sub?.editorSessionId ?: form.editorSessionId
    val editingTaskId = if (targetSubtaskSessionId != null) sub?.editingSubtask?.id else form.editingTask?.id
    return when {
        // The editor (or subtask pane) closed, or another one opened, while the files were copying.
        !form.isVisible || currentActiveSessionId != activeSessionId -> {
            imported.forEach { discardQuietly(it) }
            false
        }

        editingTaskId != null -> {
            !attachPendingAttachments(imported, editingTaskId)
        }

        targetSubtaskSessionId != null && sub != null -> {
            appendDraftSubtaskAttachments(targetSubtaskSessionId, imported)
            false
        }

        else -> {
            mutableUiState.update {
                val attachments = (it.taskForm.attachments + imported).toPersistentList()
                it.copy(taskForm = it.taskForm.copy(attachments = attachments))
            }
            false
        }
    }
}

private fun TasksViewModel.appendDraftSubtaskAttachments(
    targetSubtaskSessionId: Long,
    imported: List<TaskAttachment>,
) {
    mutableUiState.update { state ->
        val currentForm = state.taskForm
        val currentSub = currentForm.subtaskEditor ?: return@update state
        if (currentSub.editorSessionId != targetSubtaskSessionId) return@update state
        val attachments = (currentSub.attachments + imported).toPersistentList()
        val updatedDrafts =
            currentSub.editingDraftTempId?.let { tempId ->
                currentForm.draftSubtasks
                    .map { draft -> if (draft.tempId == tempId) draft.copy(attachments = attachments) else draft }
                    .toPersistentList()
            } ?: currentForm.draftSubtasks
        state.copy(
            taskForm =
                currentForm.copy(
                    draftSubtasks = updatedDrafts,
                    subtaskEditor = currentSub.copy(attachments = attachments),
                ),
        )
    }
}

/**
 * Shows [problems] inside the editor that asked, when it is still open; otherwise — it closed while
 * files were copying — as snackbars, which by then are visible.
 */
private suspend fun TasksViewModel.reportAttachmentProblems(
    activeSessionId: Long,
    @StringRes problems: List<Int>,
) {
    if (problems.isEmpty()) return
    val form = uiState.value.taskForm
    val sub = form.subtaskEditor
    when {
        form.isVisible && sub != null && sub.editorSessionId == activeSessionId -> {
            mutableUiState.update {
                it.copy(
                    taskForm =
                        it.taskForm.copy(
                            subtaskEditor = sub.copy(attachmentErrors = problems.toPersistentList()),
                        ),
                )
            }
        }

        form.isVisible && sub == null && form.editorSessionId == activeSessionId -> {
            mutableUiState.update {
                it.copy(taskForm = it.taskForm.copy(attachmentErrors = problems.toPersistentList()))
            }
        }

        else -> {
            problems.forEach { showSnackbar(it) }
        }
    }
}

private fun TasksViewModel.clearAttachmentErrors() {
    mutableUiState.update { state ->
        val form = state.taskForm
        val sub = form.subtaskEditor
        when {
            sub != null && sub.attachmentErrors.isNotEmpty() -> {
                state.copy(taskForm = form.copy(subtaskEditor = sub.copy(attachmentErrors = persistentListOf())))
            }

            sub == null && form.attachmentErrors.isNotEmpty() -> {
                state.copy(taskForm = form.copy(attachmentErrors = persistentListOf()))
            }

            else -> {
                state
            }
        }
    }
}

private suspend fun TasksViewModel.importAttachment(uri: String): AttachmentImportResult =
    try {
        taskAttachmentRepository.importFile(uri)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        AttachmentImportResult.Unreadable
    }

internal fun TasksViewModel.removeAttachment(attachment: TaskAttachment) {
    val form = uiState.value.taskForm
    val activeSessionId = form.subtaskEditor?.editorSessionId ?: form.editorSessionId
    clearAttachmentErrors()
    viewModelScope.launch {
        if (attachment.isSaved) {
            try {
                taskAttachmentRepository.remove(attachment)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                reportAttachmentProblems(activeSessionId, listOf(R.string.msg_attachment_remove_failed))
            }
        } else {
            mutableUiState.update { state ->
                val currentForm = state.taskForm
                val sub = currentForm.subtaskEditor
                if (sub != null) {
                    val remaining = sub.attachments.filterNot { a -> a == attachment }.toPersistentList()
                    val updatedDrafts =
                        sub.editingDraftTempId?.let { tempId ->
                            currentForm.draftSubtasks
                                .map { draft ->
                                    if (draft.tempId == tempId) draft.copy(attachments = remaining) else draft
                                }.toPersistentList()
                        } ?: currentForm.draftSubtasks
                    state.copy(
                        taskForm =
                            currentForm.copy(
                                draftSubtasks = updatedDrafts,
                                subtaskEditor = sub.copy(attachments = remaining),
                            ),
                    )
                } else {
                    state.copy(
                        taskForm =
                            currentForm.copy(
                                attachments =
                                    currentForm.attachments
                                        .filterNot { a -> a == attachment }
                                        .toPersistentList(),
                            ),
                    )
                }
            }
            discardQuietly(attachment)
        }
    }
}

/** An unsaved copy that cannot be deleted now is an orphan, and the next start prunes it. */
internal suspend fun TasksViewModel.discardQuietly(attachment: TaskAttachment) {
    try {
        taskAttachmentRepository.discard(attachment)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // Nothing for the user to do about it.
    }
}

/**
 * Attaches files to a saved task: picked into a new task's form before it existed, or straight
 * into one being edited. A failed insert is never thrown at the user; it returns `false` for the
 * caller to report where the user is looking.
 */
internal suspend fun TasksViewModel.attachPendingAttachments(
    pending: List<TaskAttachment>,
    taskId: Long,
): Boolean {
    if (pending.isEmpty()) return true
    return try {
        taskAttachmentRepository.attach(pending, taskId)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }
}

internal fun TasksViewModel.onAttachmentOpenFailed() {
    val form = uiState.value.taskForm
    val activeSessionId = form.subtaskEditor?.editorSessionId ?: form.editorSessionId
    clearAttachmentErrors()
    viewModelScope.launch { reportAttachmentProblems(activeSessionId, listOf(R.string.msg_attachment_no_app)) }
}
