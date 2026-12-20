package com.mandrecode.tempo.features.tasks.presentation.components

import android.os.Build
import android.os.ParcelFileDescriptor
import android.view.KeyEvent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsEqualTo
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.domain.model.Periodicity
import com.mandrecode.tempo.core.domain.model.Priority
import com.mandrecode.tempo.core.domain.util.ValidationUtils
import com.mandrecode.tempo.core.ui.components.TASK_COMPLETION_CHECKBOX_TEST_TAG
import com.mandrecode.tempo.core.ui.editor.EDITOR_AUTO_SAVE_DEBOUNCE_MS
import com.mandrecode.tempo.core.ui.editor.EDITOR_PROPERTY_ROW_GAP
import com.mandrecode.tempo.core.ui.theme.TempoTheme
import com.mandrecode.tempo.features.tasks.TEST_INBOX_CATEGORY
import com.mandrecode.tempo.features.tasks.domain.model.Category
import com.mandrecode.tempo.features.tasks.domain.model.Task
import com.mandrecode.tempo.features.tasks.presentation.TasksContract
import kotlinx.datetime.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

private val markTaskNotCompleted: String
    get() = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.mark_as_not_completed)

private val taskTitlePlaceholder: String
    get() = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.task_title_placeholder)

private val addTaskLabel: String
    get() = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.add_task)

private val addDetailsPlaceholder: String
    get() = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.add_details)

private val descriptionLabel: String
    get() = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.description)

private val cancelLabel: String
    get() = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.cancel)

private val discardChangesLabel: String
    get() = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.discard_changes)

private val discardLabel: String
    get() = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.discard)

private val shareTaskLabel: String
    get() = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.share_task)

private fun defaultFormState() = TasksContract.TaskFormState()

class TaskBottomSheetTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun displaysTaskTitleField() {
        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task = null,
                    categories = listOf(TEST_INBOX_CATEGORY),
                    selectedCategoryIdFromFilter = null,
                    formState = defaultFormState(),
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

