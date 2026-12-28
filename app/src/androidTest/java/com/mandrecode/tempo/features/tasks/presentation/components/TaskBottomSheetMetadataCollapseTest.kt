package com.mandrecode.tempo.features.tasks.presentation.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.domain.model.Periodicity
import com.mandrecode.tempo.core.domain.model.Priority
import com.mandrecode.tempo.core.ui.theme.TempoTheme
import com.mandrecode.tempo.features.tasks.TEST_INBOX_CATEGORY
import com.mandrecode.tempo.features.tasks.domain.model.Category
import com.mandrecode.tempo.features.tasks.domain.model.Task
import com.mandrecode.tempo.features.tasks.domain.model.TaskAttachment
import com.mandrecode.tempo.features.tasks.domain.model.TaskSection
import com.mandrecode.tempo.features.tasks.presentation.TasksContract
import kotlinx.collections.immutable.persistentListOf
import kotlinx.datetime.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TaskBottomSheetMetadataCollapseTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val workCategory = Category(id = 2L, name = "Work", color = "color_m3_blue", icon = "work")
    private val sprintSection = TaskSection(id = 10L, categoryId = 2L, name = "Sprint 14", sortOrder = 0)
    private val parentTask =
        Task(
            id = 1L,
            title = "Ship collapsible metadata",
            description = "Issue 663",
            categoryId = 2L,
            sectionId = 10L,
            priority = Priority.HIGH,
            reminderDate = LocalDateTime(2026, 12, 29, 18, 0),
            periodicity = Periodicity.WEEKLY,
        )

    @Test
    fun defaultExpanded_showsOrganizeHeaderAndTogglesState() {
        val organizeTitle = context.getString(R.string.task_organize_section_title)
        val expandedState = context.getString(R.string.task_organize_state_expanded)
        val collapsedState = context.getString(R.string.task_organize_state_collapsed)
        var expanded by mutableStateOf(true)
        val callbackValues = mutableListOf<Boolean>()

        composeTestRule.setContent {
            TempoTheme {
                Box(modifier = Modifier.width(360.dp)) {
                    TaskBottomSheet(
                        task = parentTask,
                        categories = listOf(TEST_INBOX_CATEGORY, workCategory),
                        selectedCategoryIdFromFilter = workCategory.id,
                        formState =
                            TasksContract.TaskFormState(
                                isVisible = true,
                                editingTask = parentTask,
                                priority = Priority.HIGH,
                            ),
                        isMetadataExpanded = expanded,
                        onMetadataExpandedChange = {
                            callbackValues.add(it)
                            expanded = it
                        },
                        onSetPriority = {},
                        onClearPriority = {},
                        onSetReminder = { _, _, _, _, _ -> },
                        onClearReminder = {},
                        onSetPeriodicity = {},
                        onClearPeriodicity = {},
                        onSetPeriodicityInterval = {},
                        onSetRepeatDays = {},
                        onSetMonthDayOption = {},
                        onDismiss = {},
                        onClearErrors = {},
                        onConfirm = { _, _, _ -> },
                    )
                }
            }
        }

        composeTestRule.onNodeWithText(organizeTitle).assertIsDisplayed()
        composeTestRule
            .onNodeWithTag(TASK_SHEET_METADATA_EXPANDED_CONTENT_TEST_TAG, useUnmergedTree = true)
            .assertExists()
        composeTestRule.onNodeWithTag("taskPriorityChip_HIGH").assertIsDisplayed()
        composeTestRule
            .onNodeWithTag(TASK_SHEET_METADATA_HEADER_TEST_TAG)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expandedState))

        composeTestRule.onNodeWithTag(TASK_SHEET_METADATA_HEADER_TEST_TAG).performClick()
        assertFalse(expanded)
        assertEquals(listOf(false), callbackValues)
        composeTestRule.onNodeWithText(organizeTitle).assertDoesNotExist()
        composeTestRule
            .onNodeWithTag(TASK_SHEET_METADATA_SUMMARY_ROW_TEST_TAG, useUnmergedTree = true)
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithTag(TASK_SHEET_METADATA_EXPANDED_CONTENT_TEST_TAG, useUnmergedTree = true)
            .assertDoesNotExist()
        composeTestRule.onAllNodesWithTag("taskPriorityChip_HIGH").assertCountEquals(0)
        composeTestRule
            .onNodeWithTag(TASK_SHEET_METADATA_HEADER_TEST_TAG)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, collapsedState))

        // Tapping directly on an indicator wrapped in TooltipBox must still expand the tray.
        composeTestRule
            .onNodeWithTag(TASK_SHEET_METADATA_CATEGORY_INDICATOR_TEST_TAG, useUnmergedTree = true)
            .performClick()
        assertTrue(expanded)
        assertEquals(listOf(false, true), callbackValues)
        composeTestRule.onNodeWithText(organizeTitle).assertIsDisplayed()
    }

    @Test
    fun collapsedFullTask_showsAllSemanticIndicatorsAndAttachmentCountAt360dp() {
        val attachments =
            persistentListOf(
                TaskAttachment(
                    displayName = "spec.pdf",
                    mimeType = "application/pdf",
                    sizeBytes = 1024L,
                    storedName = "spec.pdf",
                ),
                TaskAttachment(
                    displayName = "sketch.png",
                    mimeType = "image/png",
                    sizeBytes = 2048L,
                    storedName = "sketch.png",
                ),
            )

        composeTestRule.setContent {
            TempoTheme {
                Box(modifier = Modifier.width(360.dp)) {
                    TaskBottomSheet(
                        task = parentTask,
                        categories = listOf(TEST_INBOX_CATEGORY, workCategory),
                        sectionsByCategory = mapOf(workCategory.id to listOf(sprintSection)),
                        selectedCategoryIdFromFilter = workCategory.id,
                        formState =
                            TasksContract.TaskFormState(
                                isVisible = true,
                                editingTask = parentTask,
                                sectionId = sprintSection.id,
                                priority = Priority.HIGH,
                                reminderDate = parentTask.reminderDate,
                                periodicity = Periodicity.WEEKLY,
                                attachments = attachments,
                            ),
                        isMetadataExpanded = false,
                        onSetPriority = {},
                        onClearPriority = {},
                        onSetReminder = { _, _, _, _, _ -> },
                        onClearReminder = {},
                        onSetPeriodicity = {},
                        onClearPeriodicity = {},
                        onSetPeriodicityInterval = {},
                        onSetRepeatDays = {},
                        onSetMonthDayOption = {},
                        onDismiss = {},
                        onClearErrors = {},
                        onConfirm = { _, _, _ -> },
                        attachmentActions =
                            TaskAttachmentActions(
                                onAddAttachments = {},
                                onRemoveAttachment = {},
                                onAttachmentOpenFail = {},
                            ),
                    )
                }
            }
        }

        composeTestRule
            .onNodeWithTag(TASK_SHEET_METADATA_CATEGORY_INDICATOR_TEST_TAG, useUnmergedTree = true)
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithTag(TASK_SHEET_METADATA_SECTION_INDICATOR_TEST_TAG, useUnmergedTree = true)
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithTag(TASK_SHEET_METADATA_PRIORITY_INDICATOR_TEST_TAG, useUnmergedTree = true)
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithTag(TASK_SHEET_METADATA_REMINDER_INDICATOR_TEST_TAG, useUnmergedTree = true)
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithTag(TASK_SHEET_METADATA_PERIODICITY_INDICATOR_TEST_TAG, useUnmergedTree = true)
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithTag(TASK_SHEET_METADATA_ATTACHMENTS_INDICATOR_TEST_TAG, useUnmergedTree = true)
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("2", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule
            .onNodeWithTag(TASK_SHEET_METADATA_TOGGLE_BUTTON_TEST_TAG, useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    fun collapsedUnsetTask_showsBaseSlotsAndHidesSectionAndPeriodicity() {
        val emptyTask = Task(id = 2L, title = "Groceries", description = "", categoryId = TEST_INBOX_CATEGORY.id)

        composeTestRule.setContent {
            TempoTheme {
                Box(modifier = Modifier.width(360.dp)) {
                    TaskBottomSheet(
                        task = emptyTask,
                        categories = listOf(TEST_INBOX_CATEGORY),
                        selectedCategoryIdFromFilter = TEST_INBOX_CATEGORY.id,
                        formState = TasksContract.TaskFormState(isVisible = true, editingTask = emptyTask),
                        isMetadataExpanded = false,
                        onSetPriority = {},
                        onClearPriority = {},
                        onSetReminder = { _, _, _, _, _ -> },
                        onClearReminder = {},
                        onSetPeriodicity = {},
                        onClearPeriodicity = {},
                        onSetPeriodicityInterval = {},
                        onSetRepeatDays = {},
                        onSetMonthDayOption = {},
                        onDismiss = {},
                        onClearErrors = {},
                        onConfirm = { _, _, _ -> },
                        attachmentActions =
                            TaskAttachmentActions(
                                onAddAttachments = {},
                                onRemoveAttachment = {},
                                onAttachmentOpenFail = {},
                            ),
                    )
                }
            }
        }

        composeTestRule
            .onNodeWithTag(TASK_SHEET_METADATA_CATEGORY_INDICATOR_TEST_TAG, useUnmergedTree = true)
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithTag(TASK_SHEET_METADATA_PRIORITY_INDICATOR_TEST_TAG, useUnmergedTree = true)
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithTag(TASK_SHEET_METADATA_REMINDER_INDICATOR_TEST_TAG, useUnmergedTree = true)
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithTag(TASK_SHEET_METADATA_ATTACHMENTS_INDICATOR_TEST_TAG, useUnmergedTree = true)
            .assertIsDisplayed()
        composeTestRule
            .onAllNodesWithTag(TASK_SHEET_METADATA_SECTION_INDICATOR_TEST_TAG, useUnmergedTree = true)
            .assertCountEquals(0)
        composeTestRule
            .onAllNodesWithTag(TASK_SHEET_METADATA_PERIODICITY_INDICATOR_TEST_TAG, useUnmergedTree = true)
            .assertCountEquals(0)
    }

    @Test
    fun collapsedWithoutAttachmentActions_hidesAttachmentsIndicator() {
        val emptyTask = Task(id = 3L, title = "No attach host", description = "", categoryId = TEST_INBOX_CATEGORY.id)

        composeTestRule.setContent {
            TempoTheme {
                Box(modifier = Modifier.width(360.dp)) {
                    TaskBottomSheet(
                        task = emptyTask,
                        categories = listOf(TEST_INBOX_CATEGORY),
                        selectedCategoryIdFromFilter = TEST_INBOX_CATEGORY.id,
                        formState = TasksContract.TaskFormState(isVisible = true, editingTask = emptyTask),
                        isMetadataExpanded = false,
                        onSetPriority = {},
                        onClearPriority = {},
                        onSetReminder = { _, _, _, _, _ -> },
                        onClearReminder = {},
                        onSetPeriodicity = {},
                        onClearPeriodicity = {},
                        onSetPeriodicityInterval = {},
                        onSetRepeatDays = {},
                        onSetMonthDayOption = {},
                        onDismiss = {},
                        onClearErrors = {},
                        onConfirm = { _, _, _ -> },
                    )
                }
            }
        }

        composeTestRule
            .onAllNodesWithTag(TASK_SHEET_METADATA_ATTACHMENTS_INDICATOR_TEST_TAG, useUnmergedTree = true)
            .assertCountEquals(0)
    }

    @Test
    fun attachmentError_autoExpandsLocallyAndReExpandsOnNewErrorWithoutPersisting() {
        val persistedValues = mutableListOf<Boolean>()
        val errorMessage = context.getString(R.string.msg_attachment_too_large)
        var errors by mutableStateOf(persistentListOf(R.string.msg_attachment_too_large))

        composeTestRule.setContent {
            TempoTheme {
                Box(modifier = Modifier.width(360.dp)) {
                    TaskBottomSheet(
                        task = parentTask,
                        categories = listOf(TEST_INBOX_CATEGORY, workCategory),
                        selectedCategoryIdFromFilter = workCategory.id,
                        formState =
                            TasksContract.TaskFormState(
                                isVisible = true,
                                editingTask = parentTask,
                                attachmentErrors = errors,
                            ),
                        isMetadataExpanded = false,
                        onMetadataExpandedChange = { persistedValues.add(it) },
                        onSetPriority = {},
                        onClearPriority = {},
                        onSetReminder = { _, _, _, _, _ -> },
                        onClearReminder = {},
                        onSetPeriodicity = {},
                        onClearPeriodicity = {},
                        onSetPeriodicityInterval = {},
                        onSetRepeatDays = {},
                        onSetMonthDayOption = {},
                        onDismiss = {},
                        onClearErrors = {},
                        onConfirm = { _, _, _ -> },
                        attachmentActions =
                            TaskAttachmentActions(
                                onAddAttachments = {},
                                onRemoveAttachment = {},
                                onAttachmentOpenFail = {},
                            ),
                    )
                }
            }
        }

        composeTestRule
            .onNodeWithTag(TASK_SHEET_METADATA_EXPANDED_CONTENT_TEST_TAG, useUnmergedTree = true)
            .assertExists()
        composeTestRule.onNodeWithText(errorMessage).assertIsDisplayed()
        assertTrue(persistedValues.isEmpty())

        // Manually collapsing clears the override without writing true to preferences.
        composeTestRule.onNodeWithTag(TASK_SHEET_METADATA_HEADER_TEST_TAG).performClick()
        assertEquals(listOf(false), persistedValues)

        // A new error list instance re-expands locally without overwriting the collapsed preference.
        errors = persistentListOf(R.string.msg_attachment_too_large, R.string.msg_attachment_failed)
        composeTestRule
            .onNodeWithTag(TASK_SHEET_METADATA_EXPANDED_CONTENT_TEST_TAG, useUnmergedTree = true)
            .assertExists()
        composeTestRule.onNodeWithText(errorMessage).assertIsDisplayed()
        assertEquals(listOf(false), persistedValues)
    }

    @Test
    fun completedTask_remainsCollapsibleWithoutReadOnlyLabel() {
        val completedTask = parentTask.copy(isCompleted = true)
        var expanded by mutableStateOf(true)

        composeTestRule.setContent {
            TempoTheme {
                Box(modifier = Modifier.width(360.dp)) {
                    TaskBottomSheet(
                        task = completedTask,
                        categories = listOf(TEST_INBOX_CATEGORY, workCategory),
                        selectedCategoryIdFromFilter = workCategory.id,
                        formState = TasksContract.TaskFormState(isVisible = true, editingTask = completedTask),
                        isMetadataExpanded = expanded,
                        onMetadataExpandedChange = { expanded = it },
                        onSetPriority = {},
                        onClearPriority = {},
                        onSetReminder = { _, _, _, _, _ -> },
                        onClearReminder = {},
                        onSetPeriodicity = {},
                        onClearPeriodicity = {},
                        onSetPeriodicityInterval = {},
                        onSetRepeatDays = {},
                        onSetMonthDayOption = {},
                        onDismiss = {},
                        onClearErrors = {},
                        onConfirm = { _, _, _ -> },
                    )
                }
            }
        }

        composeTestRule.onNodeWithText("Read-only").assertDoesNotExist()
        composeTestRule.onNodeWithText("Solo lectura").assertDoesNotExist()
        composeTestRule.onNodeWithTag(TASK_SHEET_METADATA_HEADER_TEST_TAG).performClick()
        assertFalse(expanded)
    }

    @Test
    fun subtaskPane_doesNotShowCollapsibleMetadataSection() {
        val subtask =
            Task(
                id = 99L,
                title = "Child item",
                description = "",
                categoryId = workCategory.id,
                parentTaskId = parentTask.id,
            )

        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task = parentTask,
                    categories = listOf(TEST_INBOX_CATEGORY, workCategory),
                    selectedCategoryIdFromFilter = workCategory.id,
                    formState =
                        TasksContract.TaskFormState(
                            isVisible = true,
                            editingTask = parentTask,
                            parentTaskId = parentTask.id,
                            parentTask = parentTask,
                            subtaskEditor =
                                TasksContract.SubtaskEditorState(
                                    editorSessionId = 2L,
                                    enteredFromParent = true,
                                    editingSubtask = subtask,
                                    title = subtask.title,
                                ),
                        ),
                    isMetadataExpanded = false,
                    onSetPriority = {},
                    onClearPriority = {},
                    onSetReminder = { _, _, _, _, _ -> },
                    onClearReminder = {},
                    onSetPeriodicity = {},
                    onClearPeriodicity = {},
                    onSetPeriodicityInterval = {},
                    onSetRepeatDays = {},
                    onSetMonthDayOption = {},
                    onDismiss = {},
                    onClearErrors = {},
                    onConfirm = { _, _, _ -> },
                )
            }
        }

        composeTestRule.onAllNodesWithTag(TASK_SHEET_METADATA_SECTION_TEST_TAG).assertCountEquals(0)
    }
}
