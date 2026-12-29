package com.mandrecode.tempo.features.tasks.presentation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import com.mandrecode.tempo.core.domain.util.FractionalRank
import com.mandrecode.tempo.core.ui.theme.TempoTheme
import com.mandrecode.tempo.features.tasks.TEST_INBOX_CATEGORY
import com.mandrecode.tempo.features.tasks.domain.model.Category
import com.mandrecode.tempo.features.tasks.domain.model.Task
import com.mandrecode.tempo.features.tasks.presentation.model.ActiveGroupKey
import com.mandrecode.tempo.features.tasks.presentation.model.SortOption
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toPersistentList
import org.junit.Rule
import org.junit.Test

/**
 * Verifies vertical list scroll behavior when switching between categories (#595).
 */
class TasksCategoryScrollTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val inboxCategory = TEST_INBOX_CATEGORY
    private val workCategory = Category(id = 2L, name = "Work")
    private val categories = persistentListOf(inboxCategory, workCategory)
    private val taskCount = 25

    private fun tasksFor(
        category: Category,
        prefix: String,
        idOffset: Long,
        count: Int = taskCount,
    ): ImmutableList<Task> {
        val ranks = FractionalRank.generateNKeys(count)
        return (1..count)
            .map { index ->
                Task(
                    id = idOffset + index,
                    title = "%s %02d".format(prefix, index),
                    description = "",
                    categoryId = category.id,
                    rank = ranks[index - 1],
                )
            }.toPersistentList()
    }

    private fun flatState(
        category: Category,
        tasks: ImmutableList<Task>,
    ): TasksContract.UiState =
        TasksContract.UiState(
            isLoading = false,
            categories = categories,
            selectedCategoryId = category.id,
            listCategoryId = category.id,
            tasks = tasks,
            activeTasks =
                if (tasks.isEmpty()) {
                    persistentMapOf()
                } else {
                    persistentMapOf(ActiveGroupKey.Flat to tasks)
                },
        )

    private fun scrollTaskListTo(title: String) {
        // The second scrollable node is the vertical task list; the first is the category chip row.
        val scrollables = composeTestRule.onAllNodes(hasScrollAction())
        scrollables[1].performScrollToNode(hasText(title))
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(title).assertIsDisplayed()
    }

    @Test
    fun switchingToDefaultCategoryAndBack_startsBothListsAtTheTop() {
        val inboxTasks = tasksFor(inboxCategory, "Inbox", idOffset = 100L)
        val workTasks = tasksFor(workCategory, "Work", idOffset = 200L)
        var uiState by mutableStateOf(flatState(workCategory, workTasks))

        composeTestRule.setContent {
            TempoTheme {
                TasksContent(uiState = uiState, onEvent = {})
            }
        }
        composeTestRule.waitForIdle()

        scrollTaskListTo("Work 20")

        // Tap Tasks tab -> jump to default (Inbox) category.
        uiState = flatState(inboxCategory, inboxTasks)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Inbox 01").assertIsDisplayed()

        // Scroll down in Inbox, then go back to Work.
        scrollTaskListTo("Inbox 20")
        uiState = flatState(workCategory, workTasks)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Work 01").assertIsDisplayed()
    }

    @Test
    fun switchingBetweenCategoriesWithSharedHeaderKeys_startsAtTheTop() {
        val workUndated = tasksFor(workCategory, "Work Undated", idOffset = 300L, count = 5)
        val inboxOverdue = tasksFor(inboxCategory, "Inbox Overdue", idOffset = 400L, count = 20)
        val inboxUndated = tasksFor(inboxCategory, "Inbox Undated", idOffset = 500L, count = 5)

        val workGroups: ImmutableMap<ActiveGroupKey, ImmutableList<Task>> =
            persistentMapOf(ActiveGroupKey.ByDate(null) to workUndated)
        val inboxGroups: ImmutableMap<ActiveGroupKey, ImmutableList<Task>> =
            persistentMapOf(
                ActiveGroupKey.Overdue to inboxOverdue,
                ActiveGroupKey.ByDate(null) to inboxUndated,
            )

        var uiState by mutableStateOf(
            TasksContract.UiState(
                isLoading = false,
                categories = categories,
                selectedCategoryId = workCategory.id,
                listCategoryId = workCategory.id,
                sortOption = SortOption.BY_DATE,
                tasks = workUndated,
                activeTasks = workGroups,
            ),
        )

        composeTestRule.setContent {
            TempoTheme {
                TasksContent(uiState = uiState, onEvent = {})
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Work Undated 01").assertIsDisplayed()

        // Both categories contain ActiveGroupKey.ByDate(null); Inbox must open at Overdue 01,
        // not jump down to the shared "No date" header key.
        uiState =
            uiState.copy(
                selectedCategoryId = inboxCategory.id,
                listCategoryId = inboxCategory.id,
                tasks = (inboxOverdue + inboxUndated).toPersistentList(),
                activeTasks = inboxGroups,
            )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Inbox Overdue 01").assertIsDisplayed()

        // Return to Work -> starts cleanly at the top.
        uiState =
            uiState.copy(
                selectedCategoryId = workCategory.id,
                listCategoryId = workCategory.id,
                tasks = workUndated,
                activeTasks = workGroups,
            )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Work Undated 01").assertIsDisplayed()
    }

    @Test
    fun twoPhaseCategorySwitch_doesNotAnchorOnPreviousCategoryHeaderKey() {
        val workUndated = tasksFor(workCategory, "Work Undated", idOffset = 600L, count = 5)
        val inboxOverdue = tasksFor(inboxCategory, "Inbox Overdue", idOffset = 700L, count = 20)
        val inboxUndated = tasksFor(inboxCategory, "Inbox Undated", idOffset = 800L, count = 5)

        val workGroups: ImmutableMap<ActiveGroupKey, ImmutableList<Task>> =
            persistentMapOf(ActiveGroupKey.ByDate(null) to workUndated)
        val inboxGroups: ImmutableMap<ActiveGroupKey, ImmutableList<Task>> =
            persistentMapOf(
                ActiveGroupKey.Overdue to inboxOverdue,
                ActiveGroupKey.ByDate(null) to inboxUndated,
            )

        var uiState by mutableStateOf(
            TasksContract.UiState(
                isLoading = false,
                categories = categories,
                selectedCategoryId = workCategory.id,
                listCategoryId = workCategory.id,
                sortOption = SortOption.BY_DATE,
                tasks = workUndated,
                activeTasks = workGroups,
            ),
        )

        composeTestRule.setContent {
            TempoTheme {
                TasksContent(uiState = uiState, onEvent = {})
            }
        }
        composeTestRule.waitForIdle()

        // Phase 1: selectedCategoryId updates immediately while Work's tasks and listCategoryId stay.
        uiState = uiState.copy(selectedCategoryId = inboxCategory.id)
        composeTestRule.waitForIdle()

        // Phase 2: loadData commits Inbox's tasks and listCategoryId atomically.
        uiState =
            uiState.copy(
                listCategoryId = inboxCategory.id,
                tasks = (inboxOverdue + inboxUndated).toPersistentList(),
                activeTasks = inboxGroups,
            )
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Inbox Overdue 01").assertIsDisplayed()
    }

    @Test
    fun switchingThroughEmptyFavoriteCategoryAndBack_startsPreviousCategoryAtTheTop() {
        val workTasks = tasksFor(workCategory, "Work", idOffset = 900L)
        var uiState by mutableStateOf(flatState(workCategory, workTasks))

        composeTestRule.setContent {
            TempoTheme {
                TasksContent(uiState = uiState, onEvent = {})
            }
        }
        composeTestRule.waitForIdle()

        scrollTaskListTo("Work 20")

        // Switch to empty default category (unmounts LazyColumn).
        uiState = flatState(inboxCategory, persistentListOf())
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithText("Nothing here", substring = true)[0].assertIsDisplayed()

        // Return to Work -> must start at the top, not at Work 20.
        uiState = flatState(workCategory, workTasks)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Work 01").assertIsDisplayed()
    }

    @Test
    fun stayingOnSameCategory_preservesScrollPosition() {
        val inboxTasks = tasksFor(inboxCategory, "Inbox", idOffset = 1000L)
        var uiState by mutableStateOf(flatState(inboxCategory, inboxTasks))

        composeTestRule.setContent {
            TempoTheme {
                TasksContent(uiState = uiState, onEvent = {})
            }
        }
        composeTestRule.waitForIdle()

        scrollTaskListTo("Inbox 20")

        // Unrelated state update on the same category preserves scroll position.
        uiState = uiState.copy(showCompletedTasks = false)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Inbox 20").assertIsDisplayed()
    }
}
