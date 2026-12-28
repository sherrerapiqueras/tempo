package com.mandrecode.tempo.features.routines.presentation.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.domain.model.VacationPeriod
import com.mandrecode.tempo.core.ui.adaptive.SheetPlacement
import com.mandrecode.tempo.core.ui.components.HabitCompletionCheckbox
import com.mandrecode.tempo.core.ui.components.IconPicker
import com.mandrecode.tempo.core.ui.editor.EDITOR_CHECKBOX_SIZE
import com.mandrecode.tempo.core.ui.editor.EDITOR_CHECKBOX_TITLE_GAP
import com.mandrecode.tempo.core.ui.editor.EDITOR_PROPERTY_ROW_GAP
import com.mandrecode.tempo.core.ui.editor.EDITOR_TEXT_FIELD_BOTTOM_INSET
import com.mandrecode.tempo.core.ui.editor.EDITOR_TEXT_FIELD_TOP_INSET
import com.mandrecode.tempo.core.ui.editor.EditorBottomSheetFooter
import com.mandrecode.tempo.core.ui.editor.EditorDescriptionField
import com.mandrecode.tempo.core.ui.editor.EditorFocusState
import com.mandrecode.tempo.core.ui.editor.EditorPropertyRow
import com.mandrecode.tempo.core.ui.editor.EditorSheetLayout
import com.mandrecode.tempo.core.ui.editor.EditorSlideBackHeader
import com.mandrecode.tempo.core.ui.editor.EditorTitleField
import com.mandrecode.tempo.core.ui.editor.editorDescriptionFocus
import com.mandrecode.tempo.core.ui.editor.editorTitleFocus
import com.mandrecode.tempo.core.ui.theme.resolveColor
import com.mandrecode.tempo.core.ui.util.DescriptionEditorState
import com.mandrecode.tempo.features.routines.domain.model.Habit
import com.mandrecode.tempo.features.routines.domain.model.HabitType
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract
import com.mandrecode.tempo.features.routines.presentation.components.sections.HabitHistoryView
import com.mandrecode.tempo.util.CompletionHistoryUtil
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.todayIn
import kotlin.time.Clock

internal const val HABIT_SHEET_PARENT_PILL_TEST_TAG = "habit_sheet_parent_pill"

data class HabitChainHostActions(
    val onOpenChainHabit: (Habit, chainTitle: String, chainDescription: String) -> Unit,
    val onOpenDraftHabit: (tempId: Long, chainTitle: String, chainDescription: String) -> Unit,
    val onOpenNewChainHabit: (chainTitle: String, chainDescription: String) -> Unit,
    val onReturnToParentChain: () -> Unit,
    val onSaveChainHabit: (title: String, description: String, autoSave: Boolean) -> Unit,
    val onAddExistingHabitToChain: (habitId: Long, chainTitle: String, chainDescription: String) -> Unit,
    val onRemoveChainMember: (RoutinesContract.ChainMemberRef, chainTitle: String, chainDescription: String) -> Unit,
    val onReorderChainMembers: (fromIndex: Int, toIndex: Int, chainTitle: String, chainDescription: String) -> Unit,
    val onDeleteChainHabit: (Habit) -> Unit,
    val onDeleteDraftHabit: (Long) -> Unit,
)

internal data class ChainHabitPaneState(
    val editor: RoutinesContract.ChainHabitEditorState,
    val parentChainTitle: String,
    val chainColorKey: String?,
    val title: String,
    val descriptionState: DescriptionEditorState,
    val isTitleError: Boolean,
    val hasUnsavedChanges: Boolean,
    val selectedDate: LocalDate,
    val vacationPeriods: List<VacationPeriod>,
    val colorScheme: ColorScheme,
    val isDarkTheme: Boolean,
    val placement: SheetPlacement?,
)

internal data class ChainHabitPaneActions(
    val onHeaderBackClick: () -> Unit,
    val onFooterDismissClick: () -> Unit,
    val onTitleChanged: (String) -> Unit,
    val onDescriptionChanged: (TextFieldValue) -> Unit,
    val onSetIcon: (String) -> Unit,
    val onClearIcon: () -> Unit,
    val onConfirm: () -> Unit,
    val onDelete: (() -> Unit)?,
    val onToggleHabitCompletion: ((habitId: Long, isCompleted: Boolean) -> Unit)?,
    val clearFocus: () -> Unit,
)

