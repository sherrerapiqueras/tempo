package com.mandrecode.tempo.features.tasks.presentation.components

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mandrecode.tempo.core.domain.model.Priority
import com.mandrecode.tempo.core.ui.theme.TempoTheme
import com.mandrecode.tempo.features.tasks.domain.model.Category

private val inboxCategory = Category(id = 1L, name = "Inbox", icon = "inbox", isDefault = true)
private val workCategory = Category(id = 2L, name = "Work", color = "color_m3_blue", icon = "work")

private val emptySummary =
    TaskMetadataSummaryData(
        category = inboxCategory,
        sectionName = null,
        priority = null,
        formattedReminder = null,
        hasPeriodicity = false,
        attachmentsCount = 0,
    )

private val partialSummary =
    TaskMetadataSummaryData(
        category = workCategory,
        sectionName = null,
        priority = Priority.MEDIUM,
        formattedReminder = null,
        hasPeriodicity = false,
        attachmentsCount = 0,
    )

private val fullSummary =
    TaskMetadataSummaryData(
        category = workCategory,
        sectionName = "Sprint 14",
        priority = Priority.HIGH,
        formattedReminder = "Today, 18:00",
        hasPeriodicity = true,
        attachmentsCount = 2,
    )

@Preview(name = "Collapsed States - Light", device = "id:pixel_9")
@Preview(name = "Collapsed States - Dark", device = "id:pixel_9", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun TaskMetadataCollapsedStatesPreview() {
    TempoTheme {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TaskMetadataCollapsibleSection(
                    summary = emptySummary,
                    isExpanded = false,
                    attachmentErrors = emptyList(),
                    onExpandedChange = {},
                    content = {},
                )
                TaskMetadataCollapsibleSection(
                    summary = partialSummary,
                    isExpanded = false,
                    attachmentErrors = emptyList(),
                    onExpandedChange = {},
                    content = {},
                )
                TaskMetadataCollapsibleSection(
                    summary = fullSummary,
                    isExpanded = false,
                    attachmentErrors = emptyList(),
                    onExpandedChange = {},
                    content = {},
                )
            }
        }
    }
}

@Preview(name = "Expanded - Light", device = "id:pixel_9")
@Preview(name = "Expanded - Dark", device = "id:pixel_9", uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun TaskMetadataExpandedPreview() {
    TempoTheme {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(modifier = Modifier.padding(16.dp)) {
                TaskMetadataCollapsibleSection(
                    summary = fullSummary,
                    isExpanded = true,
                    attachmentErrors = emptyList(),
                    onExpandedChange = {},
                ) {
                    Text(text = "Category, Section, Priority, Reminder, Periodicity, Attachments")
                }
            }
        }
    }
}

@Preview(name = "Compact 360dp - Full Collapsed", widthDp = 360)
@Composable
private fun TaskMetadataCompactFullCollapsedPreview() {
    TempoTheme {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(modifier = Modifier.padding(16.dp)) {
                TaskMetadataCollapsibleSection(
                    summary = fullSummary,
                    isExpanded = false,
                    attachmentErrors = emptyList(),
                    onExpandedChange = {},
                    content = {},
                )
            }
        }
    }
}

@Preview(name = "Completed Full - Light", device = "id:pixel_9")
@Preview(
    name = "Completed Full - Dark",
    device = "id:pixel_9",
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun TaskMetadataCompletedPreview() {
    TempoTheme {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TaskMetadataCollapsibleSection(
                    summary = fullSummary,
                    isExpanded = false,
                    attachmentErrors = emptyList(),
                    onExpandedChange = {},
                    content = {},
                )
                TaskMetadataCollapsibleSection(
                    summary = fullSummary,
                    isExpanded = true,
                    attachmentErrors = emptyList(),
                    onExpandedChange = {},
                ) {
                    Text(text = "Read-only controls inside Organize (no extra header badge)")
                }
            }
        }
    }
}
