package com.mandrecode.tempo.features.tasks.presentation.components.cards

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mandrecode.tempo.core.domain.model.Priority
import com.mandrecode.tempo.core.ui.components.CardGroupPosition
import com.mandrecode.tempo.core.ui.components.ConnectedCardGap
import com.mandrecode.tempo.core.ui.theme.TempoTheme
import com.mandrecode.tempo.features.tasks.domain.model.Task
import kotlinx.datetime.LocalDateTime

private val sampleSubtasks =
    listOf(
        Task(
            id = 1L,
            title = "Review budgets",
            description = "Q2",
            isCompleted = true,
            completedAt = LocalDateTime(2026, 12, 27, 9, 0),
            parentTaskId = 10L,
        ),
        Task(
            id = 2L,
            title = "Attach architecture PDF",
            description = "Draft v2",
            priority = Priority.HIGH,
            reminderDate = LocalDateTime(2026, 12, 29, 10, 0),
            hasAttachments = true,
            parentTaskId = 10L,
        ),
        Task(
            id = 3L,
            title = "Send final summary",
            description = "",
            priority = Priority.LOW,
            parentTaskId = 10L,
        ),
    )

@Preview(name = "Connected Reorderable - Light", device = "id:pixel_9")
@Preview(name = "Connected Reorderable - Dark", device = "id:pixel_9", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun SubtaskItemConnectedReorderablePreview() {
    TempoTheme {
        val haptic = LocalHapticFeedback.current
        Surface(modifier = Modifier.padding(16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(ConnectedCardGap)) {
                sampleSubtasks.forEachIndexed { index, subtask ->
                    SubtaskItem(
                        subtask = subtask,
                        onToggleCompletion = {},
                        onEdit = {},
                        haptic = haptic,
                        groupPosition = CardGroupPosition.of(index, sampleSubtasks.size),
                        reorderable = true,
                    )
                }
            }
        }
    }
}

@Preview(name = "Connected Static - Light", device = "id:pixel_9")
@Composable
private fun SubtaskItemConnectedStaticPreview() {
    TempoTheme {
        val haptic = LocalHapticFeedback.current
        Surface(modifier = Modifier.padding(16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(ConnectedCardGap)) {
                sampleSubtasks.forEachIndexed { index, subtask ->
                    SubtaskItem(
                        subtask = subtask,
                        onToggleCompletion = {},
                        onEdit = {},
                        haptic = haptic,
                        groupPosition = CardGroupPosition.of(index, sampleSubtasks.size),
                        reorderable = false,
                    )
                }
            }
        }
    }
}

@Preview(name = "Single Item - Light", device = "id:pixel_9")
@Composable
private fun SubtaskItemSinglePreview() {
    TempoTheme {
        val haptic = LocalHapticFeedback.current
        Surface(modifier = Modifier.padding(16.dp)) {
            SubtaskItem(
                subtask = sampleSubtasks[1],
                onToggleCompletion = {},
                onEdit = {},
                haptic = haptic,
                groupPosition = CardGroupPosition.SINGLE,
                reorderable = false,
            )
        }
    }
}
