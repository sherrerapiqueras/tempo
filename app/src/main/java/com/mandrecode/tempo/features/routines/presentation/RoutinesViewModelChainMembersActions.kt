package com.mandrecode.tempo.features.routines.presentation

import androidx.lifecycle.viewModelScope
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.domain.util.ValidationResult
import com.mandrecode.tempo.core.domain.util.ValidationUtils
import com.mandrecode.tempo.features.routines.domain.model.DraftHabit
import com.mandrecode.tempo.features.routines.domain.model.Habit
import com.mandrecode.tempo.features.routines.domain.model.HabitType
import com.mandrecode.tempo.features.routines.domain.usecase.CreateOrUpdateHabitChainUseCase
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.ChainMemberRef
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.UiEvent
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList
import kotlinx.collections.immutable.toPersistentSet
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal fun RoutinesViewModel.addExistingHabitToChain(event: UiEvent.AddExistingHabitToChain) {
    val state = mutableUiState.value
    val form = state.habitForm
    val habit = state.habits.find { it.id == event.habitId }
    if (habit == null || form.chainMembers.any { it == ChainMemberRef.Existing(event.habitId) }) return
    val editingChainId = form.editingHabitChain?.id
    val isInAnotherChain =
        state.habitChains.any { chain ->
            chain.id != editingChainId && event.habitId in chain.habitIds
        }
    when {
        habit.habitType == HabitType.QUIT -> {
            viewModelScope.launch { showSnackbar(R.string.error_habit_chain_quit_not_allowed) }
        }

        ValidationUtils.validateHabitChainSize(form.chainMembers.size + 1) is ValidationResult.TooManyItems -> {
            viewModelScope.launch { showSnackbar(R.string.error_habit_chain_too_long) }
        }

        isInAnotherChain -> {
            viewModelScope.launch { showSnackbar(R.string.error_habit_already_in_chain) }
        }

        habit.reminderDate != null -> {
            mutableUiState.update {
                it.copy(
                    showClearRemindersConfirmationDialog = true,
                    habitsWithRemindersToBeCleared = persistentListOf(habit),
                    pendingChainHabitToAdd = event.habitId,
                    habitForm =
                        it.habitForm.copy(
                            draftChainTitle = event.chainTitle,
                            draftChainDescription = event.chainDescription,
                        ),
                )
            }
        }

        else -> {
            appendExistingHabitToChain(event.habitId, event.chainTitle, event.chainDescription)
        }
    }
}

internal fun RoutinesViewModel.confirmAddPendingHabitToChain() {
    val state = mutableUiState.value
    val habitId = state.pendingChainHabitToAdd ?: return
    val form = state.habitForm
    mutableUiState.update { current ->
        current.copy(
            habitForm =
                current.habitForm.copy(
                    confirmedReminderClearHabitIds =
                        (current.habitForm.confirmedReminderClearHabitIds + habitId).toPersistentSet(),
                ),
        )
    }
    appendExistingHabitToChain(habitId, form.draftChainTitle, form.draftChainDescription)
}

private fun RoutinesViewModel.appendExistingHabitToChain(
    habitId: Long,
    chainTitle: String,
    chainDescription: String,
) {
    val updatedMembers =
        (mutableUiState.value.habitForm.chainMembers + ChainMemberRef.Existing(habitId)).toPersistentList()
    mutableUiState.update { state ->
        state.copy(
            habitForm =
                state.habitForm.copy(
                    chainMembers = updatedMembers,
                    draftChainTitle = chainTitle,
                    draftChainDescription = chainDescription,
                ),
        )
    }
    persistChainMembersIfSaved(updatedMembers, chainTitle, chainDescription)
}

internal fun RoutinesViewModel.removeChainMember(event: UiEvent.RemoveChainMember) {
    val form = mutableUiState.value.habitForm
    if (event.member !in form.chainMembers) return
    if (form.editingHabitChain != null && form.chainMembers.size <= 1) {
        mutableUiState.update { it.copy(showEmptyHabitChainConfirmationDialog = true) }
        return
    }
    val updatedMembers = form.chainMembers.filterNot { it == event.member }.toPersistentList()
    val updatedDrafts =
        if (event.member is ChainMemberRef.Draft) {
            form.draftHabits.filterNot { it.tempId == event.member.tempId }.toPersistentList()
        } else {
            form.draftHabits
        }
    mutableUiState.update { state ->
        state.copy(
            habitForm =
                state.habitForm.copy(
                    chainMembers = updatedMembers,
                    draftHabits = updatedDrafts,
                    draftChainTitle = event.chainTitle,
                    draftChainDescription = event.chainDescription,
                ),
        )
    }
    persistChainMembersIfSaved(updatedMembers, event.chainTitle, event.chainDescription)
}

