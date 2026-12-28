package com.mandrecode.tempo.features.routines.presentation

import android.database.SQLException
import android.util.Log
import androidx.annotation.StringRes
import androidx.lifecycle.viewModelScope
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.domain.model.DayOfWeek
import com.mandrecode.tempo.core.domain.model.ScheduleResult
import com.mandrecode.tempo.core.domain.model.VacationPeriod
import com.mandrecode.tempo.core.domain.util.ValidationResult
import com.mandrecode.tempo.core.domain.util.ValidationUtils
import com.mandrecode.tempo.core.ui.model.PermissionInfo
import com.mandrecode.tempo.core.ui.util.toUserFacingMessage
import com.mandrecode.tempo.features.routines.domain.model.Habit
import com.mandrecode.tempo.features.routines.domain.model.HabitChain
import com.mandrecode.tempo.features.routines.domain.model.HabitType
import com.mandrecode.tempo.features.routines.domain.usecase.CreateHabitUseCase
import com.mandrecode.tempo.features.routines.domain.usecase.CreateOrUpdateHabitChainUseCase
import com.mandrecode.tempo.features.routines.domain.usecase.UpdateHabitUseCase
import com.mandrecode.tempo.features.routines.domain.util.HabitReminderDateUtil
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.HabitFormState
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.HabitSheetTab
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.PendingHabitChainData
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.UiEvent
import com.mandrecode.tempo.util.findChainForHabit
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList
import kotlinx.collections.immutable.toPersistentSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.todayIn
import java.io.IOException
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

private const val ROUTINES_VIEW_MODEL_TAG = "RoutinesViewModel"

private suspend fun RoutinesViewModel.showErrorSnackbar(
    @StringRes messageResId: Int,
    throwable: Throwable,
) {
    showSnackbar(messageResId, listOf(throwable.toUserFacingMessage()))
}

private fun logRecoverableFailure(
    message: String,
    throwable: Throwable,
) {
    Log.w(ROUTINES_VIEW_MODEL_TAG, message, throwable)
}

private fun markChainLinkFailed(throwable: Throwable): Boolean {
    logRecoverableFailure("Unable to link habit to chain", throwable)
    return true
}

/**
 * Keeps the vacation periods in UI state so the history dots and streak labels can be rendered
 * from state alone — no composable ever reaches for the repository itself. [isVacationModeActive]
 * is derived here too, for the paused badge on the Routines title.
 */
internal fun RoutinesViewModel.observeVacationPeriods() {
    viewModelScope.launch {
        vacationModeRepository.periods.collect { periods ->
            val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
            mutableUiState.update {
                it.copy(
                    vacationPeriods = periods.toPersistentList(),
                    isVacationModeActive = VacationPeriod.activeOn(periods, today) != null,
                )
            }
        }
    }
}

internal fun RoutinesViewModel.loadData() {
    viewModelScope.launch {
        combine(
            habitRepository.getAllHabits(),
            habitChainRepository.getAllHabitChains(),
        ) { habits, habitChains ->
            Pair(habits, habitChains)
        }.catch { exception ->
            if (exception is CancellationException) {
                throw exception
            }
            mutableUiState.update { it.copy(isLoading = false) }
            showSnackbar(
                R.string.msg_error_loading_data,
                listOf(exception.toUserFacingMessage()),
            )
        }.collect { (habits, habitChains) ->
            mutableUiState.update { currentState ->
                val (scheduled, unscheduled) =
                    computeTimelineItems(habits, habitChains, currentState.selectedDate)
                currentState.copy(
                    habits = habits.toPersistentList(),
                    habitChains = habitChains.toPersistentList(),
                    isLoading = false,
                    scheduledTimelineItems =
                        if (scheduled == currentState.scheduledTimelineItems) {
                            currentState.scheduledTimelineItems
                        } else {
                            scheduled
                        },
                    unscheduledTimelineItems =
                        if (unscheduled == currentState.unscheduledTimelineItems) {
                            currentState.unscheduledTimelineItems
                        } else {
                            unscheduled
                        },
                )
            }
        }
    }
}

internal fun RoutinesViewModel.showHabitBottomSheet(
    habit: Habit? = null,
    tab: HabitSheetTab = HabitSheetTab.HABIT,
    chainId: Long? = null,
) {
    val owningChain =
        habit?.let { findChainForHabit(it, mutableUiState.value.habitChains) }
    if (habit != null && owningChain != null) {
        openChainedHabitDirectly(habit = habit, owningChain = owningChain)
        return
    }
    val chain =
        chainId?.let { id ->
            mutableUiState.value.habitChains.find { it.id == id }
        }
    val editorSessionId = ++nextEditorSessionId
    mutableUiState.update {
        it.copy(
            habitForm =
                HabitFormState(
                    isVisible = true,
                    editorSessionId = editorSessionId,
                    editingHabit = habit,
                    targetChainId = chainId,
                    reminderDate = habit?.reminderDate,
                    selectedColorKey = chain?.colorKey ?: habit?.colorKey,
                    selectedIcon = habit?.icon,
                    selectedTab = tab,
                    selectedHabitType = habit?.habitType ?: HabitType.BUILD,
                    shouldAutoSelectColor = habit == null && chainId == null,
                    selectedRepeatDays = habit?.repeatDays?.toPersistentSet(),
                    shouldAutoSelectIcon = habit == null,
                ),
        )
    }
}