@Composable
internal fun ColumnScope.ChainHabitDetailPane(
    state: ChainHabitPaneState,
    actions: ChainHabitPaneActions,
    titleFocusRequester: FocusRequester,
    focusState: EditorFocusState,
) {
    val haptic = LocalHapticFeedback.current
    val editor = state.editor
    val isNew = editor.editingHabit == null && editor.editingDraftTempId == null
    val isDraft = editor.editingDraftTempId != null
    val parentLabel = state.parentChainTitle.ifBlank { stringResource(R.string.habit_chain) }
    val statusLabel =
        when {
            isNew -> stringResource(R.string.new_chain_habit_in_label)
            isDraft -> stringResource(R.string.draft_chain_habit_in_label)
            else -> stringResource(R.string.chain_habit_in_label)
        }

    EditorSheetLayout(
        pinFooter = isNew,
        placement = state.placement,
        footer = {
            EditorBottomSheetFooter(
                hasDeleteAction = !isNew && actions.onDelete != null,
                deleteLabel = stringResource(R.string.delete_habit),
                onDelete = { actions.onDelete?.invoke() },
                autoSaveEnabled = !isNew,
                confirmEnabled = state.hasUnsavedChanges && state.title.isNotBlank(),
                confirmLabel = stringResource(if (isNew) R.string.add_habit else R.string.update),
                onRequestDismiss = actions.onFooterDismissClick,
                onConfirmClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    actions.onConfirm()
                },
            )
        },
    ) {
        EditorSlideBackHeader(
            parentTitle = parentLabel,
            statusLabel = statusLabel,
            backContentDescription = stringResource(R.string.back_to_parent_chain, parentLabel),
            onBackClick = actions.onHeaderBackClick,
            backButtonTestTag = HABIT_SHEET_PARENT_PILL_TEST_TAG,
        )
        ChainHabitDetailBody(
            state = state,
            actions = actions,
            titleFocusRequester = titleFocusRequester,
            focusState = focusState,
        )
    }
}

@Composable
private fun ChainHabitDetailBody(
    state: ChainHabitPaneState,
    actions: ChainHabitPaneActions,
    titleFocusRequester: FocusRequester,
    focusState: EditorFocusState,
) {
    val editingHabit = state.editor.editingHabit
    Column(modifier = Modifier.fillMaxWidth()) {
        ChainHabitTitleRow(state, actions, titleFocusRequester, focusState)
        ChainHabitDescriptionRow(state, actions, focusState)
        Spacer(modifier = Modifier.height(EDITOR_PROPERTY_ROW_GAP - EDITOR_TEXT_FIELD_BOTTOM_INSET))
        ChainHabitIconRow(state.editor.icon, actions.onSetIcon, actions.onClearIcon)
        if (editingHabit != null) {
            Spacer(modifier = Modifier.height(EDITOR_PROPERTY_ROW_GAP))
            ChainHabitHistoryRow(editingHabit, state.vacationPeriods)
        }
        Spacer(modifier = Modifier.height(EDITOR_PROPERTY_ROW_GAP))
    }
}

@Composable
private fun ChainHabitDescriptionRow(
    state: ChainHabitPaneState,
    actions: ChainHabitPaneActions,
    focusState: EditorFocusState,
) {
    EditorPropertyRow(
        iconPainter = painterResource(R.drawable.ic_short_text),
        iconContentDescription = stringResource(R.string.description),
        verticalAlignment = Alignment.Top,
        iconBoxModifier = Modifier.width(48.dp).padding(top = EDITOR_TEXT_FIELD_TOP_INSET),
    ) {
        EditorDescriptionField(
            value = state.descriptionState.value,
            onValueChange = actions.onDescriptionChanged,
            error = state.editor.descriptionError?.let { stringResource(it) },
            fieldModifier =
                Modifier
                    .testTag(HABIT_BOTTOM_SHEET_DESCRIPTION_FIELD_TEST_TAG)
                    .editorDescriptionFocus(focusState = focusState, clearEditorFocus = actions.clearFocus),
            modifier = Modifier.weight(1f).padding(start = 4.dp),
        )
    }
}

