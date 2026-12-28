package com.mandrecode.tempo.features.routines.presentation.components

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.ui.theme.TempoTheme
import com.mandrecode.tempo.features.routines.domain.model.Habit
import com.mandrecode.tempo.features.routines.domain.model.HabitChain
import com.mandrecode.tempo.features.routines.domain.model.HabitType
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.ChainHabitEditorState
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.ChainMemberRef
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.HabitDraftItem
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.HabitSheetTab
import kotlinx.collections.immutable.persistentListOf
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.Rule
import org.junit.Test

class HabitChainSheetTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val createdDate = LocalDateTime(2026, 1, 1, 8, 0)
    private val selectedDate = LocalDate(2026, 12, 28)

    private fun habit(
        id: Long,
        title: String,
        habitType: HabitType = HabitType.BUILD,
    ) = Habit(id = id, title = title, description = "", habitType = habitType, createdDate = createdDate)

    private fun string(
        id: Int,
        vararg args: Any,
    ): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    private fun hostActions(
        onAddExisting: (Long, String, String) -> Unit = { _, _, _ -> },
        onCreateNew: (String, String) -> Unit = { _, _ -> },
        onRemove: (ChainMemberRef, String, String) -> Unit = { _, _, _ -> },
        onReturn: () -> Unit = {},
    ) = HabitChainHostActions(
        onOpenChainHabit = { _, _, _ -> },
        onOpenDraftHabit = { _, _, _ -> },
        onOpenNewChainHabit = onCreateNew,
        onReturnToParentChain = onReturn,
        onSaveChainHabit = { _, _, _ -> },
        onAddExistingHabitToChain = onAddExisting,
        onRemoveChainMember = onRemove,
        onReorderChainMembers = { _, _, _, _ -> },
        onDeleteChainHabit = {},
        onDeleteDraftHabit = {},
    )

    @Test
    fun emptyState_showsCompactAddButton_andPickerHidesQuitHabits() {
        var addedId: Long? = null
        composeTestRule.setContent {
            TempoTheme {
                HabitBottomSheet(
                    formState = RoutinesContract.HabitFormState(selectedTab = HabitSheetTab.HABIT_CHAIN),
                    selectedDate = selectedDate,
                    habits = listOf(habit(1L, "Stretch"), habit(2L, "Quit sugar", HabitType.QUIT)),
                    habitChains = emptyList(),
                    onSelectTab = {},
                    onSetHabitType = {},
                    onSetReminder = { _, _, _, _, _ -> },
                    onClearReminder = {},
                    onSetColorKey = {},
                    onClearColor = {},
                    onSetIcon = {},
                    onClearIcon = {},
                    onDismiss = {},
                    onClearErrors = {},
                    onConfirmHabit = { _, _ -> },
                    onConfirmHabitChain = { _, _, _ -> },
                    chainHostActions = hostActions(onAddExisting = { id, _, _ -> addedId = id }),
                )
            }
        }

        composeTestRule.onNodeWithTag(CHAIN_ADD_HABIT_BUTTON_TEST_TAG).performScrollTo().performClick()
        composeTestRule
            .onNodeWithTag(CHAIN_ADD_PICKER_CARD_TEST_TAG, useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("Stretch").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Quit sugar").assertDoesNotExist()
        composeTestRule.onNodeWithTag(CHAIN_CREATE_NEW_HABIT_BUTTON_TEST_TAG).performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithText("Stretch").performScrollTo().performClick()
        composeTestRule.runOnIdle { assertThat(addedId).isEqualTo(1L) }
    }

    @Test
    fun tappingAdd_slidesDirectlyToNewHabit_whenNoAvailableBuildHabits() {
        var created = false
        composeTestRule.setContent {
            TempoTheme {
                HabitBottomSheet(
                    formState = RoutinesContract.HabitFormState(selectedTab = HabitSheetTab.HABIT_CHAIN),
                    selectedDate = selectedDate,
                    habits = listOf(habit(1L, "Quit smoking", HabitType.QUIT)),
                    habitChains = emptyList(),
                    onSelectTab = {},
                    onSetHabitType = {},
                    onSetReminder = { _, _, _, _, _ -> },
                    onClearReminder = {},
                    onSetColorKey = {},
                    onClearColor = {},
                    onSetIcon = {},
                    onClearIcon = {},
                    onDismiss = {},
                    onClearErrors = {},
                    onConfirmHabit = { _, _ -> },
                    onConfirmHabitChain = { _, _, _ -> },
                    chainHostActions = hostActions(onCreateNew = { _, _ -> created = true }),
                )
            }
        }

        composeTestRule.onNodeWithTag(CHAIN_ADD_HABIT_BUTTON_TEST_TAG).performScrollTo().performClick()
        composeTestRule.runOnIdle { assertThat(created).isTrue() }
    }

    @Test
    fun option2aRows_hideDragHandle_forSingleMember() {
        val reorderLabel = string(R.string.reorder_habit)
        composeTestRule.setContent {
            TempoTheme {
                HabitChainMembersSection(
                    state =
                        HabitChainMembersState(
                            habits = listOf(habit(1L, "Read")),
                            members = listOf(ChainMemberRef.Existing(1L)),
                            draftHabits = emptyList(),
                            selectedDate = selectedDate,
                            isPersistedChain = false,
                            chainColorKey = "blue",
                        ),
                    actions =
                        HabitChainMembersActions(
                            onAddExistingHabit = {},
                            onCreateNewHabit = {},
                            onOpenHabit = {},
                            onOpenDraftHabit = {},
                            onRemoveMember = {},
                            onReorderMembers = { _, _ -> },
                        ),
                )
            }
        }

        assertThat(composeTestRule.onAllNodesWithContentDescription(reorderLabel).fetchSemanticsNodes()).isEmpty()
        composeTestRule.onNodeWithTag(CHAIN_HABIT_COUNT_BADGE_TEST_TAG, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun option2aRows_showDragHandlesDraftBadgeAndUnlink_forMultipleMembers() {
        val reorderLabel = string(R.string.reorder_habit)
        var removedMember: ChainMemberRef? = null
        composeTestRule.setContent {
            TempoTheme {
                HabitChainMembersSection(
                    state =
                        HabitChainMembersState(
                            habits = listOf(habit(1L, "Read")),
                            members = listOf(ChainMemberRef.Existing(1L), ChainMemberRef.Draft(99L)),
                            draftHabits = listOf(HabitDraftItem(99L, "Warm up")),
                            selectedDate = selectedDate,
                            isPersistedChain = false,
                            chainColorKey = "blue",
                        ),
                    actions =
                        HabitChainMembersActions(
                            onAddExistingHabit = {},
                            onCreateNewHabit = {},
                            onOpenHabit = {},
                            onOpenDraftHabit = {},
                            onRemoveMember = { removedMember = it },
                            onReorderMembers = { _, _ -> },
                        ),
                )
            }
        }

        assertThat(composeTestRule.onAllNodesWithContentDescription(reorderLabel).fetchSemanticsNodes()).hasSize(2)
        composeTestRule.onNodeWithText(string(R.string.draft_habit_badge), useUnmergedTree = true).assertIsDisplayed()
        composeTestRule
            .onNodeWithContentDescription(string(R.string.unlink_habit_from_chain, "Warm up"), useUnmergedTree = true)
            .performClick()
        composeTestRule.runOnIdle { assertThat(removedMember).isEqualTo(ChainMemberRef.Draft(99L)) }
    }

    @Test
    fun optionBHeader_displaysOnChainHabitSlide_andInvokesReturn() {
        var returned = false
        val chain = HabitChain(id = 10L, title = "Morning Routine", habitIds = listOf(1L), createdDate = createdDate)
        val h1 = habit(1L, "Stretch")
        composeTestRule.setContent {
            TempoTheme {
                HabitBottomSheet(
                    formState =
                        RoutinesContract.HabitFormState(
                            selectedTab = HabitSheetTab.HABIT_CHAIN,
                            editingHabitChain = chain,
                            chainMembers = persistentListOf(ChainMemberRef.Existing(1L)),
                            chainHabitEditor =
                                ChainHabitEditorState(
                                    editorSessionId = 2L,
                                    enteredFromChain = true,
                                    editingHabit = h1,
                                    title = h1.title,
                                ),
                        ),
                    selectedDate = selectedDate,
                    habits = listOf(h1),
                    habitChains = listOf(chain),
                    onSelectTab = {},
                    onSetHabitType = {},
                    onSetReminder = { _, _, _, _, _ -> },
                    onClearReminder = {},
                    onSetColorKey = {},
                    onClearColor = {},
                    onSetIcon = {},
                    onClearIcon = {},
                    onDismiss = {},
                    onClearErrors = {},
                    onConfirmHabit = { _, _ -> },
                    onConfirmHabitChain = { _, _, _ -> },
                    chainHostActions = hostActions(onReturn = { returned = true }),
                )
            }
        }

        composeTestRule.onNodeWithTag(HABIT_SHEET_PARENT_PILL_TEST_TAG).assertIsDisplayed().performClick()
        composeTestRule.runOnIdle { assertThat(returned).isTrue() }
    }
}