internal fun RoutinesViewModel.showHabitChainBottomSheet(habitChain: HabitChain? = null) {
    val editorSessionId = ++nextEditorSessionId
    mutableUiState.update {
        it.copy(
            habitForm =
                HabitFormState(
                    isVisible = true,
                    editorSessionId = editorSessionId,
                    editingHabitChain = habitChain,
                    reminderDate = habitChain?.periodicReminder,
                    selectedColorKey = habitChain?.colorKey,
                    selectedIcon = habitChain?.icon,
                    selectedTab = HabitSheetTab.HABIT_CHAIN,
                    shouldAutoSelectColor = habitChain == null,
                    selectedRepeatDays = habitChain?.repeatDays?.toPersistentSet(),
                    shouldAutoSelectIcon = habitChain == null,
                    chainMembers =
                        habitChain
                            ?.habitIds
                            ?.map(RoutinesContract.ChainMemberRef::Existing)
                            .orEmpty()
                            .toPersistentList(),
                    draftChainTitle = habitChain?.title.orEmpty(),
                    draftChainDescription = habitChain?.description.orEmpty(),
                ),
        )
    }
}

internal fun RoutinesViewModel.hideHabitBottomSheet() {
    mutableUiState.update {
        it.copy(habitForm = HabitFormState())
    }
}

internal fun RoutinesViewModel.setSelectedTab(tab: HabitSheetTab) {
    mutableUiState.update { it.copy(habitForm = it.habitForm.copy(selectedTab = tab)) }
}

internal fun RoutinesViewModel.setHabitType(habitType: HabitType) {
    if (mutableUiState.value.habitForm.selectedHabitType == habitType) return
    mutableUiState.update {
        val updatedForm = it.habitForm.copy(selectedHabitType = habitType)
        val formWithDefaults =
            if (habitType == HabitType.QUIT) {
                val reminderWasMissing = updatedForm.reminderDate == null
                val withReminder =
                    if (reminderWasMissing) {
                        val eveningReminder =
                            HabitReminderDateUtil.nextUpcomingTime(
                                hour = HabitReminderDateUtil.QUIT_DEFAULT_REMINDER_HOUR,
                            )
                        updatedForm.copy(
                            reminderDate = eveningReminder,
                            quitDefaultReminderApplied = true,
                        )
                    } else {
                        updatedForm
                    }
                val withRepeatSnapshot =
                    if (!withReminder.quitRepeatDaysCleared) {
                        withReminder.copy(
                            quitClearedRepeatDays = withReminder.selectedRepeatDays,
                            quitRepeatDaysCleared = true,
                        )
                    } else {
                        withReminder
                    }
                withRepeatSnapshot.copy(
                    selectedRepeatDays = null,
                )
            } else {
                var revertedForm = updatedForm
                if (revertedForm.quitDefaultReminderApplied) {
                    revertedForm = revertedForm.copy(reminderDate = null)
                }
                if (revertedForm.quitRepeatDaysCleared) {
                    revertedForm =
                        revertedForm.copy(
                            selectedRepeatDays = revertedForm.quitClearedRepeatDays,
                        )
                }
                revertedForm.copy(
                    quitDefaultReminderApplied = false,
                    quitClearedRepeatDays = null,
                    quitRepeatDaysCleared = false,
                )
            }
        it.copy(habitForm = formWithDefaults)
    }
}

internal fun RoutinesViewModel.setReminder(
    year: Int,
    month: Int,
    day: Int,
    hour: Int,
    minute: Int,
) {
    val reminderDate = LocalDateTime(year, month, day, hour, minute)
    mutableUiState.update {
        it.copy(
            habitForm =
                it.habitForm.copy(
                    reminderDate = reminderDate,
                    quitDefaultReminderApplied = false,
                ),
        )
    }
}

internal fun RoutinesViewModel.clearReminder() {
    mutableUiState.update {
        it.copy(
            habitForm =
                it.habitForm.copy(
                    reminderDate = null,
                    quitDefaultReminderApplied = false,
                ),
        )
    }
}

internal fun RoutinesViewModel.setColorKey(colorKey: String) {
    mutableUiState.update { it.copy(habitForm = it.habitForm.copy(selectedColorKey = colorKey)) }
}

internal fun RoutinesViewModel.clearColor() {
    mutableUiState.update { it.copy(habitForm = it.habitForm.copy(selectedColorKey = null)) }
}

internal fun RoutinesViewModel.setIcon(icon: String) {
    mutableUiState.update { state ->
        val editor = state.habitForm.chainHabitEditor
        if (editor != null) {
            state.copy(habitForm = state.habitForm.copy(chainHabitEditor = editor.copy(icon = icon)))
        } else {
            state.copy(habitForm = state.habitForm.copy(selectedIcon = icon))
        }
    }
}

internal fun RoutinesViewModel.clearIcon() {
    mutableUiState.update { state ->
        val editor = state.habitForm.chainHabitEditor
        if (editor != null) {
            state.copy(habitForm = state.habitForm.copy(chainHabitEditor = editor.copy(icon = null)))
        } else {
            state.copy(habitForm = state.habitForm.copy(selectedIcon = null))
        }
    }
}

