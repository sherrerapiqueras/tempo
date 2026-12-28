package com.mandrecode.tempo.features.routines.presentation.components

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.printToString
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
import kotlinx.collections.immutable.toPersistentList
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
            .onNodeWithTag(CHAIN_ADD_PICKER_PANE_TEST_TAG, useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("Stretch").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Quit sugar").assertDoesNotExist()
        composeTestRule.onNodeWithTag(CHAIN_CREATE_NEW_HABIT_BUTTON_TEST_TAG).performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithText("Stretch").performScrollTo().performClick()
        composeTestRule.runOnIdle { assertThat(addedId).isEqualTo(1L) }
    }

    @Test
    fun pickerSlide_togglesInPlace_showsReminderHint_andReturnsViaBackOrDone() {
        val reminderHabit = habit(1L, "Meditate").copy(reminderDate = LocalDateTime(2026, 12, 28, 7, 30))
        val plainHabit = habit(2L, "Stretch")
        composeTestRule.setContent {
            TempoTheme {
                var formState by remember {
                    mutableStateOf(
                        RoutinesContract.HabitFormState(selectedTab = HabitSheetTab.HABIT_CHAIN),
                    )
                }
                HabitBottomSheet(
                    formState = formState,
                    selectedDate = selectedDate,
                    habits = listOf(reminderHabit, plainHabit),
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
                    chainHostActions =
                        hostActions(
                            onAddExisting = { id, _, _ ->
                                val next = (formState.chainMembers + ChainMemberRef.Existing(id)).toPersistentList()
                                formState = formState.copy(chainMembers = next)
                            },
                            onRemove = { member, _, _ ->
                                val next = formState.chainMembers.filterNot { it == member }.toPersistentList()
                                formState = formState.copy(chainMembers = next)
                            },
                        ),
                )
            }
        }

        // Open picker slide and verify reminder hint + multi-select toggle staying in place.
        composeTestRule.onNodeWithTag(CHAIN_ADD_HABIT_BUTTON_TEST_TAG).performScrollTo().performClick()
        composeTestRule
            .onNodeWithTag(CHAIN_ADD_PICKER_PANE_TEST_TAG, useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("Meditate").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Stretch").performScrollTo().assertIsDisplayed()
        val hintSuffix = string(R.string.chain_habit_reminder_cleared_hint, "").trim()
        assertThat(composeTestRule.onNodeWithText(hintSuffix, substring = true).fetchSemanticsNode()).isNotNull()

        composeTestRule.onNodeWithText("Stretch").performScrollTo().performClick()
        composeTestRule.onNodeWithText(string(R.string.chain_habit_added_label), useUnmergedTree = true).assertIsDisplayed()
        // Toggle off keeps row in place.
        composeTestRule.onNodeWithText("Stretch").performScrollTo().performClick()
        composeTestRule.onNodeWithText(string(R.string.chain_habit_added_label), useUnmergedTree = true).assertDoesNotExist()
        // Re-add and return via Done.
        composeTestRule.onNodeWithText("Stretch").performScrollTo().performClick()
        composeTestRule.onNodeWithTag(CHAIN_PICKER_DONE_BUTTON_TEST_TAG).assertIsDisplayed().performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            composeTestRule
                .onAllNodesWithTag(CHAIN_PICKER_DONE_BUTTON_TEST_TAG)
                .fetchSemanticsNodes()
                .isEmpty()
        }
        assertSelectedRowDisplayedWithDiagnostics()

        // Re-open picker and return via header back button.
        composeTestRule.onNodeWithTag(CHAIN_ADD_HABIT_BUTTON_TEST_TAG).performScrollTo().performClick()
        composeTestRule.onNodeWithTag(HABIT_SHEET_PARENT_PILL_TEST_TAG).assertIsDisplayed().performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            composeTestRule
                .onAllNodesWithTag(CHAIN_PICKER_DONE_BUTTON_TEST_TAG)
                .fetchSemanticsNodes()
                .isEmpty()
        }
        composeTestRule.onNodeWithTag(SELECTED_HABIT_ROW_TEST_TAG).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun headerBadge_showsTotalOnlyWhenCreating_andProgressWhenEditing() {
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
                            onAddClick = {},
                            onOpenHabit = {},
                            onOpenDraftHabit = {},
                            onRemoveMember = {},
                            onReorderMembers = { _, _ -> },
                        ),
                )
            }
        }

        composeTestRule.onNodeWithText("2", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("0/2", useUnmergedTree = true).assertDoesNotExist()
        composeTestRule.onNodeWithTag(CHAIN_HABIT_COMPLETION_CHECKBOX_TEST_TAG).assertDoesNotExist()
    }

    @Test
    fun headerBadge_showsProgressCount_whenEditingPersistedChain() {
        composeTestRule.setContent {
            TempoTheme {
                HabitChainMembersSection(
                    state =
                        HabitChainMembersState(
                            habits = listOf(habit(1L, "Read")),
                            members = listOf(ChainMemberRef.Existing(1L)),
                            draftHabits = emptyList(),
                            selectedDate = selectedDate,
                            isPersistedChain = true,
                            chainColorKey = "blue",
                        ),
                    actions =
                        HabitChainMembersActions(
                            onAddClick = {},
                            onOpenHabit = {},
                            onOpenDraftHabit = {},
                            onRemoveMember = {},
                            onReorderMembers = { _, _ -> },
                            onToggleHabitCompletion = { _, _ -> },
                        ),
                )
            }
        }

        composeTestRule.onNodeWithText("0/1", useUnmergedTree = true).assertIsDisplayed()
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
                            onAddClick = {},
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
                            onAddClick = {},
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

    private fun assertSelectedRowDisplayedWithDiagnostics() {
        val interaction = composeTestRule.onNodeWithTag(SELECTED_HABIT_ROW_TEST_TAG).performScrollTo()
        try {
            interaction.assertIsDisplayed()
        } catch (error: AssertionError) {
            val node = interaction.fetchSemanticsNode()
            val posBefore = node.positionInRoot
            val scrollAncestors =
                generateSequence(node.parent) { it.parent }
                    .filter { hasScrollAction().matches(it) }
                    .mapIndexed { idx, sNode ->
                        val c = sNode.layoutInfo.coordinates
                        val range = sNode.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
                        val pPos = c.parentLayoutCoordinates?.positionInRoot()
                        "scrollAncestor[$idx] id=${sNode.id} size=${c.size} posRoot=${c.positionInRoot()} " +
                            "inParent=${c.boundsInParent()} parentPos=$pPos " +
                            "vRange=${range?.value?.invoke()}/${range?.maxValue?.invoke()} " +
                            "hasScrollBy=${sNode.config.getOrNull(SemanticsActions.ScrollBy) != null}"
                    }.joinToString("\n")
            val allScrollables =
                composeTestRule
                    .onAllNodes(hasScrollAction())
                    .fetchSemanticsNodes()
                    .joinToString("\n") { sNode ->
                        val c = sNode.layoutInfo.coordinates
                        val range = sNode.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
                        "allScroll id=${sNode.id} size=${c.size} posRoot=${c.positionInRoot()} " +
                            "inParent=${c.boundsInParent()} " +
                            "vRange=${range?.value?.invoke()}/${range?.maxValue?.invoke()}"
                    }
            interaction.performScrollTo()
            val afterSecondScroll = interaction.fetchSemanticsNode()
            val scrollTarget =
                generateSequence(afterSecondScroll.parent) { it.parent }
                    .firstOrNull { hasScrollAction().matches(it) }
            val scrollByRet =
                scrollTarget?.let { sNode ->
                    var ret: Boolean? = null
                    composeTestRule.runOnUiThread {
                        ret =
                            sNode.config
                                .getOrNull(SemanticsActions.ScrollBy)
                                ?.action
                                ?.invoke(0f, 100f)
                    }
                    ret
                }
            composeTestRule.waitForIdle()
            val afterManual = interaction.fetchSemanticsNode()
            val manualRange = scrollTarget?.config?.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
            throw AssertionError(
                "selected_habit_row not displayed!\n" +
                    "posBefore=$posBefore posAfter2nd=${afterSecondScroll.positionInRoot} " +
                    "scrollByRet=$scrollByRet posAfterManual=${afterManual.positionInRoot} " +
                    "manualRange=${manualRange?.value?.invoke()}/${manualRange?.maxValue?.invoke()}\n" +
                    "scrollAncestors:\n$scrollAncestors\n" +
                    "allScrollables:\n$allScrollables\n" +
                    "node tree:\n${interaction.printToString()}",
                error,
            )
        }
    }
}
