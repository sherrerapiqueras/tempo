package com.mandrecode.tempo.features.routines.presentation

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.domain.model.ScheduleResult
import com.mandrecode.tempo.core.domain.repository.VacationModeRepository
import com.mandrecode.tempo.core.domain.util.ValidationUtils
import com.mandrecode.tempo.features.routines.domain.model.Habit
import com.mandrecode.tempo.features.routines.domain.model.HabitChain
import com.mandrecode.tempo.features.routines.domain.model.HabitDeletionSnapshot
import com.mandrecode.tempo.features.routines.domain.model.HabitType
import com.mandrecode.tempo.features.routines.domain.repository.HabitChainRepository
import com.mandrecode.tempo.features.routines.domain.repository.HabitRepository
import com.mandrecode.tempo.features.routines.domain.usecase.ClearAllHabitRemindersUseCase
import com.mandrecode.tempo.features.routines.domain.usecase.CreateHabitUseCase
import com.mandrecode.tempo.features.routines.domain.usecase.CreateOrUpdateHabitChainUseCase
import com.mandrecode.tempo.features.routines.domain.usecase.DeleteHabitChainUseCase
import com.mandrecode.tempo.features.routines.domain.usecase.DeleteHabitUseCase
import com.mandrecode.tempo.features.routines.domain.usecase.RestoreDeletedHabitChainUseCase
import com.mandrecode.tempo.features.routines.domain.usecase.RestoreDeletedHabitUseCase
import com.mandrecode.tempo.features.routines.domain.usecase.ToggleHabitCompletionUseCase
import com.mandrecode.tempo.features.routines.domain.usecase.UpdateHabitUseCase
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.ChainMemberRef
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.HabitSheetTab
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.UiEvent
import com.mandrecode.tempo.infrastructure.permissions.PermissionChecker
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDateTime
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RoutinesViewModelChainSheetTest {
    private val testDispatcher = StandardTestDispatcher()
    private val createdDate = LocalDateTime(2024, 1, 1, 8, 0)

    private lateinit var habitRepository: HabitRepository
    private lateinit var habitChainRepository: HabitChainRepository
    private lateinit var createHabitUseCase: CreateHabitUseCase
    private lateinit var updateHabitUseCase: UpdateHabitUseCase
    private lateinit var deleteHabitUseCase: DeleteHabitUseCase
    private lateinit var toggleHabitCompletionUseCase: ToggleHabitCompletionUseCase
    private lateinit var createOrUpdateHabitChainUseCase: CreateOrUpdateHabitChainUseCase
    private lateinit var deleteHabitChainUseCase: DeleteHabitChainUseCase
    private lateinit var clearAllHabitRemindersUseCase: ClearAllHabitRemindersUseCase
    private lateinit var permissionChecker: PermissionChecker
    private lateinit var restoreDeletedHabitUseCase: RestoreDeletedHabitUseCase
    private lateinit var restoreDeletedHabitChainUseCase: RestoreDeletedHabitChainUseCase
    private lateinit var vacationModeRepository: VacationModeRepository

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        habitRepository = mockk(relaxed = true)
        habitChainRepository = mockk(relaxed = true)
        createHabitUseCase = mockk(relaxed = true)
        updateHabitUseCase = mockk(relaxed = true)
        deleteHabitUseCase = mockk(relaxed = true)
        toggleHabitCompletionUseCase = mockk(relaxed = true)
        createOrUpdateHabitChainUseCase = mockk(relaxed = true)
        deleteHabitChainUseCase = mockk(relaxed = true)
        clearAllHabitRemindersUseCase = mockk(relaxed = true)
        permissionChecker = mockk(relaxed = true)
        restoreDeletedHabitUseCase = mockk(relaxed = true)
        restoreDeletedHabitChainUseCase = mockk(relaxed = true)
        vacationModeRepository = mockk(relaxed = true)

        every { vacationModeRepository.periods } returns MutableStateFlow(emptyList())
        every { habitRepository.getAllHabits() } returns flowOf(emptyList())
        every { habitChainRepository.getAllHabitChains() } returns flowOf(emptyList())
        every { permissionChecker.hasNotificationPermissions() } returns true
        every { permissionChecker.canScheduleExactAlarms() } returns true
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): RoutinesViewModel =
        RoutinesViewModel(
            habitRepository = habitRepository,
            habitChainRepository = habitChainRepository,
            createHabitUseCase = createHabitUseCase,
            updateHabitUseCase = updateHabitUseCase,
            deleteHabitUseCase = deleteHabitUseCase,
            toggleHabitCompletionUseCase = toggleHabitCompletionUseCase,
            createOrUpdateHabitChainUseCase = createOrUpdateHabitChainUseCase,
            deleteHabitChainUseCase = deleteHabitChainUseCase,
            clearAllHabitRemindersUseCase = clearAllHabitRemindersUseCase,
            permissionChecker = permissionChecker,
            restoreDeletedHabitUseCase = restoreDeletedHabitUseCase,
            restoreDeletedHabitChainUseCase = restoreDeletedHabitChainUseCase,
            vacationModeRepository = vacationModeRepository,
            defaultDispatcher = testDispatcher,
        )

    @Test
    fun `opening chained habit directly loads owning chain with enteredFromChain false`() =
        runTest {
            val h1 = habit(1L)
            val chain = chain(10L, habitIds = listOf(1L))
            every { habitRepository.getAllHabits() } returns flowOf(listOf(h1))
            every { habitChainRepository.getAllHabitChains() } returns flowOf(listOf(chain))
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.onEvent(UiEvent.ShowHabitBottomSheet(habit = h1))

            val form = viewModel.uiState.value.habitForm
            assertThat(form.isVisible).isTrue()
            assertThat(form.selectedTab).isEqualTo(HabitSheetTab.HABIT_CHAIN)
            assertThat(form.editingHabitChain).isEqualTo(chain)
            assertThat(form.chainMembers).containsExactly(ChainMemberRef.Existing(1L))
            assertThat(form.chainHabitEditor?.enteredFromChain).isFalse()
            assertThat(form.chainHabitEditor?.editingHabit).isEqualTo(h1)
        }

    @Test
    fun `in-sheet slide stashes parent draft and restores on return`() =
        runTest {
            val h1 = habit(1L)
            every { habitRepository.getAllHabits() } returns flowOf(listOf(h1))
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.onEvent(UiEvent.ShowHabitChainBottomSheet())
            viewModel.onEvent(UiEvent.OpenNewChainHabitEditor("Morning", "Start strong"))

            assertThat(viewModel.uiState.value.habitForm.draftChainTitle).isEqualTo("Morning")
            assertThat(viewModel.uiState.value.habitForm.draftChainDescription).isEqualTo("Start strong")
            assertThat(
                viewModel.uiState.value.habitForm.chainHabitEditor
                    ?.enteredFromChain,
            ).isTrue()

            viewModel.onEvent(UiEvent.ReturnToParentChain)

            assertThat(viewModel.uiState.value.habitForm.chainHabitEditor).isNull()
            assertThat(viewModel.uiState.value.habitForm.draftChainTitle).isEqualTo("Morning")
            assertThat(viewModel.uiState.value.habitForm.draftChainDescription).isEqualTo("Start strong")
        }

    @Test
    fun `draft habits can be created, edited, interleaved, deleted, and saved atomically`() =
        runTest {
            val existing = habit(5L)
            every { habitRepository.getAllHabits() } returns flowOf(listOf(existing))
            val paramsSlot = slot<CreateOrUpdateHabitChainUseCase.Params>()
            coEvery { createOrUpdateHabitChainUseCase(capture(paramsSlot)) } returns
                CreateOrUpdateHabitChainUseCase.Result.Success(R.string.msg_habit_chain_created_success)
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.onEvent(UiEvent.ShowHabitChainBottomSheet())
            viewModel.onEvent(UiEvent.AddExistingHabitToChain(5L, "Chain", "Desc"))
            viewModel.onEvent(UiEvent.OpenNewChainHabitEditor("Chain", "Desc"))
            viewModel.onEvent(UiEvent.SetIcon("run"))
            viewModel.onEvent(UiEvent.SaveChainHabit("Warm up", "5 min"))

            val draftId =
                viewModel.uiState.value.habitForm.draftHabits
                    .single()
                    .tempId
            assertThat(viewModel.uiState.value.habitForm.chainMembers)
                .containsExactly(ChainMemberRef.Existing(5L), ChainMemberRef.Draft(draftId))
                .inOrder()

            // Edit draft
            viewModel.onEvent(UiEvent.OpenDraftHabitEditor(draftId, "Chain", "Desc"))
            viewModel.onEvent(UiEvent.SaveChainHabit("Dynamic warm up", "7 min"))
            assertThat(
                viewModel.uiState.value.habitForm.draftHabits
                    .single()
                    .title,
            ).isEqualTo("Dynamic warm up")

            // Reorder draft before existing
            viewModel.onEvent(UiEvent.ReorderChainMembers(1, 0, "Chain", "Desc"))
            assertThat(viewModel.uiState.value.habitForm.chainMembers)
                .containsExactly(ChainMemberRef.Draft(draftId), ChainMemberRef.Existing(5L))
                .inOrder()

            // Confirm chain atomically
            viewModel.onEvent(UiEvent.CreateOrUpdateHabitChain("Chain", "Desc", emptyList()))
            advanceUntilIdle()

            assertThat(paramsSlot.captured.members).hasSize(2)
            assertThat(paramsSlot.captured.members[0])
                .isInstanceOf(CreateOrUpdateHabitChainUseCase.ChainMember.Draft::class.java)
            assertThat(paramsSlot.captured.members[1])
                .isEqualTo(CreateOrUpdateHabitChainUseCase.ChainMember.Existing(5L))

            // Delete draft path
            viewModel.onEvent(UiEvent.ShowHabitChainBottomSheet())
            viewModel.onEvent(UiEvent.OpenNewChainHabitEditor("C2", ""))
            viewModel.onEvent(UiEvent.SaveChainHabit("Temp", ""))
            val tempToDelete =
                viewModel.uiState.value.habitForm.draftHabits
                    .single()
                    .tempId
            viewModel.onEvent(UiEvent.DeleteDraftHabit(tempToDelete))
            assertThat(viewModel.uiState.value.habitForm.draftHabits).isEmpty()
            assertThat(viewModel.uiState.value.habitForm.chainMembers).isEmpty()
        }

    @Test
    fun `adding existing habit with reminder shows ClearRemindersConfirmDialog immediately`() =
        runTest {
            val hWithReminder = habit(2L, reminderDate = LocalDateTime(2099, 1, 1, 9, 0))
            every { habitRepository.getAllHabits() } returns flowOf(listOf(hWithReminder))
            coEvery { createOrUpdateHabitChainUseCase(any()) } returns
                CreateOrUpdateHabitChainUseCase.Result.Success(R.string.msg_habit_chain_created_success)
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.onEvent(UiEvent.ShowHabitChainBottomSheet())
            viewModel.onEvent(UiEvent.AddExistingHabitToChain(2L, "Morning", ""))

            assertThat(viewModel.uiState.value.showClearRemindersConfirmationDialog).isTrue()
            assertThat(viewModel.uiState.value.pendingChainHabitToAdd).isEqualTo(2L)
            assertThat(viewModel.uiState.value.habitForm.chainMembers).isEmpty()

            viewModel.onEvent(UiEvent.ConfirmClearRemindersAndProceed)

            assertThat(viewModel.uiState.value.showClearRemindersConfirmationDialog).isFalse()
            assertThat(viewModel.uiState.value.habitForm.chainMembers)
                .containsExactly(ChainMemberRef.Existing(2L))
            assertThat(viewModel.uiState.value.habitForm.confirmedReminderClearHabitIds).containsExactly(2L)

            // Saving the new chain must not re-open ClearRemindersConfirmDialog for the confirmed habit.
            viewModel.onEvent(UiEvent.CreateOrUpdateHabitChain("Morning", "", listOf(2L)))
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.showClearRemindersConfirmationDialog).isFalse()
            coVerify(exactly = 1) { createOrUpdateHabitChainUseCase(any()) }
        }

    @Test
    fun `removing last member of persisted chain shows EmptyHabitChainConfirmDialog`() =
        runTest {
            val h1 = habit(1L)
            val chain = chain(10L, habitIds = listOf(1L))
            every { habitRepository.getAllHabits() } returns flowOf(listOf(h1))
            every { habitChainRepository.getAllHabitChains() } returns flowOf(listOf(chain))
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.onEvent(UiEvent.ShowHabitChainBottomSheet(chain))
            viewModel.onEvent(UiEvent.RemoveChainMember(ChainMemberRef.Existing(1L), chain.title, ""))

            assertThat(viewModel.uiState.value.showEmptyHabitChainConfirmationDialog).isTrue()
            assertThat(viewModel.uiState.value.habitForm.chainMembers)
                .containsExactly(ChainMemberRef.Existing(1L))
        }

    @Test
    fun `deleting chained habit returns to parent when enteredFromChain and closes when direct`() =
        runTest {
            val h1 = habit(1L)
            val h2 = habit(2L)
            val chain = chain(10L, habitIds = listOf(1L, 2L))
            every { habitRepository.getAllHabits() } returns flowOf(listOf(h1, h2))
            every { habitChainRepository.getAllHabitChains() } returns flowOf(listOf(chain))
            coEvery { deleteHabitUseCase(any()) } returns
                HabitDeletionSnapshot(
                    habit = h1,
                    affectedChains = listOf(chain),
                )
            val viewModel = createViewModel()
            advanceUntilIdle()

            // Entered from chain -> returns to parent chain
            viewModel.onEvent(UiEvent.ShowHabitChainBottomSheet(chain))
            viewModel.onEvent(UiEvent.OpenChainHabitEditor(h1, chain.title, ""))
            viewModel.onEvent(UiEvent.ShowDeleteHabitConfirmation(h1))
            viewModel.onEvent(UiEvent.DeleteHabit)
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.habitForm.isVisible).isTrue()
            assertThat(viewModel.uiState.value.habitForm.chainHabitEditor).isNull()
            assertThat(viewModel.uiState.value.habitForm.chainMembers)
                .containsExactly(ChainMemberRef.Existing(2L))

            // Direct entry -> closes sheet
            viewModel.onEvent(UiEvent.ShowHabitBottomSheet(habit = h2))
            viewModel.onEvent(UiEvent.ShowDeleteHabitConfirmation(h2))
            viewModel.onEvent(UiEvent.DeleteHabit)
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.habitForm.isVisible).isFalse()
        }

    @Test
    fun `creating new habit on persisted chain inserts and updates editingHabitChain`() =
        runTest {
            val h1 = habit(1L)
            val chain = chain(10L, habitIds = listOf(1L))
            every { habitRepository.getAllHabits() } returns flowOf(listOf(h1))
            every { habitChainRepository.getAllHabitChains() } returns flowOf(listOf(chain))
            coEvery { habitChainRepository.getHabitChainById(10L) } returns chain
            coEvery { createHabitUseCase(any()) } returns
                CreateHabitUseCase.Result.Success(habitId = 99L, scheduleResult = ScheduleResult.Skipped)
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.onEvent(UiEvent.ShowHabitChainBottomSheet(chain))
            viewModel.onEvent(UiEvent.OpenNewChainHabitEditor(chain.title, ""))
            viewModel.onEvent(UiEvent.SaveChainHabit("New step", ""))
            advanceUntilIdle()

            coVerify { habitChainRepository.updateHabitChain(chain.copy(habitIds = listOf(1L, 99L))) }
            assertThat(viewModel.uiState.value.habitForm.chainHabitEditor).isNull()
            assertThat(viewModel.uiState.value.habitForm.chainMembers)
                .containsExactly(ChainMemberRef.Existing(1L), ChainMemberRef.Existing(99L))
                .inOrder()
            assertThat(
                viewModel.uiState.value.habitForm.editingHabitChain
                    ?.habitIds,
            ).containsExactly(1L, 99L).inOrder()
        }

    @Test
    fun `linking new habit on persisted chain preserves latest persisted title and color`() =
        runTest {
            val h1 = habit(1L)
            val staleChain = chain(10L, habitIds = listOf(1L)).copy(title = "Old Title", colorKey = "blue")
            val latestChain = staleChain.copy(title = "Autosaved Title", colorKey = "green")
            every { habitRepository.getAllHabits() } returns flowOf(listOf(h1))
            every { habitChainRepository.getAllHabitChains() } returns flowOf(listOf(staleChain))
            coEvery { habitChainRepository.getHabitChainById(10L) } returns latestChain
            coEvery { createHabitUseCase(any()) } returns
                CreateHabitUseCase.Result.Success(habitId = 42L, scheduleResult = ScheduleResult.Skipped)
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.onEvent(UiEvent.ShowHabitChainBottomSheet(staleChain))
            viewModel.onEvent(UiEvent.OpenNewChainHabitEditor(staleChain.title, ""))
            viewModel.onEvent(UiEvent.SaveChainHabit("New step", ""))
            advanceUntilIdle()

            coVerify {
                habitChainRepository.updateHabitChain(
                    latestChain.copy(habitIds = listOf(1L, 42L)),
                )
            }
            assertThat(
                viewModel.uiState.value.habitForm.editingHabitChain
                    ?.title,
            ).isEqualTo("Autosaved Title")
            assertThat(
                viewModel.uiState.value.habitForm.editingHabitChain
                    ?.colorKey,
            ).isEqualTo("green")
        }

    @Test
    fun `saving edited persisted chained habit handles autosave, confirm, and validation error`() =
        runTest {
            val h1 = habit(1L)
            val chain = chain(10L, habitIds = listOf(1L))
            every { habitRepository.getAllHabits() } returns flowOf(listOf(h1))
            every { habitChainRepository.getAllHabitChains() } returns flowOf(listOf(chain))
            coEvery { updateHabitUseCase(any()) } returns
                UpdateHabitUseCase.Result.ValidationError(CreateHabitUseCase.ValidationErrorType.TITLE_EMPTY)
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.onEvent(UiEvent.ShowHabitChainBottomSheet(chain))
            viewModel.onEvent(UiEvent.OpenChainHabitEditor(h1, chain.title, ""))
            viewModel.onEvent(UiEvent.SaveChainHabit("", ""))
            advanceUntilIdle()
            assertThat(
                viewModel.uiState.value.habitForm.chainHabitEditor
                    ?.titleError,
            ).isEqualTo(R.string.task_title_required)

            // Icon and error actions target chainHabitEditor without mutating parent chain.
            viewModel.onEvent(UiEvent.SetIcon("water"))
            viewModel.onEvent(UiEvent.ClearHabitErrors)
            assertThat(
                viewModel.uiState.value.habitForm.chainHabitEditor
                    ?.icon,
            ).isEqualTo("water")
            assertThat(
                viewModel.uiState.value.habitForm.chainHabitEditor
                    ?.titleError,
            ).isNull()
            assertThat(viewModel.uiState.value.habitForm.selectedIcon).isNull()
            viewModel.onEvent(UiEvent.ClearIcon)
            assertThat(
                viewModel.uiState.value.habitForm.chainHabitEditor
                    ?.icon,
            ).isNull()

            // Autosave keeps pane open and updates editingHabit.
            coEvery { updateHabitUseCase(any()) } returns
                UpdateHabitUseCase.Result.Success(scheduleResult = ScheduleResult.Skipped)
            viewModel.onEvent(UiEvent.SaveChainHabit("Updated", "New desc", autoSave = true))
            advanceUntilIdle()
            assertThat(
                viewModel.uiState.value.habitForm.chainHabitEditor
                    ?.editingHabit
                    ?.title,
            ).isEqualTo("Updated")

            // Explicit confirm returns to parent and emits snackbar.
            val effects = mutableListOf<RoutinesContract.UiEffect>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiEffect.toList(effects) }
            viewModel.onEvent(UiEvent.SaveChainHabit("Final", "Desc", autoSave = false))
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.habitForm.chainHabitEditor).isNull()
            assertThat(effects).hasSize(1)
        }

    @Test
    fun `draft validation and autosave cover blank, too long title, and too long description`() =
        runTest {
            val viewModel = createViewModel()
            advanceUntilIdle()

            viewModel.onEvent(UiEvent.ShowHabitChainBottomSheet())
            viewModel.onEvent(UiEvent.OpenNewChainHabitEditor("New", ""))

            // Blank title
            viewModel.onEvent(UiEvent.SaveChainHabit("   ", ""))
            assertThat(
                viewModel.uiState.value.habitForm.chainHabitEditor
                    ?.titleError,
            ).isEqualTo(R.string.task_title_required)

            // Title too long
            viewModel.onEvent(UiEvent.SaveChainHabit("A".repeat(501), ""))
            assertThat(
                viewModel.uiState.value.habitForm.chainHabitEditor
                    ?.titleError,
            ).isEqualTo(R.string.error_habit_title_too_long)

            // Description too long
            viewModel.onEvent(UiEvent.SaveChainHabit("Valid", "D".repeat(5001)))
            assertThat(
                viewModel.uiState.value.habitForm.chainHabitEditor
                    ?.descriptionError,
            ).isEqualTo(R.string.error_habit_description_too_long)

            // Valid draft then autosave skips blank and updates valid while staying open.
            viewModel.onEvent(UiEvent.SaveChainHabit("Draft 1", "Desc"))
            val tempId =
                viewModel.uiState.value.habitForm.draftHabits
                    .single()
                    .tempId
            viewModel.onEvent(UiEvent.OpenDraftHabitEditor(tempId, "New", ""))
            viewModel.onEvent(UiEvent.SaveChainHabit("  ", "", autoSave = true))
            assertThat(
                viewModel.uiState.value.habitForm.draftHabits
                    .single()
                    .title,
            ).isEqualTo("Draft 1")
            viewModel.onEvent(UiEvent.SaveChainHabit("Draft 1b", "Updated", autoSave = true))
            assertThat(viewModel.uiState.value.habitForm.chainHabitEditor).isNotNull()
            assertThat(
                viewModel.uiState.value.habitForm.draftHabits
                    .single()
                    .title,
            ).isEqualTo("Draft 1b")

            // Removing draft on unsaved chain clears both chainMembers and draftHabits.
            viewModel.onEvent(UiEvent.ReturnToParentChain)
            viewModel.onEvent(UiEvent.RemoveChainMember(ChainMemberRef.Draft(tempId), "New", ""))
            assertThat(viewModel.uiState.value.habitForm.chainMembers).isEmpty()
            assertThat(viewModel.uiState.value.habitForm.draftHabits).isEmpty()
        }

    @Test
    fun `addExistingHabitToChain rejects quit, duplicate, and oversized chains and autosaves on saved chain`() =
        runTest {
            val h1 = habit(1L)
            val h2 = habit(2L)
            val quit = habit(3L, habitType = HabitType.QUIT)
            val maxExisting = (10L until 10L + ValidationUtils.MAX_HABIT_CHAIN_SIZE).map { habit(it) }
            val chain = chain(100L, habitIds = listOf(1L))
            every { habitRepository.getAllHabits() } returns flowOf(listOf(h1, h2, quit) + maxExisting)
            every { habitChainRepository.getAllHabitChains() } returns flowOf(listOf(chain))
            coEvery { createOrUpdateHabitChainUseCase(any()) } returns
                CreateOrUpdateHabitChainUseCase.Result.Success(R.string.msg_habit_chain_updated_success)
            val effects = mutableListOf<RoutinesContract.UiEffect>()
            val viewModel = createViewModel()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiEffect.toList(effects) }
            advanceUntilIdle()

            viewModel.onEvent(UiEvent.ShowHabitChainBottomSheet(chain))
            viewModel.onEvent(UiEvent.AddExistingHabitToChain(3L, chain.title, ""))
            viewModel.onEvent(UiEvent.AddExistingHabitToChain(1L, chain.title, ""))
            viewModel.onEvent(UiEvent.AddExistingHabitToChain(999L, chain.title, ""))
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.habitForm.chainMembers).containsExactly(ChainMemberRef.Existing(1L))
            assertThat(effects).isNotEmpty()

            // Adding a valid habit to a saved chain autosaves.
            viewModel.onEvent(UiEvent.AddExistingHabitToChain(2L, chain.title, ""))
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.habitForm.chainMembers)
                .containsExactly(ChainMemberRef.Existing(1L), ChainMemberRef.Existing(2L))
                .inOrder()

            // Remove one of two members on a saved chain autosaves.
            viewModel.onEvent(UiEvent.RemoveChainMember(ChainMemberRef.Existing(1L), chain.title, ""))
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.habitForm.chainMembers)
                .containsExactly(ChainMemberRef.Existing(2L))

            // Reorder invalid bounds / same index no-ops; valid reorder autosaves.
            viewModel.onEvent(UiEvent.AddExistingHabitToChain(1L, chain.title, ""))
            viewModel.onEvent(UiEvent.ReorderChainMembers(0, 0, chain.title, ""))
            viewModel.onEvent(UiEvent.ReorderChainMembers(-1, 1, chain.title, ""))
            viewModel.onEvent(UiEvent.ReorderChainMembers(0, 1, chain.title, ""))
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.habitForm.chainMembers)
                .containsExactly(ChainMemberRef.Existing(1L), ChainMemberRef.Existing(2L))
                .inOrder()

            // Max chain size guard.
            val fullChain = chain(101L, habitIds = maxExisting.map { it.id })
            viewModel.onEvent(UiEvent.ShowHabitChainBottomSheet(fullChain))
            viewModel.onEvent(UiEvent.AddExistingHabitToChain(1L, fullChain.title, ""))
            advanceUntilIdle()
            assertThat(viewModel.uiState.value.habitForm.chainMembers).hasSize(ValidationUtils.MAX_HABIT_CHAIN_SIZE)
        }

    @Test
    fun `addExistingHabitToChain rejects habit already in another chain before reminder dialog`() =
        runTest {
            val hInOtherChain = habit(2L, reminderDate = LocalDateTime(2099, 1, 1, 9, 0))
            val otherChain = chain(20L, habitIds = listOf(2L))
            every { habitRepository.getAllHabits() } returns flowOf(listOf(hInOtherChain))
            every { habitChainRepository.getAllHabitChains() } returns flowOf(listOf(otherChain))
            val effects = mutableListOf<RoutinesContract.UiEffect>()
            val viewModel = createViewModel()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiEffect.toList(effects) }
            advanceUntilIdle()

            viewModel.onEvent(UiEvent.ShowHabitChainBottomSheet())
            viewModel.onEvent(UiEvent.AddExistingHabitToChain(2L, "New Chain", ""))
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.habitForm.chainMembers).isEmpty()
            assertThat(viewModel.uiState.value.showClearRemindersConfirmationDialog).isFalse()
            assertThat(effects).containsExactly(
                RoutinesContract.UiEffect.ShowSnackbar(R.string.error_habit_already_in_chain),
            )
        }

    @Test
    fun `createOrUpdateHabitChain handles HABIT_ALREADY_IN_CHAIN validation error with snackbar`() =
        runTest {
            coEvery { createOrUpdateHabitChainUseCase(any()) } returns
                CreateOrUpdateHabitChainUseCase.Result.ValidationError(
                    CreateOrUpdateHabitChainUseCase.ValidationErrorType.HABIT_ALREADY_IN_CHAIN,
                )
            val effects = mutableListOf<RoutinesContract.UiEffect>()
            val viewModel = createViewModel()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiEffect.toList(effects) }
            advanceUntilIdle()

            viewModel.onEvent(UiEvent.ShowHabitChainBottomSheet())
            viewModel.onEvent(UiEvent.CreateOrUpdateHabitChain("Chain", "", listOf(1L)))
            advanceUntilIdle()

            assertThat(effects).containsExactly(
                RoutinesContract.UiEffect.ShowSnackbar(R.string.error_habit_already_in_chain),
            )
        }

    private fun habit(
        id: Long,
        reminderDate: LocalDateTime? = null,
        habitType: HabitType = HabitType.BUILD,
    ) = Habit(
        id = id,
        title = "Habit $id",
        description = "",
        reminderDate = reminderDate,
        habitType = habitType,
        createdDate = createdDate,
    )

    private fun chain(
        id: Long,
        habitIds: List<Long>,
    ) = HabitChain(
        id = id,
        title = "Chain $id",
        description = "",
        habitIds = habitIds,
        createdDate = createdDate,
    )
}