internal fun RoutinesViewModel.reorderChainMembers(event: UiEvent.ReorderChainMembers) {
    val members = mutableUiState.value.habitForm.chainMembers
    if (event.fromIndex == event.toIndex) return
    if (event.fromIndex !in members.indices || event.toIndex !in members.indices) return
    val reordered = members.toMutableList()
    val moved = reordered.removeAt(event.fromIndex)
    reordered.add(event.toIndex, moved)
    val updatedMembers = reordered.toPersistentList()
    mutableUiState.update { state ->
        state.copy(
            habitForm =
                state.habitForm.copy(
                    chainMembers = updatedMembers,
                    draftChainTitle = event.chainTitle,
                    draftChainDescription = event.chainDescription,
                ),
        )
    }
    persistChainMembersIfSaved(updatedMembers, event.chainTitle, event.chainDescription)
}

private fun RoutinesViewModel.persistChainMembersIfSaved(
    members: ImmutableList<ChainMemberRef>,
    chainTitle: String,
    chainDescription: String,
) {
    val form = mutableUiState.value.habitForm
    val editingChain = form.editingHabitChain ?: return
    val titleToSave = chainTitle.ifBlank { editingChain.title }
    val existingIds = members.mapNotNull { (it as? ChainMemberRef.Existing)?.habitId }.toPersistentList()
    proceedWithHabitChainCreation(
        title = titleToSave,
        description = chainDescription,
        habitIds = existingIds,
        colorKey = form.selectedColorKey,
        icon = form.selectedIcon,
        autoSave = true,
        membersOverride = members,
    )
}

internal fun RoutinesViewModel.buildUseCaseMembers(
    members: List<ChainMemberRef>,
    draftHabits: List<RoutinesContract.HabitDraftItem>,
    fallbackHabitIds: List<Long>,
): List<CreateOrUpdateHabitChainUseCase.ChainMember> {
    if (members.isEmpty()) {
        return fallbackHabitIds.map(CreateOrUpdateHabitChainUseCase.ChainMember::Existing)
    }
    val draftsByTempId = draftHabits.associateBy { it.tempId }
    return members.mapNotNull { ref ->
        when (ref) {
            is ChainMemberRef.Existing -> {
                CreateOrUpdateHabitChainUseCase.ChainMember.Existing(ref.habitId)
            }

            is ChainMemberRef.Draft -> {
                draftsByTempId[ref.tempId]?.let { draft ->
                    CreateOrUpdateHabitChainUseCase.ChainMember.Draft(
                        DraftHabit(
                            title = draft.title,
                            description = draft.description,
                            icon = draft.icon,
                            habitType = HabitType.BUILD,
                        ),
                    )
                }
            }
        }
    }
}

internal fun RoutinesViewModel.handleDeletedChainedHabitIfOpen(deletedHabit: Habit) {
    val form = mutableUiState.value.habitForm
    val editor = form.chainHabitEditor ?: return
    if (editor.editingHabit?.id != deletedHabit.id) return
    val remainingMembers =
        form.chainMembers.filterNot { it == ChainMemberRef.Existing(deletedHabit.id) }.toPersistentList()
    if (editor.enteredFromChain && remainingMembers.isNotEmpty()) {
        val updatedChain =
            form.editingHabitChain?.copy(
                habitIds = remainingMembers.mapNotNull { (it as? ChainMemberRef.Existing)?.habitId },
            )
        mutableUiState.update { state ->
            state.copy(
                habitForm =
                    state.habitForm.copy(
                        editingHabitChain = updatedChain,
                        chainMembers = remainingMembers,
                        chainHabitEditor = null,
                    ),
            )
        }
    } else {
        hideHabitBottomSheet()
    }
}