        composeTestRule.onNodeWithTag(TASK_BOTTOM_SHEET_TITLE_FIELD_TEST_TAG).assertIsDisplayed()
    }

    @Test
    fun givenFocusedTaskTitle_whenDoneIsPerformed_thenFocusIsCleared() {
        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task = null,
                    categories = listOf(TEST_INBOX_CATEGORY),
                    selectedCategoryIdFromFilter = null,
                    formState = defaultFormState(),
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

        val titleField = composeTestRule.onNodeWithTag(TASK_BOTTOM_SHEET_TITLE_FIELD_TEST_TAG)
        titleField.performClick()
        titleField.assertIsFocused()
        titleField.performImeAction()
        titleField.assertIsNotFocused()
    }

    @Test
    fun displaysDiscardDialog_whenUnsavedChangesExist_andCancelIsClicked() {
        var dismissed = false
        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task = null,
                    categories = listOf(TEST_INBOX_CATEGORY),
                    selectedCategoryIdFromFilter = null,
                    formState = defaultFormState(),
                    onSetPriority = {},
                    onClearPriority = {},
                    onSetReminder = { _, _, _, _, _ -> },
                    onClearReminder = {},
                    onSetPeriodicity = {},
                    onClearPeriodicity = {},
                    onSetPeriodicityInterval = {},
                    onSetRepeatDays = {},
                    onSetMonthDayOption = {},
                    onDismiss = { dismissed = true },
                    onClearErrors = {},
                    onConfirm = { _, _, _ -> },
                )
            }
        }

        // Enter some text
        composeTestRule
            .onNodeWithTag(TASK_BOTTOM_SHEET_TITLE_FIELD_TEST_TAG)
            .performTextInput("My Task")

        // Click Cancel
        composeTestRule.onNodeWithText(cancelLabel).performScrollTo().performClick()

        // Verify dialog is shown
        composeTestRule.onNodeWithText(discardChangesLabel).assertIsDisplayed()

        // Ensure not dismissed yet
        assertFalse(dismissed)

        // Click Discard
        composeTestRule.onNodeWithText(discardLabel).performClick()

        // Wait for the sheet hide animation to complete and trigger onDismiss
        composeTestRule.waitUntil(timeoutMillis = 5000) { dismissed }

        // Verify dismissed
        assertTrue(dismissed)
    }

    @Test
    fun givenPreAndroid13KeyboardOpen_whenSystemBackPressed_thenFirstClosesKeyboardAndSecondReachesSheet() {
        assumeTrue(Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
        var dismissed = false
        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task = null,
                    categories = listOf(TEST_INBOX_CATEGORY),
                    selectedCategoryIdFromFilter = null,
                    formState = defaultFormState(),
                    onSetPriority = {},
                    onClearPriority = {},
                    onSetReminder = { _, _, _, _, _ -> },
                    onClearReminder = {},
                    onSetPeriodicity = {},
                    onClearPeriodicity = {},
                    onSetPeriodicityInterval = {},
                    onSetRepeatDays = {},
                    onSetMonthDayOption = {},
                    onDismiss = { dismissed = true },
                    onClearErrors = {},
                    onConfirm = { _, _, _ -> },
                )
            }
        }
        val title = composeTestRule.onNodeWithTag(TASK_BOTTOM_SHEET_TITLE_FIELD_TEST_TAG)
        title.performTextInput("My Task")
        composeTestRule.waitUntil(timeoutMillis = 5000) { isSoftKeyboardShown() }

        sendSystemBackKey()

        composeTestRule.waitUntil(timeoutMillis = 5000) { !isSoftKeyboardShown() }
        title.assertIsNotFocused()
        title.assertTextContains("My Task")
        composeTestRule.onNodeWithText(discardChangesLabel).assertDoesNotExist()
        assertFalse(dismissed)

        sendSystemBackKey()

        composeTestRule.onNodeWithText(discardChangesLabel).assertIsDisplayed()
        assertFalse(dismissed)
    }

    private fun sendSystemBackKey() {
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        composeTestRule.waitForIdle()
    }

    private fun isSoftKeyboardShown(): Boolean {
        val output =
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("dumpsys input_method")
        return ParcelFileDescriptor.AutoCloseInputStream(output).bufferedReader().use { reader ->
            reader.readText().contains("mInputShown=true")
        }
    }

    @Test
    fun displaysSaveButton() {
        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task = null,
                    categories = listOf(TEST_INBOX_CATEGORY),
                    selectedCategoryIdFromFilter = null,
                    formState = defaultFormState(),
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

        composeTestRule.onNodeWithText(addTaskLabel).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun displaysCategorySelector() {
        val categories =
            listOf(
                TEST_INBOX_CATEGORY,
                Category(id = 2, name = "Work"),
            )

        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task = null,
                    categories = categories,
                    selectedCategoryIdFromFilter = null,
                    formState = defaultFormState(),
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

        composeTestRule.onNodeWithText("Inbox").assertIsDisplayed()
    }

    @Test
    fun displaysDescriptionPlaceholder() {
        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task = null,
                    categories = listOf(TEST_INBOX_CATEGORY),
                    selectedCategoryIdFromFilter = null,
                    formState = defaultFormState(),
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

        composeTestRule.onNodeWithText(addDetailsPlaceholder, substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun givenEditingTaskWithUrlDescription_whenRendered_thenDescriptionFieldShowsUrlText() {
        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task = sampleTask().copy(description = "Read https://example.com/docs before starting"),
                    categories = listOf(TEST_INBOX_CATEGORY),
                    selectedCategoryIdFromFilter = null,
                    formState = defaultFormState(),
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
                    onToggleCompletion = {},
                )
            }
        }

        val descriptionField =
            composeTestRule
                .onNodeWithTag(TASK_BOTTOM_SHEET_DESCRIPTION_FIELD_TEST_TAG)
                .performScrollTo()
                .fetchSemanticsNode()

        assertTrue(
            descriptionField.config[SemanticsProperties.EditableText]
                .text
                .contains("https://example.com/docs"),
        )
    }

    @Test
    fun givenRapidDescriptionEdits_whenAutoSavingTask_thenDispatchesLatestValueOnce() {
        val savedDescriptions = mutableListOf<String>()
        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task = sampleTask(),
                    categories = listOf(TEST_INBOX_CATEGORY),
                    selectedCategoryIdFromFilter = null,
                    formState = defaultFormState(),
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
                    onAutoSave = { _, description, _ -> savedDescriptions += description },
                )
            }
        }
        composeTestRule.mainClock.advanceTimeBy(1_000)

        val descriptionField =
            composeTestRule.onNodeWithTag(TASK_BOTTOM_SHEET_DESCRIPTION_FIELD_TEST_TAG)
        descriptionField.performTextReplacement("a")
        descriptionField.performTextReplacement("ab")
        descriptionField.performTextReplacement("abc")

        composeTestRule.mainClock.advanceTimeBy(EDITOR_AUTO_SAVE_DEBOUNCE_MS + 1)
        composeTestRule.runOnIdle { assertEquals(listOf("abc"), savedDescriptions) }
        composeTestRule.mainClock.autoAdvance = true
    }

    // --- Regression tests for #398, #424: title overflow and long text ---

    private fun renderSheet(
        formState: TasksContract.TaskFormState = defaultFormState(),
        task: Task? = null,
        onToggleCompletion: (Task) -> Unit = {},
    ) {
        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task = task,
                    onToggleCompletion = onToggleCompletion,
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
                )
            }
        }
    }

    // --- Regression tests for #518: the description lines up with the option rows ---
    // Unmerged: merged, the text reports the bounds of its field or sheet instead of its own.

    @Test
    fun givenEmptyDescription_whenShown_thenPlaceholderStartsWithOptionRows() {
        renderSheet()

        composeTestRule
            .onNodeWithText(addDetailsPlaceholder, useUnmergedTree = true)
            .getBoundsInRoot()
            .left
            .assertIsEqualTo(optionRowStart(), "description placeholder start", tolerance = 1.dp)
    }

    @Test
    fun givenDescriptionError_whenShown_thenErrorStartsWithOptionRows() {
        renderSheet(defaultFormState().copy(descriptionError = R.string.error_task_description_too_long))

        composeTestRule
            .onNodeWithText(
                InstrumentationRegistry
                    .getInstrumentation()
                    .targetContext
                    .getString(R.string.error_task_description_too_long),
                useUnmergedTree = true,
            ).getBoundsInRoot()
            .left
            .assertIsEqualTo(optionRowStart(), "description error start", tolerance = 1.dp)
    }

    @Test
    fun givenTaskWithCheckbox_whenShown_thenTitleStartsWithDescription() {
        renderSheet(task = sampleTask().copy(title = "", description = ""))

        composeTestRule
            .onNodeWithText(taskTitlePlaceholder, useUnmergedTree = true)
            .getBoundsInRoot()
            .left
            .assertIsEqualTo(optionRowStart(), "title placeholder start", tolerance = 1.dp)
    }

    @Test
    fun givenNewTask_whenShown_thenGapBelowTitleMatchesGapBetweenRows() {
        renderSheet()

        val titleBottom =
            composeTestRule.onNodeWithText(taskTitlePlaceholder, useUnmergedTree = true).getBoundsInRoot().bottom
        val descriptionTop =
            composeTestRule.onNodeWithText(addDetailsPlaceholder, useUnmergedTree = true).getBoundsInRoot().top

        // Font metrics move a text's bounds by about 2dp between API levels, though not its field.
        (descriptionTop - titleBottom).assertIsEqualTo(EDITOR_PROPERTY_ROW_GAP, "title to description", tolerance = 3.dp)
    }

    @Test
    fun givenSmallerCheckbox_whenTappedJustOutsideIt_thenStillToggles() {
        var toggles = 0
        renderSheet(task = sampleTask(), onToggleCompletion = { toggles++ })

        composeTestRule.onNodeWithTag(TASK_COMPLETION_CHECKBOX_TEST_TAG).performTouchInput {
            click(Offset(x = -3.dp.toPx(), y = center.y))
        }

        composeTestRule.runOnIdle { assertEquals(1, toggles) }
    }

    private fun optionRowStart() =
        composeTestRule
            .onNodeWithTag("taskPriorityChip_${Priority.priorities.first().name}")
            .getBoundsInRoot()
            .left

    @Test
    fun givenTitleTypedPast65Chars_whenEntered_thenAllStaysInTitle() {
        renderSheet()

        val longTitle = "A".repeat(65) + " STILL THE TITLE"
        composeTestRule
            .onNodeWithTag(TASK_BOTTOM_SHEET_TITLE_FIELD_TEST_TAG)
            .performTextInput(longTitle)

        composeTestRule.onNodeWithTag(TASK_BOTTOM_SHEET_TITLE_FIELD_TEST_TAG).assertTextContains(longTitle)
        composeTestRule.onNodeWithTag(TASK_BOTTOM_SHEET_TITLE_FIELD_TEST_TAG).assertIsFocused()
        composeTestRule.onNodeWithText(addDetailsPlaceholder, useUnmergedTree = true).assertExists()
    }

    @Test
    fun givenVeryLongTitle_whenEntered_thenFieldShowsFiveLines() {
        renderSheet()

        val title = composeTestRule.onNodeWithTag(TASK_BOTTOM_SHEET_TITLE_FIELD_TEST_TAG)
        val oneLineHeight = title.getBoundsInRoot().let { it.bottom - it.top }
        title.performTextInput("word ".repeat(100))

        // A line of titleLarge is 28dp, and the field's insets are the same at any height.
        title
            .getBoundsInRoot()
            .let { it.bottom - it.top }
            .assertIsEqualTo(oneLineHeight + 28.dp * 4, "five-line title field height", tolerance = 4.dp)
    }

    @Test
    fun givenPastedLineBreak_whenEntered_thenLinesJoinInTitle() {
        renderSheet()

        composeTestRule
            .onNodeWithTag(TASK_BOTTOM_SHEET_TITLE_FIELD_TEST_TAG)
            .performTextInput("First line\nSecond line")

        composeTestRule
            .onNodeWithTag(TASK_BOTTOM_SHEET_TITLE_FIELD_TEST_TAG)
            .assertTextContains("First line Second line")
    }

    @Test
    fun givenOnlyLineBreaksPasted_whenEntered_thenBlankTitleErrorShows() {
        renderSheet()

        composeTestRule.onNodeWithTag(TASK_BOTTOM_SHEET_TITLE_FIELD_TEST_TAG).performTextInput(" \n ")

        composeTestRule
            .onNodeWithText(
                InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.task_title_required),
                useUnmergedTree = true,
            ).assertExists()
    }

    @Test
    fun givenEnterPressedTwice_whenTitleFocused_thenLeavesTitleEachTime() {
        renderSheet()

        val title = composeTestRule.onNodeWithTag(TASK_BOTTOM_SHEET_TITLE_FIELD_TEST_TAG)
        repeat(2) {
            title.performClick()
            title.assertIsFocused()
            title.performKeyInput { pressKey(Key.Enter) }
            title.assertIsNotFocused()
        }
    }

    @Test
    fun givenTitleOverValidationLimit_whenClosingAutosavingSheet_thenWarnsBeforeDiscarding() {
        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task = sampleTask(),
                    categories = listOf(TEST_INBOX_CATEGORY),
                    selectedCategoryIdFromFilter = null,
                    formState = defaultFormState(),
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
                    onAutoSave = { _, _, _ -> },
                )
            }
        }
        val title = composeTestRule.onNodeWithTag(TASK_BOTTOM_SHEET_TITLE_FIELD_TEST_TAG)
        title.performClick()
        title.performTextReplacement("a".repeat(ValidationUtils.MAX_TITLE_LENGTH + 1))
        composeTestRule.waitUntil(timeoutMillis = 5000) { isSoftKeyboardShown() }

        sendSystemBackKey()
        composeTestRule.waitUntil(timeoutMillis = 5000) { !isSoftKeyboardShown() }
        sendSystemBackKey()

        composeTestRule.onNodeWithText(discardChangesLabel).assertIsDisplayed()
    }

    @Test
    fun descriptionIconRow_displaysDescriptionIcon() {
        renderSheet()

        // Verify the description icon is present (top-aligned row from #374 fix)
        composeTestRule
            .onNodeWithContentDescription(descriptionLabel)
            .assertIsDisplayed()
    }

    // --- Tests for #656: completion checkbox in the task bottom sheet ---

    private fun sampleTask(isCompleted: Boolean = false) =
        Task(
            id = 42L,
            title = "Sample task",
            description = "",
            isCompleted = isCompleted,
        )

    @Test
    fun completionCheckbox_notDisplayed_whenCreatingNewTask() {
        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task = null,
                    categories = listOf(TEST_INBOX_CATEGORY),
                    selectedCategoryIdFromFilter = null,
                    formState = defaultFormState(),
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
                    onToggleCompletion = {},
                )
            }
        }

        composeTestRule.onNodeWithTag(TASK_COMPLETION_CHECKBOX_TEST_TAG).assertDoesNotExist()
    }

    @Test
    fun completionCheckbox_displayed_whenEditingTask() {
        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task = sampleTask(),
                    categories = listOf(TEST_INBOX_CATEGORY),
                    selectedCategoryIdFromFilter = null,
                    formState = defaultFormState(),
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
                    onToggleCompletion = {},
                )
            }
        }

        composeTestRule.onNodeWithTag(TASK_COMPLETION_CHECKBOX_TEST_TAG).assertIsDisplayed()
    }

    @Test
    fun completionCheckbox_clicking_invokesOnToggleCompletion() {
        var toggledTask: Task? = null
        val task = sampleTask()
        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task = task,
                    categories = listOf(TEST_INBOX_CATEGORY),
                    selectedCategoryIdFromFilter = null,
                    formState = defaultFormState(),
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
                    onToggleCompletion = { toggledTask = it },
                )
            }
        }

        composeTestRule.onNodeWithTag(TASK_COMPLETION_CHECKBOX_TEST_TAG).performClick()

        assertTrue(toggledTask == task)
    }

    @Test
    fun completionCheckbox_completedTask_showsCompletedContentDescription() {
        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task = sampleTask(isCompleted = true),
                    categories = listOf(TEST_INBOX_CATEGORY),
                    selectedCategoryIdFromFilter = null,
                    formState = defaultFormState(),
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
                    onToggleCompletion = {},
                )
            }
        }

        composeTestRule.onNodeWithContentDescription(markTaskNotCompleted).assertIsDisplayed()
    }

    // Regression test for #655: when the upstream task updates after a toggle (i.e. the
    // ViewModel refreshes the editing snapshot from the live repo), the sheet's checkbox
    // must reflect the new completion state — not stay stuck on the original snapshot.
    @Test
    fun completionCheckbox_reflectsUpstreamStateChange_afterToggle() {
        composeTestRule.setContent {
            TempoTheme {
                var task by remember { mutableStateOf(sampleTask(isCompleted = false)) }
                TaskBottomSheet(
                    task = task,
                    categories = listOf(TEST_INBOX_CATEGORY),
                    selectedCategoryIdFromFilter = null,
                    formState = defaultFormState(),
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
                    onToggleCompletion = { task = it.copy(isCompleted = !it.isCompleted) },
                )
            }
        }

        // Initially uncompleted: the checked-state action label is not present yet.
        composeTestRule.onNodeWithContentDescription(markTaskNotCompleted).assertDoesNotExist()

        composeTestRule.onNodeWithTag(TASK_COMPLETION_CHECKBOX_TEST_TAG).performClick()

        // After the upstream prop flips, the checkbox should render the completed state.
        composeTestRule.waitUntil(timeoutMillis = 5000) {
            composeTestRule
                .onAllNodesWithContentDescription(markTaskNotCompleted)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        composeTestRule.onNodeWithContentDescription(markTaskNotCompleted).assertIsDisplayed()
    }

    // Regression test for #655 follow-up: the periodicity section must remain visible when
    // the task is completed (so users can still see the configured repetition), and its
    // chips must be disabled to prevent edits.
    @Test
    fun completedTask_periodicitySection_remainsVisibleAndDisabled() {
        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task = sampleTask(isCompleted = true).copy(periodicity = Periodicity.WEEKLY),
                    categories = listOf(TEST_INBOX_CATEGORY),
                    selectedCategoryIdFromFilter = null,
                    formState =
                        defaultFormState().copy(
                            reminderDate = LocalDateTime(2026, 4, 25, 9, 0),
                            periodicity = Periodicity.WEEKLY,
                        ),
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
                    onToggleCompletion = {},
                )
            }
        }

        // The selected WEEKLY chip is rendered (proves the periodicity section is still composed)
        // and is disabled (proves it is read-only).
        composeTestRule
            .onNodeWithTag("taskPeriodicityChip_WEEKLY")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsNotEnabled()
    }

    @Test
    fun completedSubtask_prioritySection_withPriority_remainsVisibleAndDisabled() {
        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task =
                        sampleTask(isCompleted = true).copy(
                            parentTaskId = 7L,
                            priority = Priority.HIGH,
                        ),
                    categories = listOf(TEST_INBOX_CATEGORY),
                    selectedCategoryIdFromFilter = null,
                    formState = defaultFormState().copy(priority = Priority.HIGH),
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
                    onToggleCompletion = {},
                )
            }
        }

        composeTestRule
            .onNodeWithTag("taskPriorityChip_HIGH")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsNotEnabled()
    }

    @Test
    fun completedTask_prioritySection_remainsVisibleAndDisabled() {
        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task =
                        sampleTask(isCompleted = true).copy(
                            priority = Priority.MEDIUM,
                        ),
                    categories = listOf(TEST_INBOX_CATEGORY),
                    selectedCategoryIdFromFilter = null,
                    formState = defaultFormState().copy(priority = Priority.MEDIUM),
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
                    onToggleCompletion = {},
                )
            }
        }

        composeTestRule
            .onNodeWithTag("taskPriorityChip_MEDIUM")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsNotEnabled()
    }

    // Regression test for #655 follow-up: completing a periodic task strips its recurrence
    // fields on the archived copy (see ToggleTaskCompletionUseCase). The sheet snapshots
    // the form-relevant task fields once when it opens and uses that snapshot for its
    // dirty-check, so a refreshed task with stripped recurrence does NOT make the form
    // look dirty — and toggling completion does NOT wipe any in-progress user edits.
    // This test simulates that flow at the UI layer: toggling a periodic task complete
    // must NOT trigger the discard dialog on Cancel, because no user-driven changes have
    // actually been made.
    @Test
    fun completionCheckbox_togglingPeriodicTask_doesNotShowDiscardDialog_onCancel() {
        composeTestRule.setContent {
            TempoTheme {
                var task by remember {
                    mutableStateOf(
                        sampleTask(isCompleted = false).copy(periodicity = Periodicity.WEEKLY),
                    )
                }
                val formState by remember {
                    mutableStateOf(defaultFormState().copy(periodicity = Periodicity.WEEKLY))
                }
                TaskBottomSheet(
                    task = task,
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
                    onToggleCompletion = {
                        // Mirror ToggleTaskCompletionUseCase: archived copy strips recurrence.
                        // Crucially, the form state is NOT re-seeded — the new snapshot-based
                        // dirty-check is what makes this work without wiping user edits.
                        task =
                            it.copy(
                                isCompleted = true,
                                periodicity = null,
                                periodicityInterval = 1,
                                repeatDays = null,
                                monthDayOption = null,
                            )
                    },
                )
            }
        }

        // Toggle the completion checkbox.
        composeTestRule.onNodeWithTag(TASK_COMPLETION_CHECKBOX_TEST_TAG).performClick()

        // Wait for the toggle to be reflected in the UI.
        composeTestRule.waitUntil(timeoutMillis = 5000) {
            composeTestRule
                .onAllNodesWithContentDescription(markTaskNotCompleted)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }

        // Cancel: must NOT show the discard dialog because the form is in sync with
        // the refreshed task — the only "change" was the toggle itself, not user edits.
        composeTestRule.onNodeWithText(cancelLabel).performScrollTo().performClick()

        composeTestRule.onNodeWithText(discardChangesLabel).assertDoesNotExist()
    }

    @Test
    fun shareButton_isNotShown_whenCreatingNewTask() {
        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task = null,
                    categories = listOf(TEST_INBOX_CATEGORY),
                    selectedCategoryIdFromFilter = null,
                    formState = defaultFormState(),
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
                    onShare = { _, _ -> },
                )
            }
        }

        composeTestRule.onNodeWithTag(TASK_BOTTOM_SHEET_SHARE_BUTTON_TEST_TAG).assertDoesNotExist()
    }

    @Test
    fun shareButton_isShownAndEnabled_whenEditingCompletedTask() {
        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task = sampleTask(isCompleted = true),
                    categories = listOf(TEST_INBOX_CATEGORY),
                    selectedCategoryIdFromFilter = null,
                    formState = defaultFormState(),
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
                    onShare = { _, _ -> },
                )
            }
        }

        composeTestRule
            .onNodeWithContentDescription(shareTaskLabel)
            .assertIsDisplayed()
            .assertIsEnabled()
    }

    @Test
    fun shareButton_isShownAndEnabled_whenEditingSubtask() {
        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task = sampleTask(isCompleted = false).copy(parentTaskId = 99L),
                    categories = listOf(TEST_INBOX_CATEGORY),
                    selectedCategoryIdFromFilter = null,
                    formState = defaultFormState().copy(parentTaskId = 99L),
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
                    onShare = { _, _ -> },
                )
            }
        }

        composeTestRule
            .onNodeWithTag(TASK_BOTTOM_SHEET_SHARE_BUTTON_TEST_TAG)
            .assertIsDisplayed()
            .assertIsEnabled()
    }

    @Test
    fun shareButton_isDisabledWhenTitleBlank_andReEnabledWhenTitleRestored() {
        var shareClicks = 0
        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task = sampleTask(isCompleted = false),
                    categories = listOf(TEST_INBOX_CATEGORY),
                    selectedCategoryIdFromFilter = null,
                    formState = defaultFormState(),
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
                    onShare = { _, _ -> shareClicks++ },
                )
            }
        }

        val titleField = composeTestRule.onNodeWithTag(TASK_BOTTOM_SHEET_TITLE_FIELD_TEST_TAG)
        val shareButton = composeTestRule.onNodeWithTag(TASK_BOTTOM_SHEET_SHARE_BUTTON_TEST_TAG)

        titleField.performTextReplacement("   ")
        shareButton.assertIsNotEnabled()
        assertEquals(0, shareClicks)

        titleField.performTextReplacement("Restored title")
        shareButton.assertIsEnabled()
    }

    @Test
    fun shareButton_tappingAfterLiveEdit_flushesAutoSave_sharesLiveText_andKeepsSheetOpen() {
        var autoSavedTitle: String? = null
        var autoSavedDescription: String? = null
        var sharedTitle: String? = null
        var sharedDescription: String? = null
        var dismissed = false

        composeTestRule.setContent {
            TempoTheme {
                TaskBottomSheet(
                    task = sampleTask(isCompleted = false),
                    categories = listOf(TEST_INBOX_CATEGORY),
                    selectedCategoryIdFromFilter = null,
                    formState = defaultFormState(),
                    onSetPriority = {},
                    onClearPriority = {},
                    onSetReminder = { _, _, _, _, _ -> },
                    onClearReminder = {},
                    onSetPeriodicity = {},
                    onClearPeriodicity = {},
                    onSetPeriodicityInterval = {},
                    onSetRepeatDays = {},
                    onSetMonthDayOption = {},
                    onDismiss = { dismissed = true },
                    onClearErrors = {},
                    onConfirm = { _, _, _ -> },
                    onAutoSave = { title, description, _ ->
                        autoSavedTitle = title
                        autoSavedDescription = description
                    },
                    onShare = { title, description ->
                        sharedTitle = title
                        sharedDescription = description
                    },
                )
            }
        }

        composeTestRule
            .onNodeWithTag(TASK_BOTTOM_SHEET_TITLE_FIELD_TEST_TAG)
            .performTextReplacement("Updated groceries")
        composeTestRule
            .onNodeWithTag(TASK_BOTTOM_SHEET_DESCRIPTION_FIELD_TEST_TAG)
            .performTextReplacement("Organic milk")

        // Tap Share immediately (before EDITOR_AUTO_SAVE_DEBOUNCE_MS elapses).
        composeTestRule.onNodeWithTag(TASK_BOTTOM_SHEET_SHARE_BUTTON_TEST_TAG).performClick()

        assertEquals("Updated groceries", autoSavedTitle)
        assertEquals("Organic milk", autoSavedDescription)
        assertEquals("Updated groceries", sharedTitle)
        assertEquals("Organic milk", sharedDescription)
        assertFalse(dismissed)
        composeTestRule.onNodeWithTag(TASK_BOTTOM_SHEET_TITLE_FIELD_TEST_TAG).assertIsDisplayed()
    }
}
