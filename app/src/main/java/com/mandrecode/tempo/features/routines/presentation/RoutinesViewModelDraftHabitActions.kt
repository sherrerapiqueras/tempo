package com.mandrecode.tempo.features.routines.presentation

import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.domain.util.TitleDescriptionValidationResult
import com.mandrecode.tempo.core.domain.util.ValidationUtils
import com.mandrecode.tempo.features.routines.domain.usecase.CreateHabitUseCase
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.ChainHabitEditorState
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.ChainMemberRef
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.HabitDraftItem
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.UiEvent
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.flow.update

internal fun RoutinesViewModel.openDraftHabitEditor(event: UiEvent.OpenDraftHabitEditor) {
    val form = mutableUiState.value.habitForm
    val draft = form.draftHabits.find { it.tempId == event.tempId } ?: return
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
                            editingDraftTempId = draft.tempId,
                            title = draft.title,
                            description = draft.description,
                            icon = draft.icon,
                        ),
                ),
        )
    }
}

internal fun RoutinesViewModel.appendDraftHabit(
    editor: ChainHabitEditorState,
    title: String,
    description: String,
) {
    val trimmedTitle = title.trim()
    val trimmedDescription = description.trim()
    if (!validateDraftInput(trimmedTitle, trimmedDescription)) return

    val tempId = ++nextDraftHabitTempId
    val newDraft =
        HabitDraftItem(
            tempId = tempId,
            title = trimmedTitle,
            description = trimmedDescription,
            icon = editor.icon,
        )
    mutableUiState.update { state ->
        state.copy(
            habitForm =
                state.habitForm.copy(
                    draftHabits = (state.habitForm.draftHabits + newDraft).toPersistentList(),
                    chainMembers = (state.habitForm.chainMembers + ChainMemberRef.Draft(tempId)).toPersistentList(),
                    chainHabitEditor = null,
                ),
        )
    }
}

internal fun RoutinesViewModel.updateDraftHabit(
    editor: ChainHabitEditorState,
    title: String,
    description: String,
    autoSave: Boolean,
) {
    val tempId = editor.editingDraftTempId ?: return
    val trimmedTitle = title.trim()
    val trimmedDescription = description.trim()
    if ((autoSave && trimmedTitle.isBlank()) || !validateDraftInput(trimmedTitle, trimmedDescription)) return

    mutableUiState.update { state ->
        val updatedDrafts =
            state.habitForm.draftHabits
                .map { item ->
                    if (item.tempId == tempId) {
                        item.copy(
                            title = trimmedTitle,
                            description = trimmedDescription,
                            icon = editor.icon,
                        )
                    } else {
                        item
                    }
                }.toPersistentList()
        val updatedEditor =
            if (autoSave) {
                state.habitForm.chainHabitEditor?.copy(
                    title = trimmedTitle,
                    description = trimmedDescription,
                    icon = editor.icon,
                    titleError = null,
                    descriptionError = null,
                )
            } else {
                null
            }
        state.copy(
            habitForm =
                state.habitForm.copy(
                    draftHabits = updatedDrafts,
                    chainHabitEditor = updatedEditor,
                ),
        )
    }
}

internal fun RoutinesViewModel.deleteDraftHabit(tempId: Long) {
    mutableUiState.update { state ->
        state.copy(
            habitForm =
                state.habitForm.copy(
                    draftHabits =
                        state.habitForm.draftHabits
                            .filterNot { it.tempId == tempId }
                            .toPersistentList(),
                    chainMembers =
                        state.habitForm.chainMembers
                            .filterNot { it == ChainMemberRef.Draft(tempId) }
                            .toPersistentList(),
                    chainHabitEditor = null,
                ),
        )
    }
}

internal fun RoutinesViewModel.handleChainHabitValidationError(type: CreateHabitUseCase.ValidationErrorType) {
    val (titleError, descriptionError) =
        when (type) {
            CreateHabitUseCase.ValidationErrorType.TITLE_EMPTY -> {
                R.string.task_title_required to null
            }

            CreateHabitUseCase.ValidationErrorType.TITLE_TOO_LONG -> {
                R.string.error_habit_title_too_long to null
            }

            CreateHabitUseCase.ValidationErrorType.DESCRIPTION_TOO_LONG -> {
                null to R.string.error_habit_description_too_long
            }
        }
    setChainHabitValidationErrors(titleError, descriptionError)
}

private fun RoutinesViewModel.validateDraftInput(
    trimmedTitle: String,
    trimmedDescription: String,
): Boolean =
    when (ValidationUtils.validateTitleAndDescription(trimmedTitle, trimmedDescription)) {
        TitleDescriptionValidationResult.TitleEmpty -> {
            setChainHabitValidationErrors(R.string.task_title_required, null)
            false
        }

        TitleDescriptionValidationResult.TitleTooLong -> {
            setChainHabitValidationErrors(R.string.error_habit_title_too_long, null)
            false
        }

        TitleDescriptionValidationResult.DescriptionTooLong -> {
            setChainHabitValidationErrors(null, R.string.error_habit_description_too_long)
            false
        }

        TitleDescriptionValidationResult.Valid -> {
            true
        }
    }

private fun RoutinesViewModel.setChainHabitValidationErrors(
    titleError: Int?,
    descriptionError: Int?,
) {
    mutableUiState.update { state ->
        val currentEditor = state.habitForm.chainHabitEditor ?: return@update state
        state.copy(
            habitForm =
                state.habitForm.copy(
                    chainHabitEditor =
                        currentEditor.copy(
                            titleError = titleError,
                            descriptionError = descriptionError,
                        ),
                ),
        )
    }
}