@OptIn(ExperimentalTime::class)
internal fun RoutinesViewModel.createOrUpdateHabit(
    title: String,
    description: String,
    autoSave: Boolean = false,
) {
    if (mutableUiState.value.habitForm.chainHabitEditor != null) {
        saveChainHabit(title, description, autoSave)
        return
    }
    if (ValidationUtils.validateIcon(mutableUiState.value.habitForm.selectedIcon) is ValidationResult.TooLong ||
        ValidationUtils.validateColorKey(mutableUiState.value.habitForm.selectedColorKey) is ValidationResult.TooLong
    ) {
        return
    }

    val habitToEdit = mutableUiState.value.habitForm.editingHabit
    val currentTime = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
    val editingHabitChain =
        habitToEdit?.let { findChainForHabit(it, mutableUiState.value.habitChains) }
    val selectedHabitType =
        if (editingHabitChain != null) {
            HabitType.BUILD
        } else {
            mutableUiState.value.habitForm.selectedHabitType
        }
    val effectiveRepeatDays =
        if (selectedHabitType == HabitType.QUIT) null else mutableUiState.value.habitForm.selectedRepeatDays

    if (habitToEdit != null) {
        val habitChain = editingHabitChain
        val colorKeyToUse =
            if (habitChain != null) {
                habitChain.colorKey
            } else {
                mutableUiState.value.habitForm.selectedColorKey
            }
        val iconToUse = mutableUiState.value.habitForm.selectedIcon
        val reminderToUse =
            if (habitChain != null) null else mutableUiState.value.habitForm.reminderDate

        val updatedHabit =
            habitToEdit.copy(
                title = title,
                description = description,
                colorKey = colorKeyToUse,
                icon = iconToUse,
                reminderDate = reminderToUse,
                habitType = selectedHabitType,
                repeatDays = effectiveRepeatDays,
            )
        updateHabit(updatedHabit, autoSave)
    } else {
        val targetChainId = mutableUiState.value.habitForm.targetChainId
        val newHabit =
            Habit(
                title = title,
                description = description,
                colorKey = mutableUiState.value.habitForm.selectedColorKey,
                icon = mutableUiState.value.habitForm.selectedIcon,
                reminderDate = if (targetChainId != null) null else mutableUiState.value.habitForm.reminderDate,
                habitType = selectedHabitType,
                createdDate = currentTime,
                repeatDays = if (targetChainId != null) null else effectiveRepeatDays,
            )
        addHabit(newHabit)
    }
}

internal fun RoutinesViewModel.createOrUpdateHabitChain(
    title: String,
    description: String,
    habitIds: ImmutableList<Long>,
    autoSave: Boolean = false,
) {
    if (ValidationUtils.validateIcon(mutableUiState.value.habitForm.selectedIcon) is ValidationResult.TooLong ||
        ValidationUtils.validateColorKey(mutableUiState.value.habitForm.selectedColorKey) is ValidationResult.TooLong
    ) {
        return
    }

    val form = mutableUiState.value.habitForm
    val effectiveMembers =
        form.chainMembers.ifEmpty { habitIds.map(RoutinesContract.ChainMemberRef::Existing).toPersistentList() }
    if (effectiveMembers.isEmpty()) {
        handleEmptyHabitChainSubmission(form.editingHabitChain != null)
        return
    }
    val existingIds =
        effectiveMembers
            .mapNotNull { (it as? RoutinesContract.ChainMemberRef.Existing)?.habitId }
            .toPersistentList()
    val habitsWithReminders =
        mutableUiState.value.habits.filter {
            it.id in existingIds &&
                it.reminderDate != null &&
                it.id !in form.confirmedReminderClearHabitIds
        }
    if (habitsWithReminders.isNotEmpty()) {
        mutableUiState.update {
            it.copy(
                showClearRemindersConfirmationDialog = true,
                habitsWithRemindersToBeCleared = habitsWithReminders.toPersistentList(),
                pendingHabitChainData =
                    PendingHabitChainData(
                        title = title,
                        description = description,
                        habitIds = existingIds,
                        colorKey = form.selectedColorKey,
                        icon = form.selectedIcon,
                        autoSave = autoSave,
                        members = effectiveMembers,
                        draftHabits = form.draftHabits,
                    ),
            )
        }
    } else {
        proceedWithHabitChainCreation(
            title,
            description,
            existingIds,
            form.selectedColorKey,
            form.selectedIcon,
            autoSave,
            membersOverride = effectiveMembers,
            draftsOverride = form.draftHabits,
        )
    }
}

private fun RoutinesViewModel.handleEmptyHabitChainSubmission(isEditing: Boolean) {
    if (isEditing) {
        mutableUiState.update { it.copy(showEmptyHabitChainConfirmationDialog = true) }
    } else {
        viewModelScope.launch { showSnackbar(R.string.msg_error_empty_habit_chain) }
    }
}

