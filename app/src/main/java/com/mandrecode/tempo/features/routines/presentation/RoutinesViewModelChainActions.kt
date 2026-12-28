package com.mandrecode.tempo.features.routines.presentation

import android.database.SQLException
import android.util.Log
import androidx.lifecycle.viewModelScope
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.domain.util.ValidationResult
import com.mandrecode.tempo.core.domain.util.ValidationUtils
import com.mandrecode.tempo.core.ui.util.toUserFacingMessage
import com.mandrecode.tempo.features.routines.domain.model.Habit
import com.mandrecode.tempo.features.routines.domain.model.HabitChain
import com.mandrecode.tempo.features.routines.domain.model.HabitType
import com.mandrecode.tempo.features.routines.domain.usecase.CreateHabitUseCase
import com.mandrecode.tempo.features.routines.domain.usecase.UpdateHabitUseCase
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.ChainHabitEditorState
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.ChainMemberRef
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.HabitFormState
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.HabitSheetTab
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.UiEvent
import kotlinx.collections.immutable.toPersistentList
import kotlinx.collections.immutable.toPersistentSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import java.io.IOException
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

private const val CHAIN_ACTIONS_LOG_TAG = "RoutinesViewModel"

internal fun RoutinesViewModel.openChainedHabitDirectly(
    habit: Habit,
    owningChain: HabitChain,
) {
    val chainSessionId = ++nextEditorSessionId
    val habitSessionId = ++nextEditorSessionId
    mutableUiState.update {
        it.copy(
            habitForm =
                HabitFormState(
                    isVisible = true,
                    editorSessionId = chainSessionId,
                    editingHabitChain = owningChain,
                    selectedTab = HabitSheetTab.HABIT_CHAIN,
                    reminderDate = owningChain.periodicReminder,
                    selectedColorKey = owningChain.colorKey,
                    selectedIcon = owningChain.icon,
                    selectedRepeatDays = owningChain.repeatDays?.toPersistentSet(),
                    chainMembers = owningChain.habitIds.map(ChainMemberRef::Existing).toPersistentList(),
                    draftChainTitle = owningChain.title,
                    draftChainDescription = owningChain.description,
                    chainHabitEditor =
                        ChainHabitEditorState(
                            editorSessionId = habitSessionId,
                            enteredFromChain = false,
                            editingHabit = habit,
                            title = habit.title,
                            description = habit.description,
                            icon = habit.icon,
                        ),
                ),
        )
    }
}

internal fun RoutinesViewModel.openChainHabitEditor(event: UiEvent.OpenChainHabitEditor) {
    val sessionId = ++nextEditorSessionId
    mutableUiState.update { state ->
        state.copy(
            habitForm =
                state.habitForm.copy(
                    draftChainTitle = event.chainTitle,
                    draftChainDescription = event.chainDescription,
                    chainHabitEditor =
                        ChainHabitEditorState(
                            editorSessionId = sessionId,
                            enteredFromChain = true,
                            editingHabit = event.habit,
                            title = event.habit.title,
                            description = event.habit.description,
                            icon = event.habit.icon,
                        ),
                ),
        )
    }
}

internal fun RoutinesViewModel.openNewChainHabitEditor(event: UiEvent.OpenNewChainHabitEditor) {
    val sessionId = ++nextEditorSessionId
    mutableUiState.update { state ->
        state.copy(
            habitForm =
                state.habitForm.copy(
                    draftChainTitle = event.chainTitle,
                    draftChainDescription = event.chainDescription,
                    chainHabitEditor =
                        ChainHabitEditorState(
                            editorSessionId = sessionId,
                            enteredFromChain = true,
                            shouldAutoSelectIcon = true,
                        ),
                ),
        )
    }
}

internal fun RoutinesViewModel.returnToParentChain() {
    mutableUiState.update { state ->
        state.copy(habitForm = state.habitForm.copy(chainHabitEditor = null))
    }
}

internal fun RoutinesViewModel.saveChainHabit(event: UiEvent.SaveChainHabit) {
    saveChainHabit(event.title, event.description, event.autoSave)
}

internal fun RoutinesViewModel.saveChainHabit(
    title: String,
    description: String,
    autoSave: Boolean,
) {
    val form = mutableUiState.value.habitForm
    val editor = form.chainHabitEditor ?: return
    if (ValidationUtils.validateIcon(editor.icon) is ValidationResult.TooLong) return

    when {
        editor.editingHabit != null -> saveExistingChainHabit(form, editor, title, description, autoSave)
        editor.editingDraftTempId != null -> updateDraftHabit(editor, title, description, autoSave)
        form.editingHabitChain != null -> createAndLinkChainHabit(form, editor, title, description)
        else -> appendDraftHabit(editor, title, description)
    }
}