@Composable
private fun ChainHabitIconRow(
    selectedIcon: String?,
    onSetIcon: (String) -> Unit,
    onClearIcon: () -> Unit,
) {
    EditorPropertyRow(
        iconPainter = painterResource(R.drawable.ic_mood),
        iconContentDescription = stringResource(R.string.habit_icon_label),
        verticalAlignment = Alignment.Top,
        iconBoxModifier = Modifier.size(48.dp),
    ) {
        IconPicker(
            selectedIconName = selectedIcon,
            onSelectIcon = onSetIcon,
            onClearIcon = onClearIcon,
            enabled = true,
            disabledMessage = null,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ChainHabitHistoryRow(
    editingHabit: Habit,
    vacationPeriods: List<VacationPeriod>,
) {
    EditorPropertyRow(
        iconPainter = painterResource(R.drawable.ic_calendar),
        iconContentDescription = stringResource(R.string.completion_history),
    ) {
        HabitHistoryView(
            completionHistory = editingHabit.completionHistory,
            createdDate = editingHabit.createdDate.date,
            repeatDays = null,
            habitType = HabitType.BUILD,
            vacationPeriods = vacationPeriods,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ChainHabitTitleRow(
    state: ChainHabitPaneState,
    actions: ChainHabitPaneActions,
    titleFocusRequester: FocusRequester,
    focusState: EditorFocusState,
) {
    val editingHabit = state.editor.editingHabit
    val onToggle = actions.onToggleHabitCompletion
    val showCheckbox = editingHabit != null && onToggle != null
    val errorText =
        when {
            state.editor.titleError != null -> stringResource(state.editor.titleError)
            state.isTitleError -> stringResource(R.string.task_title_required)
            else -> null
        }

    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (editingHabit != null && onToggle != null) {
            ChainHabitDetailCheckbox(state, editingHabit, onToggle)
            Spacer(modifier = Modifier.width(EDITOR_CHECKBOX_TITLE_GAP))
        }
        EditorTitleField(
            value = state.title,
            onValueChange = actions.onTitleChanged,
            placeholder = stringResource(R.string.habit_title_placeholder),
            error = errorText,
            besideCheckbox = showCheckbox,
            modifier = Modifier.weight(1f),
            fieldModifier =
                Modifier
                    .testTag(HABIT_BOTTOM_SHEET_TITLE_FIELD_TEST_TAG)
                    .editorTitleFocus(
                        titleFocusRequester = titleFocusRequester,
                        focusState = focusState,
                        clearEditorFocus = actions.clearFocus,
                    ),
        )
    }
}

@Composable
private fun ChainHabitDetailCheckbox(
    state: ChainHabitPaneState,
    editingHabit: Habit,
    onToggle: (habitId: Long, isCompleted: Boolean) -> Unit,
) {
    val isCompleted =
        remember(editingHabit.completionHistory, state.selectedDate) {
            CompletionHistoryUtil.isDateInHistory(editingHabit.completionHistory, state.selectedDate.toString())
        }
    val canToggle =
        remember(state.selectedDate) {
            val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
            val yesterday = today.minus(DatePeriod(days = 1))
            state.selectedDate == today || state.selectedDate == yesterday
        }
    val resolvedColor =
        remember(state.chainColorKey, state.colorScheme, state.isDarkTheme) {
            state.chainColorKey?.let { resolveColor(it, state.colorScheme, state.isDarkTheme) }
                ?: state.colorScheme.primary
        }
    HabitCompletionCheckbox(
        isCompleted = isCompleted,
        onToggle = { onToggle(editingHabit.id, !isCompleted) },
        color = resolvedColor,
        iconName = state.editor.icon ?: editingHabit.icon,
        canToggle = canToggle,
        isContainerCompleted = false,
        size = EDITOR_CHECKBOX_SIZE,
    )
}