internal fun RoutinesViewModel.proceedWithHabitChainCreation(
    title: String,
    description: String,
    habitIds: ImmutableList<Long>,
    colorKey: String?,
    icon: String?,
    autoSave: Boolean = false,
    membersOverride: List<RoutinesContract.ChainMemberRef> = emptyList(),
    draftsOverride: List<RoutinesContract.HabitDraftItem> = emptyList(),
) {
    viewModelScope.launch {
        try {
            val form = mutableUiState.value.habitForm
            val params =
                CreateOrUpdateHabitChainUseCase.Params(
                    title = title,
                    description = description,
                    habitIds = habitIds,
                    colorKey = colorKey,
                    icon = icon,
                    reminderDate = form.reminderDate,
                    repeatDays = form.selectedRepeatDays,
                    editingHabitChain = form.editingHabitChain,
                    members =
                        buildUseCaseMembers(
                            members = membersOverride.ifEmpty { form.chainMembers },
                            draftHabits = draftsOverride.ifEmpty { form.draftHabits },
                            fallbackHabitIds = habitIds,
                        ),
                )
            val result = createOrUpdateHabitChainUseCase(params)
            when (result) {
                is CreateOrUpdateHabitChainUseCase.Result.ValidationError -> {
                    handleHabitChainValidationError(result.type)
                }

                is CreateOrUpdateHabitChainUseCase.Result.Success -> {
                    handleChainSaveSuccess(result, autoSave)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            showErrorSnackbar(R.string.msg_habit_chain_save_error, e)
        } catch (e: SQLException) {
            showErrorSnackbar(R.string.msg_habit_chain_save_error, e)
        } catch (e: IllegalArgumentException) {
            showErrorSnackbar(R.string.msg_habit_chain_save_error, e)
        } catch (e: IllegalStateException) {
            showErrorSnackbar(R.string.msg_habit_chain_save_error, e)
        }
    }
}

private suspend fun RoutinesViewModel.handleChainSaveSuccess(
    result: CreateOrUpdateHabitChainUseCase.Result.Success,
    autoSave: Boolean,
) {
    val isGenericSuccess =
        !result.reminderAdvanced &&
            (
                result.messageResId == R.string.msg_habit_chain_updated_success ||
                    result.messageResId == R.string.msg_habit_chain_created_success
            )
    if (!autoSave || !isGenericSuccess) {
        showSnackbar(result.messageResId)
    }
    if (autoSave) {
        result.chain?.let { savedChain ->
            mutableUiState.update { state ->
                state.copy(
                    habitForm =
                        state.habitForm.copy(
                            editingHabitChain = savedChain,
                            chainMembers =
                                savedChain.habitIds
                                    .map(RoutinesContract.ChainMemberRef::Existing)
                                    .toPersistentList(),
                            draftHabits = persistentListOf(),
                        ),
                )
            }
        }
    } else {
        hideHabitBottomSheet()
    }
}

internal fun RoutinesViewModel.confirmClearRemindersAndProceed() {
    val state = mutableUiState.value
    if (state.pendingChainHabitToAdd != null) {
        confirmAddPendingHabitToChain()
        hideClearRemindersConfirmation()
        return
    }
    val pendingData = state.pendingHabitChainData
    if (pendingData != null) {
        proceedWithHabitChainCreation(
            pendingData.title,
            pendingData.description,
            pendingData.habitIds,
            pendingData.colorKey,
            pendingData.icon,
            pendingData.autoSave,
            membersOverride = pendingData.members,
            draftsOverride = pendingData.draftHabits,
        )
    }
    hideClearRemindersConfirmation()
}

internal fun RoutinesViewModel.hideClearRemindersConfirmation() {
    mutableUiState.update {
        it.copy(
            showClearRemindersConfirmationDialog = false,
            habitsWithRemindersToBeCleared = persistentListOf(),
            pendingHabitChainData = null,
            pendingChainHabitToAdd = null,
        )
    }
}

internal fun RoutinesViewModel.addHabit(habit: Habit) {
    val targetChainId = mutableUiState.value.habitForm.targetChainId
    viewModelScope.launch {
        try {
            when (val result = createHabitUseCase(habit)) {
                is CreateHabitUseCase.Result.ValidationError -> {
                    handleHabitValidationError(result.type)
                }

                is CreateHabitUseCase.Result.Success -> {
                    var chainLinkFailed = false
                    if (targetChainId != null) {
                        try {
                            val linked = addHabitToChain(result.habitId, targetChainId)
                            chainLinkFailed = !linked
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: IOException) {
                            chainLinkFailed = markChainLinkFailed(e)
                        } catch (e: SQLException) {
                            chainLinkFailed = markChainLinkFailed(e)
                        } catch (e: IllegalArgumentException) {
                            chainLinkFailed = markChainLinkFailed(e)
                        } catch (e: IllegalStateException) {
                            chainLinkFailed = markChainLinkFailed(e)
                        }
                    }
                    val messageResId = resolveAddHabitMessage(chainLinkFailed, result)
                    hideHabitBottomSheet()
                    showSnackbar(messageResId)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            showErrorSnackbar(R.string.msg_habit_create_error, e)
        } catch (e: SQLException) {
            showErrorSnackbar(R.string.msg_habit_create_error, e)
        } catch (e: IllegalArgumentException) {
            showErrorSnackbar(R.string.msg_habit_create_error, e)
        } catch (e: IllegalStateException) {
            showErrorSnackbar(R.string.msg_habit_create_error, e)
        }
    }
}

@StringRes
private fun RoutinesViewModel.resolveAddHabitMessage(
    chainLinkFailed: Boolean,
    result: CreateHabitUseCase.Result.Success,
): Int =
    when {
        chainLinkFailed -> {
            R.string.msg_habit_created_chain_link_failed
        }

        result.scheduleResult is ScheduleResult.PermissionError -> {
            requestReminderPermission()
            R.string.msg_permission_needed
        }

        result.scheduleResult is ScheduleResult.Failure -> {
            R.string.msg_habit_create_failed_scheduling
        }

        result.reminderAdvanced -> {
            R.string.msg_habit_created_reminder_advanced
        }

        else -> {
            R.string.msg_habit_created_success
        }
    }

internal suspend fun RoutinesViewModel.addHabitToChain(
    habitId: Long,
    chainId: Long,
): Boolean {
    val chain = habitChainRepository.getHabitChainById(chainId) ?: return false
    if (habitId in chain.habitIds) return true
    val newHabitIds = chain.habitIds + habitId
    if (ValidationUtils.validateHabitChainSize(newHabitIds.size) != ValidationResult.Valid) {
        return false
    }
    val updatedChain = chain.copy(habitIds = newHabitIds)
    habitChainRepository.updateHabitChain(updatedChain)
    return true
}

internal fun RoutinesViewModel.updateHabit(
    habit: Habit,
    autoSave: Boolean = false,
) {
    viewModelScope.launch {
        try {
            when (val result = updateHabitUseCase(habit)) {
                is UpdateHabitUseCase.Result.ValidationError -> {
                    handleHabitValidationError(result.type)
                }

                is UpdateHabitUseCase.Result.Success -> {
                    val messageResId =
                        when {
                            result.scheduleResult is ScheduleResult.PermissionError -> {
                                requestReminderPermission()
                                R.string.msg_permission_needed
                            }

                            result.scheduleResult is ScheduleResult.Failure -> {
                                R.string.msg_habit_update_failed_scheduling
                            }

                            result.reminderAdvanced -> {
                                R.string.msg_habit_updated_reminder_advanced
                            }

                            autoSave -> {
                                null
                            }

                            else -> {
                                R.string.msg_habit_updated_success
                            }
                        }
                    if (!autoSave) {
                        hideHabitBottomSheet()
                    }
                    if (messageResId != null) {
                        showSnackbar(messageResId)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            showErrorSnackbar(R.string.msg_habit_update_error, e)
        } catch (e: SQLException) {
            showErrorSnackbar(R.string.msg_habit_update_error, e)
        } catch (e: IllegalArgumentException) {
            showErrorSnackbar(R.string.msg_habit_update_error, e)
        } catch (e: IllegalStateException) {
            showErrorSnackbar(R.string.msg_habit_update_error, e)
        }
    }
}

internal fun RoutinesViewModel.handleHabitValidationError(type: CreateHabitUseCase.ValidationErrorType) {
    when (type) {
        CreateHabitUseCase.ValidationErrorType.TITLE_EMPTY -> {
            mutableUiState.update { it.copy(habitForm = it.habitForm.copy(titleError = R.string.task_title_required)) }
        }

        CreateHabitUseCase.ValidationErrorType.TITLE_TOO_LONG -> {
            mutableUiState.update { it.copy(habitForm = it.habitForm.copy(titleError = R.string.error_habit_title_too_long)) }
        }

        CreateHabitUseCase.ValidationErrorType.DESCRIPTION_TOO_LONG -> {
            mutableUiState.update { it.copy(habitForm = it.habitForm.copy(descriptionError = R.string.error_habit_description_too_long)) }
        }
    }
}

internal fun RoutinesViewModel.handleHabitChainValidationError(type: CreateOrUpdateHabitChainUseCase.ValidationErrorType) {
    when (type) {
        CreateOrUpdateHabitChainUseCase.ValidationErrorType.TITLE_EMPTY -> {
            mutableUiState.update { it.copy(habitForm = it.habitForm.copy(titleError = R.string.task_title_required)) }
        }

        CreateOrUpdateHabitChainUseCase.ValidationErrorType.TITLE_TOO_LONG -> {
            mutableUiState.update { it.copy(habitForm = it.habitForm.copy(titleError = R.string.error_habit_title_too_long)) }
        }

        CreateOrUpdateHabitChainUseCase.ValidationErrorType.DESCRIPTION_TOO_LONG -> {
            mutableUiState.update { it.copy(habitForm = it.habitForm.copy(descriptionError = R.string.error_habit_description_too_long)) }
        }

        CreateOrUpdateHabitChainUseCase.ValidationErrorType.TOO_MANY_HABITS -> {
            viewModelScope.launch { showSnackbar(R.string.error_habit_chain_too_long) }
        }

        CreateOrUpdateHabitChainUseCase.ValidationErrorType.QUIT_HABITS_NOT_ALLOWED -> {
            viewModelScope.launch { showSnackbar(R.string.error_habit_chain_quit_not_allowed) }
        }

        CreateOrUpdateHabitChainUseCase.ValidationErrorType.HABIT_ALREADY_IN_CHAIN -> {
            viewModelScope.launch { showSnackbar(R.string.error_habit_already_in_chain) }
        }
    }
}

internal fun RoutinesViewModel.showDeleteHabitConfirmation(habit: Habit) {
    mutableUiState.update {
        it.copy(
            habitToDelete = habit,
            showDeleteHabitConfirmationDialog = true,
        )
    }
}

internal fun RoutinesViewModel.hideDeleteHabitConfirmation() {
    mutableUiState.update {
        it.copy(
            habitToDelete = null,
            showDeleteHabitConfirmationDialog = false,
        )
    }
}

internal fun RoutinesViewModel.deleteHabit() {
    val habit = mutableUiState.value.habitToDelete ?: return
    viewModelScope.launch {
        try {
            val snapshot = deleteHabitUseCase(habit)
            hideDeleteHabitConfirmation()
            if (mutableUiState.value.habitForm.chainHabitEditor != null) {
                handleDeletedChainedHabitIfOpen(habit)
            } else {
                hideHabitBottomSheet()
            }
            val token = storePendingDeletion(PendingRoutineDeletion.Habit(snapshot))
            showSnackbar(
                messageResId = R.string.msg_habit_deleted_success,
                actionResId = R.string.undo,
                deletionToken = token,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            showErrorSnackbar(R.string.msg_habit_delete_error, e)
        } catch (e: SQLException) {
            showErrorSnackbar(R.string.msg_habit_delete_error, e)
        } catch (e: IllegalArgumentException) {
            showErrorSnackbar(R.string.msg_habit_delete_error, e)
        } catch (e: IllegalStateException) {
            showErrorSnackbar(R.string.msg_habit_delete_error, e)
        }
    }
}

internal fun RoutinesViewModel.showHabitBottomSheet(event: UiEvent.ShowHabitBottomSheet) {
    showHabitBottomSheet(event.habit, event.tab, event.chainId)
}

internal fun RoutinesViewModel.createOrUpdateHabit(event: UiEvent.CreateOrUpdateHabit) {
    createOrUpdateHabit(event.title, event.description, event.autoSave)
}

internal fun RoutinesViewModel.createOrUpdateHabitChain(event: UiEvent.CreateOrUpdateHabitChain) {
    createOrUpdateHabitChain(event.title, event.description, event.habitIds, event.autoSave)
}

internal fun RoutinesViewModel.toggleHabitCompletion(event: UiEvent.ToggleHabitCompletion) {
    toggleHabitCompletion(event.habitId, event.isCompleted)
}

internal fun RoutinesViewModel.setReminder(event: UiEvent.SetReminder) {
    setReminder(event.year, event.month, event.day, event.hour, event.minute)
}

internal fun RoutinesViewModel.confirmDeleteChain(habitChain: HabitChain) {
    showDeleteHabitChainConfirmation(habitChain)
}

internal fun RoutinesViewModel.showDeleteHabitChainConfirmation(habitChain: HabitChain) {
    mutableUiState.update {
        it.copy(
            habitChainToDelete = habitChain,
            showDeleteHabitChainConfirmationDialog = true,
        )
    }
}

internal fun RoutinesViewModel.hideDeleteHabitChainConfirmation() {
    mutableUiState.update {
        it.copy(
            habitChainToDelete = null,
            showDeleteHabitChainConfirmationDialog = false,
        )
    }
}

internal fun RoutinesViewModel.deleteHabitChain(deleteHabits: Boolean = false) {
    val habitChain = mutableUiState.value.habitChainToDelete ?: return
    viewModelScope.launch {
        try {
            val snapshot = deleteHabitChainUseCase(habitChain, deleteHabits)
            hideDeleteHabitChainConfirmation()
            hideHabitBottomSheet()
            val token = storePendingDeletion(PendingRoutineDeletion.HabitChain(snapshot))
            showSnackbar(
                messageResId = R.string.msg_habit_chain_deleted_success,
                actionResId = R.string.undo,
                deletionToken = token,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            showErrorSnackbar(R.string.msg_habit_chain_delete_error, e)
        } catch (e: SQLException) {
            showErrorSnackbar(R.string.msg_habit_chain_delete_error, e)
        } catch (e: IllegalArgumentException) {
            showErrorSnackbar(R.string.msg_habit_chain_delete_error, e)
        } catch (e: IllegalStateException) {
            showErrorSnackbar(R.string.msg_habit_chain_delete_error, e)
        }
    }
}

internal fun RoutinesViewModel.showEmptyHabitChainConfirmation() {
    mutableUiState.update {
        it.copy(showEmptyHabitChainConfirmationDialog = true)
    }
}

internal fun RoutinesViewModel.hideEmptyHabitChainConfirmation() {
    mutableUiState.update {
        it.copy(showEmptyHabitChainConfirmationDialog = false)
    }
}

internal fun RoutinesViewModel.confirmDeleteEmptyHabitChain() {
    val habitChain = mutableUiState.value.habitForm.editingHabitChain
    if (habitChain != null) {
        viewModelScope.launch {
            try {
                val snapshot = deleteHabitChainUseCase(habitChain, deleteHabits = false)
                hideEmptyHabitChainConfirmation()
                hideHabitBottomSheet()
                val token = storePendingDeletion(PendingRoutineDeletion.HabitChain(snapshot))
                showSnackbar(
                    messageResId = R.string.msg_habit_chain_deleted_success,
                    actionResId = R.string.undo,
                    deletionToken = token,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                showErrorSnackbar(R.string.msg_habit_chain_delete_error, e)
            } catch (e: SQLException) {
                showErrorSnackbar(R.string.msg_habit_chain_delete_error, e)
            } catch (e: IllegalArgumentException) {
                showErrorSnackbar(R.string.msg_habit_chain_delete_error, e)
            } catch (e: IllegalStateException) {
                showErrorSnackbar(R.string.msg_habit_chain_delete_error, e)
            }
        }
    } else {
        hideEmptyHabitChainConfirmation()
    }
}

internal fun RoutinesViewModel.toggleHabitCompletion(
    habitId: Long,
    isCompleted: Boolean,
) {
    viewModelScope.launch {
        try {
            val selectedDate = mutableUiState.value.selectedDate
            toggleHabitCompletionUseCase(habitId, isCompleted, selectedDate)

            refreshEditingHabitStateIfNeeded(habitId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            showErrorSnackbar(R.string.msg_habit_update_error, e)
        } catch (e: SQLException) {
            showErrorSnackbar(R.string.msg_habit_update_error, e)
        } catch (e: IllegalArgumentException) {
            showErrorSnackbar(R.string.msg_habit_update_error, e)
        } catch (e: IllegalStateException) {
            showErrorSnackbar(R.string.msg_habit_update_error, e)
        }
    }
}

internal suspend fun RoutinesViewModel.refreshEditingHabitStateIfNeeded(toggledHabitId: Long) {
    val form = mutableUiState.value.habitForm
    if (form.editingHabit?.id == toggledHabitId || form.chainHabitEditor?.editingHabit?.id == toggledHabitId) {
        refreshHabitForForm(toggledHabitId)?.let { refreshed ->
            mutableUiState.update { state ->
                val currentForm = state.habitForm
                state.copy(
                    habitForm =
                        currentForm.copy(
                            editingHabit =
                                if (currentForm.editingHabit?.id == toggledHabitId) {
                                    refreshed
                                } else {
                                    currentForm.editingHabit
                                },
                            chainHabitEditor =
                                if (currentForm.chainHabitEditor?.editingHabit?.id == toggledHabitId) {
                                    currentForm.chainHabitEditor.copy(editingHabit = refreshed)
                                } else {
                                    currentForm.chainHabitEditor
                                },
                        ),
                )
            }
        }
    }
    val editingChain = mutableUiState.value.habitForm.editingHabitChain
    if (editingChain != null && toggledHabitId in editingChain.habitIds) {
        refreshHabitChainForForm(editingChain.id)?.let { refreshedChain ->
            mutableUiState.update {
                it.copy(habitForm = it.habitForm.copy(editingHabitChain = refreshedChain))
            }
        }
    }
}

private suspend fun RoutinesViewModel.refreshHabitForForm(habitId: Long): Habit? =
    try {
        habitRepository.getHabitById(habitId)
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        logRecoverableFailure("Unable to refresh edited habit", e)
        null
    } catch (e: SQLException) {
        logRecoverableFailure("Unable to refresh edited habit", e)
        null
    } catch (e: IllegalArgumentException) {
        logRecoverableFailure("Unable to refresh edited habit", e)
        null
    } catch (e: IllegalStateException) {
        logRecoverableFailure("Unable to refresh edited habit", e)
        null
    }

private suspend fun RoutinesViewModel.refreshHabitChainForForm(chainId: Long): HabitChain? =
    try {
        habitChainRepository.getHabitChainById(chainId)
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        logRecoverableFailure("Unable to refresh edited habit chain", e)
        null
    } catch (e: SQLException) {
        logRecoverableFailure("Unable to refresh edited habit chain", e)
        null
    } catch (e: IllegalArgumentException) {
        logRecoverableFailure("Unable to refresh edited habit chain", e)
        null
    } catch (e: IllegalStateException) {
        logRecoverableFailure("Unable to refresh edited habit chain", e)
        null
    }

internal fun RoutinesViewModel.openHabitFromNotificationInternal(habitId: Long) {
    viewModelScope.launch {
        val habit = habitRepository.getHabitById(habitId)
        if (habit != null) {
            showHabitBottomSheet(habit)
        }
    }
}

internal fun RoutinesViewModel.openHabitChainFromNotificationInternal(
    chainId: Long,
    scheduledDate: LocalDate?,
) {
    viewModelScope.launch {
        val habitChain = habitChainRepository.getHabitChainById(chainId)
        if (habitChain != null) {
            if (scheduledDate != null) {
                selectDate(scheduledDate)
            }
            showHabitChainBottomSheet(habitChain)
        }
    }
}

/**
 * The Routines tab has come into view, or the app back to the front with it showing (#438). If a
 * new day has started since the timeline was last looked at, a timeline still on the old "today"
 * moves to the new one — checking a routine off would otherwise record it against yesterday. A day
 * the user picked themselves is left alone. Whether vacation mode is active is re-read for [today]
 * as well.
 */
internal fun RoutinesViewModel.onTabShownOn(today: LocalDate) {
    // The paused badge is only recomputed when the periods change, so a vacation that ended (or
    // began) overnight would otherwise keep showing yesterday's state.
    mutableUiState.update {
        it.copy(isVacationModeActive = VacationPeriod.activeOn(it.vacationPeriods, today) != null)
    }
    if (today == lastSeenToday) return
    if (uiState.value.selectedDate == lastSeenToday) selectDate(today)
    lastSeenToday = today
}

internal fun RoutinesViewModel.selectDate(date: LocalDate) {
    mutableUiState.update { currentState ->
        val (scheduled, unscheduled) =
            computeTimelineItems(currentState.habits, currentState.habitChains, date)
        currentState.copy(
            selectedDate = date,
            scheduledTimelineItems = scheduled,
            unscheduledTimelineItems = unscheduled,
        )
    }
}

internal fun RoutinesViewModel.selectPreviousDay() {
    mutableUiState.update { currentState ->
        val previousDay = currentState.selectedDate.minus(DatePeriod(days = 1))
        val (scheduled, unscheduled) =
            computeTimelineItems(currentState.habits, currentState.habitChains, previousDay)
        currentState.copy(
            selectedDate = previousDay,
            scheduledTimelineItems = scheduled,
            unscheduledTimelineItems = unscheduled,
        )
    }
}

internal fun RoutinesViewModel.selectNextDay() {
    mutableUiState.update { currentState ->
        val nextDay = currentState.selectedDate.plus(DatePeriod(days = 1))
        val (scheduled, unscheduled) =
            computeTimelineItems(currentState.habits, currentState.habitChains, nextDay)
        currentState.copy(
            selectedDate = nextDay,
            scheduledTimelineItems = scheduled,
            unscheduledTimelineItems = unscheduled,
        )
    }
}

@OptIn(ExperimentalTime::class)
internal fun RoutinesViewModel.selectToday() {
    selectTodayOn(today = Clock.System.todayIn(TimeZone.currentSystemDefault()))
}

internal fun RoutinesViewModel.selectTodayOn(today: LocalDate) {
    lastSeenToday = today
    if (uiState.value.selectedDate == today) return
    selectDate(today)
}

internal fun RoutinesViewModel.setRepeatDays(days: Set<DayOfWeek>?) {
    mutableUiState.update {
        it.copy(
            habitForm =
                it.habitForm.copy(
                    selectedRepeatDays = days?.toPersistentSet(),
                    quitClearedRepeatDays = null,
                    quitRepeatDaysCleared = false,
                ),
        )
    }
}

internal fun RoutinesViewModel.clearHabitErrors() {
    mutableUiState.update { state ->
        val editor = state.habitForm.chainHabitEditor
        if (editor != null) {
            if (editor.titleError == null && editor.descriptionError == null) {
                state
            } else {
                state.copy(
                    habitForm =
                        state.habitForm.copy(
                            chainHabitEditor = editor.copy(titleError = null, descriptionError = null),
                        ),
                )
            }
        } else if (state.habitForm.titleError == null && state.habitForm.descriptionError == null) {
            state
        } else {
            state.copy(
                habitForm =
                    state.habitForm.copy(
                        titleError = null,
                        descriptionError = null,
                    ),
            )
        }
    }
}

internal fun RoutinesViewModel.checkPermissionsAndSyncRemindersInternal() {
    val hasNotifications = permissionChecker.hasNotificationPermissions()
    val canScheduleAlarms = permissionChecker.canScheduleExactAlarms()
    val permissionInfo = PermissionInfo(hasNotifications, canScheduleAlarms)

    mutableUiState.update { it.copy(permissionInfo = permissionInfo) }

    permissionLookupJob?.cancel()
    if (!permissionInfo.areAllGranted) {
        permissionLookupJob =
            viewModelScope.launch {
                val habitsWithReminders = habitRepository.getHabitsWithReminders()
                // The lookup can outlast the grant itself: if permission came back meanwhile, the
                // grant has already been answered, and flagging now would announce it a second time.
                val stillMissing =
                    !(permissionChecker.hasNotificationPermissions() && permissionChecker.canScheduleExactAlarms())
                if (habitsWithReminders.isNotEmpty() && stillMissing) {
                    remindersAwaitingPermission = true
                    mutableUiState.update { it.copy(showPermissionRevokedDialog = true) }
                }
            }
    } else {
        onPermissionsGranted()
    }
}

internal fun RoutinesViewModel.requestReminderPermission() {
    remindersAwaitingPermission = true
    mutableUiState.update { it.copy(showPermissionRequestDialog = true) }
}

/**
 * Announces that reminders work again, but only to answer this screen's own request for
 * permission. Both the request flow and the resume check land here when permission comes back,
 * and only the first of them speaks.
 */
internal fun RoutinesViewModel.onPermissionsGranted() {
    if (!remindersAwaitingPermission) return
    remindersAwaitingPermission = false
    viewModelScope.launch {
        showSnackbar(R.string.msg_all_set_reminders_active)
    }
}

internal fun RoutinesViewModel.dismissPermissionRequestDialog() {
    mutableUiState.update { it.copy(showPermissionRequestDialog = false) }
}

internal fun RoutinesViewModel.dismissPermissionRevokedDialog() {
    mutableUiState.update { it.copy(showPermissionRevokedDialog = false) }
}

internal fun RoutinesViewModel.confirmClearAllHabitReminders() {
    permissionLookupJob?.cancel()
    viewModelScope.launch {
        clearAllHabitRemindersUseCase()
        remindersAwaitingPermission = false
        mutableUiState.update { it.copy(showPermissionRevokedDialog = false) }
        showSnackbar(R.string.msg_reminders_cleared)
    }
}

internal fun computeTimelineItems(
    habits: List<Habit>,
    habitChains: List<HabitChain>,
    selectedDate: LocalDate,
): Pair<ImmutableList<RoutinesContract.TimelineItem>, ImmutableList<RoutinesContract.TimelineItem>> {
    val selectedDayOfWeek = DayOfWeek.fromKotlinDayOfWeek(selectedDate.dayOfWeek)
    val habitIdsInChains = habitChains.flatMap { it.habitIds }.toSet()

    val filteredChains =
        habitChains.filter { chain ->
            chain.repeatDays == null ||
                chain.repeatDays.isEmpty() ||
                chain.repeatDays.contains(selectedDayOfWeek)
        }

    val filteredStandaloneHabits =
        habits
            .filter { habit -> !habitIdsInChains.contains(habit.id) }
            .filter { habit -> habit.habitType != HabitType.QUIT }
            .filter { habit ->
                habit.repeatDays == null ||
                    habit.repeatDays.isEmpty() ||
                    habit.repeatDays.contains(selectedDayOfWeek)
            }

    val items =
        buildList {
            filteredChains.forEach { chain ->
                add(
                    RoutinesContract.TimelineItem(
                        time =
                            chain.periodicReminder?.let { reminder ->
                                reminder.hour * 60 + reminder.minute
                            },
                        isChain = true,
                        chainId = chain.id,
                    ),
                )
            }
            filteredStandaloneHabits.forEach { habit ->
                add(
                    RoutinesContract.TimelineItem(
                        time =
                            habit.reminderDate?.let { reminder ->
                                reminder.hour * 60 + reminder.minute
                            },
                        isChain = false,
                        habitId = habit.id,
                    ),
                )
            }
        }

    return items
        .sortedWith(
            compareBy<RoutinesContract.TimelineItem> { it.time == null }
                .thenBy(nullsLast()) { it.time },
        ).partition { it.time != null }
        .let { (scheduled, unscheduled) ->
            scheduled.toPersistentList() to unscheduled.toPersistentList()
        }
}
