package com.mandrecode.tempo.features.tasks.presentation.components

import android.content.res.Configuration
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mandrecode.tempo.core.domain.model.Priority
import com.mandrecode.tempo.core.ui.theme.TempoTheme
import com.mandrecode.tempo.features.tasks.domain.model.Task
import com.mandrecode.tempo.features.tasks.domain.model.TaskAttachment
import com.mandrecode.tempo.features.tasks.presentation.TasksContract
import kotlinx.collections.immutable.persistentListOf
import kotlinx.datetime.LocalDateTime

private val previewSubtasks =
    listOf(
        Task(
            id = 101L,
            title = "Review budgets with team",
            description = "Check Q2 numbers",
            isCompleted = true,
            completedAt = LocalDateTime(2026, 12, 27, 10, 0),
            parentTaskId = 1L,
        ),
        Task(
            id = 102L,
            title = "Prepare architecture slides",
            description = "Include sync diagrams",
            priority = Priority.HIGH,
            reminderDate = LocalDateTime(2026, 12, 29, 9, 30),
            hasAttachments = true,
            parentTaskId = 1L,
        ),
        Task(
            id = 103L,
            title = "Send final notes to client",
            description = "",
            priority = Priority.LOW,
            parentTaskId = 1L,
        ),
    )

private val previewNoOpActions =
    TaskSubtaskSectionActions(
        onAddSubtask = {},
        onOpenSubtask = {},
        onToggleSubtask = {},
        onReorderSubtasks = { _, _, _ -> },
        onOpenDraftSubtask = {},
        onToggleDraftSubtask = {},
        onReorderDraftSubtasks = { _, _ -> },
    )

@Preview(name = "Empty - Light", device = "id:pixel_9")
@Preview(name = "Empty - Dark", device = "id:pixel_9", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun TaskBottomSheetSubtasksEmptyPreview() {
    TempoTheme {
        Surface(modifier = Modifier.padding(16.dp)) {
            TaskBottomSheetSubtasksSection(
                subtasks = emptyList(),
                draftSubtasks = emptyList(),
                isParentCompleted = false,
                actions = previewNoOpActions,
            )
        }
    }
}

@Preview(name = "Single - Light", device = "id:pixel_9")
@Composable
private fun TaskBottomSheetSubtasksSinglePreview() {
    TempoTheme {
        Surface(modifier = Modifier.padding(16.dp)) {
            TaskBottomSheetSubtasksSection(
                subtasks = previewSubtasks.take(1),
                draftSubtasks = emptyList(),
                isParentCompleted = false,
                actions = previewNoOpActions,
            )
        }
    }
}

@Preview(name = "Populated - Light", device = "id:pixel_9")
@Preview(name = "Populated - Dark", device = "id:pixel_9", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun TaskBottomSheetSubtasksPopulatedPreview() {
    TempoTheme {
        Surface(modifier = Modifier.padding(16.dp)) {
            TaskBottomSheetSubtasksSection(
                subtasks = previewSubtasks,
                draftSubtasks = emptyList(),
                isParentCompleted = false,
                actions = previewNoOpActions,
            )
        }
    }
}

@Preview(name = "Completed Parent - Light", device = "id:pixel_9")
@Composable
private fun TaskBottomSheetSubtasksCompletedParentPreview() {
    TempoTheme {
        Surface(modifier = Modifier.padding(16.dp)) {
            TaskBottomSheetSubtasksSection(
                subtasks = previewSubtasks,
                draftSubtasks = emptyList(),
                isParentCompleted = true,
                actions = previewNoOpActions,
            )
        }
    }
}

@Preview(name = "Drafts - Light", device = "id:pixel_9")
@Composable
private fun TaskBottomSheetSubtasksDraftsPreview() {
    TempoTheme {
        Surface(modifier = Modifier.padding(16.dp)) {
            TaskBottomSheetSubtasksSection(
                subtasks = emptyList(),
                draftSubtasks =
                    listOf(
                        TasksContract.SubtaskDraft(
                            tempId = 1L,
                            title = "Draft initial assets",
                            priority = Priority.MEDIUM,
                            attachments =
                                persistentListOf(
                                    TaskAttachment(
                                        displayName = "brief.pdf",
                                        mimeType = "application/pdf",
                                        sizeBytes = 1024L,
                                        storedName = "brief.pdf",
                                    ),
                                ),
                        ),
                        TasksContract.SubtaskDraft(
                            tempId = 2L,
                            title = "Confirm launch checklist",
                        ),
                    ),
                isParentCompleted = false,
                actions = previewNoOpActions,
            )
        }
    }
}
