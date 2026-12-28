package com.mandrecode.tempo.features.routines.presentation

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import com.mandrecode.tempo.core.di.DefaultDispatcher
import com.mandrecode.tempo.core.domain.repository.VacationModeRepository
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
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.UiEvent
import com.mandrecode.tempo.infrastructure.permissions.PermissionChecker
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import javax.inject.Inject
import kotlin.time.Clock

@HiltViewModel
class RoutinesViewModel
    @Inject
    constructor(
        internal val habitRepository: HabitRepository,
        internal val habitChainRepository: HabitChainRepository,
        internal val createHabitUseCase: CreateHabitUseCase,
        internal val updateHabitUseCase: UpdateHabitUseCase,
        internal val deleteHabitUseCase: DeleteHabitUseCase,
        internal val toggleHabitCompletionUseCase: ToggleHabitCompletionUseCase,
        internal val createOrUpdateHabitChainUseCase: CreateOrUpdateHabitChainUseCase,
        internal val deleteHabitChainUseCase: DeleteHabitChainUseCase,
        internal val clearAllHabitRemindersUseCase: ClearAllHabitRemindersUseCase,
        internal val permissionChecker: PermissionChecker,
        internal val restoreDeletedHabitUseCase: RestoreDeletedHabitUseCase,
        internal val restoreDeletedHabitChainUseCase: RestoreDeletedHabitChainUseCase,
        internal val vacationModeRepository: VacationModeRepository,
        @DefaultDispatcher internal val defaultDispatcher: CoroutineDispatcher,
    ) : ViewModel() {
        private val _uiState = MutableStateFlow(RoutinesContract.UiState())
        internal val mutableUiState: MutableStateFlow<RoutinesContract.UiState>
            get() = _uiState
        val uiState: StateFlow<RoutinesContract.UiState> = _uiState.asStateFlow()

        private val _uiEffect = Channel<RoutinesContract.UiEffect>(Channel.BUFFERED)
        val uiEffect = _uiEffect.receiveAsFlow()
        internal val pendingDeletionSnapshots = mutableMapOf<Long, PendingRoutineDeletion>()
        internal var nextDeletionToken = 0L
        internal var nextEditorSessionId = 0L
        internal var nextDraftHabitTempId = 0L

        // The day the timeline was last brought up to date with (#438). The view model is created
        // at startup, ahead of the tab, and can outlive a midnight before the tab is first shown.
        internal var lastSeenToday: LocalDate = _uiState.value.selectedDate

        // Set only when this screen has told the user their reminders need permission — a request
        // after a save, or the revoked-permission dialog. The "reminders are active again" message
        // answers that, so it is shown once when permission comes back and never otherwise (#437).
        internal var remindersAwaitingPermission = false

        // The reminder lookup behind the revoked-permission check, kept so a newer check or
        // clearing every reminder can cancel it: a lookup that finishes after either would act on
        // reminders that no longer matter.
        internal var permissionLookupJob: Job? = null

        init {
            loadData()
            observeVacationPeriods()
        }

        fun onEvent(event: UiEvent) {
            when (event) {
                is UiEvent.ShowHabitBottomSheet -> showHabitBottomSheet(event)
                is UiEvent.ShowHabitChainBottomSheet -> showHabitChainBottomSheet(event.habitChain)
                is UiEvent.HideHabitBottomSheet -> hideHabitBottomSheet()
                is UiEvent.SetSelectedTab -> setSelectedTab(event.tab)
                is UiEvent.SetHabitType -> setHabitType(event.habitType)
                is UiEvent.CreateOrUpdateHabit -> createOrUpdateHabit(event)
                is UiEvent.CreateOrUpdateHabitChain -> createOrUpdateHabitChain(event)
                is UiEvent.ToggleHabitCompletion -> toggleHabitCompletion(event)
                is UiEvent.ShowDeleteHabitConfirmation -> showDeleteHabitConfirmation(event.habit)
                is UiEvent.HideDeleteHabitConfirmation -> hideDeleteHabitConfirmation()
                is UiEvent.DeleteHabit -> deleteHabit()
                is UiEvent.ShowDeleteHabitChainConfirmation -> confirmDeleteChain(event.habitChain)
                is UiEvent.HideDeleteHabitChainConfirmation -> hideDeleteHabitChainConfirmation()
                is UiEvent.DeleteHabitChain -> deleteHabitChain(event.deleteHabits)
                is UiEvent.HideEmptyHabitChainConfirmation -> hideEmptyHabitChainConfirmation()
                is UiEvent.ConfirmDeleteEmptyHabitChain -> confirmDeleteEmptyHabitChain()
                is UiEvent.HideClearRemindersConfirmation -> hideClearRemindersConfirmation()
                is UiEvent.ConfirmClearRemindersAndProceed -> confirmClearRemindersAndProceed()
                is UiEvent.SetReminder -> setReminder(event)
                is UiEvent.ClearReminder -> clearReminder()
                is UiEvent.SetColorKey -> setColorKey(event.colorKey)
                is UiEvent.ClearColor -> clearColor()
                is UiEvent.SetIcon -> setIcon(event.icon)
                is UiEvent.ClearIcon -> clearIcon()
                is UiEvent.SetRepeatDays -> setRepeatDays(event.days)
                is UiEvent.ClearHabitErrors -> clearHabitErrors()
                is UiEvent.SelectDate -> selectDate(event.date)
                is UiEvent.SelectToday -> selectToday()
                is UiEvent.DismissPermissionRequestDialog -> dismissPermissionRequestDialog()
                is UiEvent.DismissPermissionRevokedDialog -> dismissPermissionRevokedDialog()
                is UiEvent.ConfirmClearAllHabitReminders -> confirmClearAllHabitReminders()
                is UiEvent.OnPermissionsGranted -> onPermissionsGranted()
                is UiEvent.UndoDeletion -> undoDeletion(event.token)
                is UiEvent.DismissDeletionUndo -> dismissDeletionUndo(event.token)
                is UiEvent.OpenChainHabitEditor -> openChainHabitEditor(event)
                is UiEvent.OpenDraftHabitEditor -> openDraftHabitEditor(event)
                is UiEvent.OpenNewChainHabitEditor -> openNewChainHabitEditor(event)
                is UiEvent.ReturnToParentChain -> returnToParentChain()
                is UiEvent.SaveChainHabit -> saveChainHabit(event)
                is UiEvent.AddExistingHabitToChain -> addExistingHabitToChain(event)
                is UiEvent.RemoveChainMember -> removeChainMember(event)
                is UiEvent.ReorderChainMembers -> reorderChainMembers(event)
                is UiEvent.DeleteDraftHabit -> deleteDraftHabit(event.tempId)
            }
        }

        internal suspend fun showSnackbar(
            @StringRes messageResId: Int,
            formatArgs: List<Any> = emptyList(),
            @StringRes actionResId: Int? = null,
            deletionToken: Long? = null,
        ) {
            _uiEffect.send(
                RoutinesContract.UiEffect.ShowSnackbar(
                    messageResId = messageResId,
                    formatArgs = formatArgs,
                    actionResId = actionResId,
                    deletionToken = deletionToken,
                ),
            )
        }

        fun openHabitFromNotification(habitId: Long) {
            openHabitFromNotificationInternal(habitId)
        }

        fun openHabitChainFromNotification(
            chainId: Long,
            scheduledDate: LocalDate? = null,
        ) {
            openHabitChainFromNotificationInternal(chainId, scheduledDate)
        }

        fun checkPermissionsAndSyncReminders() {
            checkPermissionsAndSyncRemindersInternal()
        }

        /** See [onTabShownOn]: the Routines tab is in view, today being the system date. */
        fun onTabShown() {
            onTabShownOn(today = Clock.System.todayIn(TimeZone.currentSystemDefault()))
        }
    }
