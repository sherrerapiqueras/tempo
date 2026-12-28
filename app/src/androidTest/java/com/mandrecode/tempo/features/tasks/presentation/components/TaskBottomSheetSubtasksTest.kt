package com.mandrecode.tempo.features.tasks.presentation.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.ui.theme.TempoTheme
import com.mandrecode.tempo.features.tasks.TEST_INBOX_CATEGORY
import com.mandrecode.tempo.features.tasks.domain.model.Task
import com.mandrecode.tempo.features.tasks.presentation.TasksContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TaskBottomSheetSubtasksTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val parentTask = Task(id = 1L, title = "Launch v2", description = "Ship", categoryId = TEST_INBOX_CATEGORY.id)
    private val subtask1 =
        Task(
            id = 2L,
            title = "Prepare slides",
            description = "Deck",
            categoryId = TEST_INBOX_CATEGORY.id,
            parentTaskId = 1L,
            hasAttachments = true,
        )
    private val subtask2 =
        Task(
            id = 3L,
            title = "Send summary",
            description = "",
            categoryId = TEST_INBOX_CATEGORY.id,
            parentTaskId = 1L,
            isCompleted = true,
        )

    @Test
    fun emptySubtasksRow_isDisplayedAt360dpAndOpensNewSubtask() {
        var openedNew = false
        val hostActions = noOpHostActions(onOpenNewSubtask = { _, _, _ -> openedNew = true })

        composeTestRule.setContent {
            TempoTheme {
                Box(modifier = Modifier.width(360.dp)) {
                    TaskBottomSheet(
                        task = parentTask,
                        categories = listOf(TEST_INBOX_CATEGORY),
                        selectedCategoryIdFromFilter = null,
                        formState = TasksContract.TaskFormState(isVisible = true, editingTask = parentTask),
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
                        subtasks = emptyList(),
                        subtaskHostActions = hostActions,
                    )
                }
            }
        }

        val subtasksTitle = context.getString(R.string.subtasks_section_title)
        composeTestRule.onNodeWithText(subtasksTitle).scrollIntoViewIfScrollable().assertIsDisplayed()
        composeTestRule
            .onNodeWithTag(TASK_SHEET_SUBTASK_COUNT_BADGE_TEST_TAG, useUnmergedTree = true)
            .assertDoesNotExist()
        composeTestRule
            .onNodeWithTag(TASK_SHEET_ADD_SUBTASK_BUTTON_TEST_TAG)
            .scrollIntoViewIfScrollable()
            .assertIsDisplayed()
            .performClick()

        assertTrue(openedNew)
    }

    @Test
    fun populatedSubtasks_showsCountBadgeAttachmentsAndChevronAt360dp() {
        val attachmentsLabel = context.getString(R.string.attachments)
        val openSubtaskLabel = context.getString(R.string.open_subtask)
        val reorderLabel = context.getString(R.string.reorder_subtask)

        composeTestRule.setContent {
            TempoTheme {
                Box(modifier = Modifier.width(360.dp)) {
                    TaskBottomSheet(
                        task = parentTask,
                        categories = listOf(TEST_INBOX_CATEGORY),
                        selectedCategoryIdFromFilter = null,
                        formState = TasksContract.TaskFormState(isVisible = true, editingTask = parentTask),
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
                        subtasks = listOf(subtask1, subtask2),
                        subtaskHostActions = noOpHostActions(),
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag(TASK_SHEET_ADD_SUBTASK_BUTTON_TEST_TAG).performScrollTo().assertIsDisplayed()
        composeTestRule
            .onNodeWithTag(TASK_SHEET_SUBTASK_COUNT_BADGE_TEST_TAG, useUnmergedTree = true)
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("1/2").assertIsDisplayed()
        composeTestRule.onAllNodesWithContentDescription(attachmentsLabel).fetchSemanticsNodes().let {
            assertTrue(it.isNotEmpty())
        }
        assertEquals(2, composeTestRule.onAllNodesWithContentDescription(openSubtaskLabel).fetchSemanticsNodes().size)
        assertEquals(2, composeTestRule.onAllNodesWithContentDescription(reorderLabel).fetchSemanticsNodes().size)
    }

    @Test
    fun singleSubtask_hidesDragHandle() {
        val reorderLabel = context.getString(R.string.reorder_subtask)

        composeTestRule.setContent {
            TempoTheme {
                Box(modifier = Modifier.width(360.dp)) {
                    TaskBottomSheet(
                        task = parentTask,
                        categories = listOf(TEST_INBOX_CATEGORY),
                        selectedCategoryIdFromFilter = null,
                        formState = TasksContract.TaskFormState(isVisible = true, editingTask = parentTask),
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
                        subtasks = listOf(subtask1),
                        subtaskHostActions = noOpHostActions(),
                    )
                }
            }
        }

        composeTestRule.onNodeWithText("Prepare slides").performScrollTo().assertIsDisplayed()
        assertEquals(0, composeTestRule.onAllNodesWithContentDescription(reorderLabel).fetchSemanticsNodes().size)
    }

    @Test
    fun completedParent_disablesAddSubtaskButton() {
        val completedParent = parentTask.copy(isCompleted = true)

        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task = completedParent,
                    categories = listOf(TEST_INBOX_CATEGORY),
                    selectedCategoryIdFromFilter = null,
                    formState = TasksContract.TaskFormState(isVisible = true, editingTask = completedParent),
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
                    subtasks = listOf(subtask1),
                    subtaskHostActions = noOpHostActions(),
                )
            }
        }

        composeTestRule
            .onNodeWithTag(TASK_SHEET_ADD_SUBTASK_BUTTON_TEST_TAG)
            .performScrollTo()
            .assertIsNotEnabled()
    }

    @Test
    fun subtaskPane_hidesCategoryAndShowsParentPill() {
        var returned = false
        val categoryLabel = context.getString(R.string.category_label)
        var formState by mutableStateOf(
            TasksContract.TaskFormState(
                isVisible = true,
                editingTask = parentTask,
                parentTaskId = parentTask.id,
                parentTask = parentTask,
                subtaskEditor =
                    TasksContract.SubtaskEditorState(
                        editorSessionId = 2L,
                        enteredFromParent = false,
                        editingSubtask = subtask1,
                        title = subtask1.title,
                        description = subtask1.description,
                    ),
            ),
        )

        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task = parentTask,
                    categories = listOf(TEST_INBOX_CATEGORY),
                    selectedCategoryIdFromFilter = null,
                    formState = formState,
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
                    subtasks = listOf(subtask1),
                    subtaskHostActions =
                        noOpHostActions(
                            onReturnToParent = {
                                returned = true
                                formState = formState.copy(subtaskEditor = null)
                            },
                        ),
                )
            }
        }

        composeTestRule.onNodeWithTag(TASK_SHEET_PARENT_PILL_TEST_TAG).assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription(categoryLabel).assertDoesNotExist()
        composeTestRule.onNodeWithTag(TASK_SHEET_PARENT_PILL_TEST_TAG).performClick()
        assertTrue(returned)
    }

    private fun SemanticsNodeInteraction.scrollIntoViewIfScrollable(): SemanticsNodeInteraction {
        try {
            performScrollTo()
        } catch (_: AssertionError) {
            // Content already fits in the viewport without a scrollable ancestor.
        }
        return this
    }

    private fun noOpHostActions(
        onOpenNewSubtask: (String, String, Long) -> Unit = { _, _, _ -> },
        onReturnToParent: () -> Unit = {},
    ) = TaskSheetSubtaskHostActions(
        onOpenSubtask = { _, _, _, _ -> },
        onOpenDraftSubtask = { _, _, _, _ -> },
        onOpenNewSubtask = onOpenNewSubtask,
        onReturnToParent = onReturnToParent,
        onSaveSubtask = { _, _, _ -> },
        onToggleSubtaskCompletion = {},
        onReorderSubtasks = { _, _, _ -> },
        onToggleDraftSubtaskCompletion = {},
        onReorderDraftSubtasks = { _, _ -> },
        onDeleteDraftSubtask = {},
        onDeleteSubtask = {},
    )
}
