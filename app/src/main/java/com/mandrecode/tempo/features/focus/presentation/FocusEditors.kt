package com.mandrecode.tempo.features.focus.presentation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mandrecode.tempo.core.ui.adaptive.SheetPlacement
import com.mandrecode.tempo.core.ui.util.rememberFrozenWhileHidden
import com.mandrecode.tempo.features.tasks.presentation.TaskEditor
import com.mandrecode.tempo.features.tasks.presentation.TasksContract
import com.mandrecode.tempo.features.tasks.presentation.TasksViewModel
import com.mandrecode.tempo.features.tasks.presentation.components.dialogs.DeleteTaskConfirmDialog
import com.mandrecode.tempo.features.tasks.presentation.shareTaskText

/**
 * The task editor, opened from Focus without leaving it.
 *
 * Focus reuses the Tasks editor and a separate instance of its view model, so validation,
 * auto-save and deletion behave exactly as they do in Tasks. The view model is created on the
 * first edit rather than with the screen, so simply looking at your day costs nothing.
 *
 * [placement] is where the screen shows it: docked beside the agenda on a large window, as in
 * Tasks (#502), otherwise a bottom sheet. [dismissRequestKey] closes a docked editor through its
 * guarded dismiss when the open task's card is tapped again. [isRequested] goes false while the
 * pane slides out holding the last target, so asking for that same task again still reopens it.
 */
@Composable
internal fun FocusTaskEditor(
    target: FocusContract.TaskEditorTarget,
    onDismiss: () -> Unit,
    placement: SheetPlacement,
    dismissRequestKey: Int,
    isRequested: Boolean = true,
    collectShareEffects: Boolean = false,
    viewModel: TasksViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val currentOnDismiss by rememberUpdatedState(onDismiss)

    if (collectShareEffects) {
        val context = LocalContext.current
        LaunchedEffect(viewModel) {
            viewModel.uiEffect.collect { effect ->
                if (effect is TasksContract.UiEffect.ShareTask) {
                    context.shareTaskText(subject = effect.subject, text = effect.text)
                }
            }
        }
    }

    // Opened once per target, not once per composition. The view model outlives a configuration
    // change but this composable does not, and asking it to open again would reset the form the
    // user is half-way through — and the session its draft is saved under.
    var openedFor by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(target, isRequested) {
        if (!isRequested) return@LaunchedEffect
        val key = target.editorKey()
        if (openedFor == key && viewModel.uiState.value.taskForm.isVisible) return@LaunchedEffect
        openedFor = key
        viewModel.onEvent(
            when (target) {
                is FocusContract.TaskEditorTarget.Existing -> {
                    TasksContract.UiEvent.ShowTaskDialog(task = target.task)
                }
            },
        )
    }

    // The sheet closing is the editor closing — Focus tracks the same thing its own way, and both
    // have to agree or a second tap on the item would open nothing. Only after it has actually
    // opened: the form is not visible yet on the first composition, and reporting that as a
    // dismissal would close the editor before it appeared.
    DismissWhenClosed(isOpen = uiState.taskForm.isVisible, onClose = currentOnDismiss)

    // The docked sheet resets the form the instant dismissal is requested, before the pane's own
    // slide-out finishes; holding the last open state stops the exiting pane from going blank.
    val shownState =
        rememberFrozenWhileHidden(
            uiState,
            isLive = uiState.taskForm.isVisible || placement != SheetPlacement.DockedPane,
        )
    if (shownState.taskForm.isVisible) {
        TaskEditor(
            uiState = shownState,
            onEvent = viewModel::onEvent,
            placement = placement,
            dismissRequestKey = dismissRequestKey,
        )
    }

    if (uiState.showDeleteTaskConfirmationDialog && uiState.taskToDelete != null) {
        DeleteTaskConfirmDialog(
            onCancelDeleteTask = { viewModel.onEvent(TasksContract.UiEvent.CancelDeleteTask) },
            onConfirmDeleteTask = { viewModel.onEvent(TasksContract.UiEvent.ConfirmDeleteTask(it)) },
            taskToDelete = uiState.taskToDelete,
            subtasksCount = uiState.taskToDeleteSubtasksCount,
        )
    }
}

/** Which editor a target opens, stable across recreation (a task's id, not its contents). */
private fun FocusContract.TaskEditorTarget.editorKey(): String =
    when (this) {
        is FocusContract.TaskEditorTarget.Existing -> "task:${task.id}"
    }

/** Reports [onClose] the first time [isOpen] goes true and back to false, never before. */
@Composable
private fun DismissWhenClosed(
    isOpen: Boolean,
    onClose: () -> Unit,
) {
    val state =
        remember {
            object {
                var hasOpened = false
                var lastIsOpen: Boolean? = null
            }
        }
    val currentOnClose by rememberUpdatedState(onClose)
    SideEffect {
        if (state.lastIsOpen != isOpen) {
            state.lastIsOpen = isOpen
            if (isOpen) {
                state.hasOpened = true
            } else if (state.hasOpened) {
                currentOnClose()
            }
        }
    }
}