private fun RoutinesViewModel.saveExistingChainHabit(
    form: HabitFormState,
    editor: ChainHabitEditorState,
    title: String,
    description: String,
    autoSave: Boolean,
) {
    val editingHabit = editor.editingHabit ?: return
    val updatedHabit =
        editingHabit.copy(
            title = title,
            description = description,
            colorKey = form.selectedColorKey ?: form.editingHabitChain?.colorKey ?: editingHabit.colorKey,
            icon = editor.icon,
            reminderDate = null,
            repeatDays = null,
            habitType = HabitType.BUILD,
        )
    viewModelScope.launch {
        try {
            when (val result = updateHabitUseCase(updatedHabit)) {
                is UpdateHabitUseCase.Result.ValidationError -> {
                    handleChainHabitValidationError(result.type)
                }

                is UpdateHabitUseCase.Result.Success -> {
                    mutableUiState.update { state ->
                        val currentEditor = state.habitForm.chainHabitEditor ?: return@update state
                        state.copy(
                            habitForm =
                                state.habitForm.copy(
                                    chainHabitEditor =
                                        if (autoSave) {
                                            currentEditor.copy(
                                                editingHabit = updatedHabit,
                                                title = updatedHabit.title,
                                                description = updatedHabit.description,
                                                icon = updatedHabit.icon,
                                            )
                                        } else {
                                            null
                                        },
                                ),
                        )
                    }
                    if (!autoSave) showSnackbar(R.string.msg_habit_updated_success)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            showSnackbar(R.string.msg_habit_update_error, listOf(e.toUserFacingMessage()))
        } catch (e: SQLException) {
            showSnackbar(R.string.msg_habit_update_error, listOf(e.toUserFacingMessage()))
        } catch (e: IllegalArgumentException) {
            showSnackbar(R.string.msg_habit_update_error, listOf(e.toUserFacingMessage()))
        } catch (e: IllegalStateException) {
            showSnackbar(R.string.msg_habit_update_error, listOf(e.toUserFacingMessage()))
        }
    }
}

@OptIn(ExperimentalTime::class)
private fun RoutinesViewModel.createAndLinkChainHabit(
    form: HabitFormState,
    editor: ChainHabitEditorState,
    title: String,
    description: String,
) {
    val chain = form.editingHabitChain ?: return
    if (ValidationUtils.validateHabitChainSize(form.chainMembers.size + 1) is ValidationResult.TooManyItems) {
        viewModelScope.launch { showSnackbar(R.string.error_habit_chain_too_long) }
        return
    }
    val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
    val newHabit =
        Habit(
            title = title,
            description = description,
            colorKey = form.selectedColorKey ?: chain.colorKey,
            icon = editor.icon,
            reminderDate = null,
            repeatDays = null,
            habitType = HabitType.BUILD,
            createdDate = now,
        )
    viewModelScope.launch {
        try {
            when (val result = createHabitUseCase(newHabit)) {
                is CreateHabitUseCase.Result.ValidationError -> {
                    handleChainHabitValidationError(result.type)
                }

                is CreateHabitUseCase.Result.Success -> {
                    val linked = linkNewHabitToPersistedChain(result.habitId, chain)
                    returnToParentChain()
                    showSnackbar(
                        if (linked) {
                            R.string.msg_habit_created_success
                        } else {
                            R.string.msg_habit_created_chain_link_failed
                        },
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            showSnackbar(R.string.msg_habit_create_error, listOf(e.toUserFacingMessage()))
        } catch (e: SQLException) {
            showSnackbar(R.string.msg_habit_create_error, listOf(e.toUserFacingMessage()))
        } catch (e: IllegalArgumentException) {
            showSnackbar(R.string.msg_habit_create_error, listOf(e.toUserFacingMessage()))
        } catch (e: IllegalStateException) {
            showSnackbar(R.string.msg_habit_create_error, listOf(e.toUserFacingMessage()))
        }
    }
}

private suspend fun RoutinesViewModel.linkNewHabitToPersistedChain(
    habitId: Long,
    chain: HabitChain,
): Boolean =
    try {
        val latestChain =
            habitChainRepository.getHabitChainById(chain.id)
                ?: mutableUiState.value.habitForm.editingHabitChain
                ?: chain
        val currentIds =
            mutableUiState.value.habitForm.chainMembers
                .mapNotNull { (it as? ChainMemberRef.Existing)?.habitId }
        val updatedIds = if (habitId in currentIds) currentIds else currentIds + habitId
        val updatedChain = latestChain.copy(habitIds = updatedIds)
        habitChainRepository.updateHabitChain(updatedChain)
        mutableUiState.update { state ->
            state.copy(
                habitForm =
                    state.habitForm.copy(
                        editingHabitChain = updatedChain,
                        chainMembers = updatedIds.map(ChainMemberRef::Existing).toPersistentList(),
                    ),
            )
        }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        Log.w(CHAIN_ACTIONS_LOG_TAG, "Unable to link habit to chain", e)
        false
    } catch (e: SQLException) {
        Log.w(CHAIN_ACTIONS_LOG_TAG, "Unable to link habit to chain", e)
        false
    } catch (e: IllegalArgumentException) {
        Log.w(CHAIN_ACTIONS_LOG_TAG, "Unable to link habit to chain", e)
        false
    } catch (e: IllegalStateException) {
        Log.w(CHAIN_ACTIONS_LOG_TAG, "Unable to link habit to chain", e)
        false
    }
