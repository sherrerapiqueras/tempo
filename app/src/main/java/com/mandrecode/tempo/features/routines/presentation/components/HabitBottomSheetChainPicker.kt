package com.mandrecode.tempo.features.routines.presentation.components

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Badge
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.ui.editor.EDITOR_CONTROL_HEIGHT
import com.mandrecode.tempo.core.ui.editor.EditorAddButton
import com.mandrecode.tempo.core.ui.editor.EditorPropertyRow
import com.mandrecode.tempo.core.ui.theme.metadataLabel
import com.mandrecode.tempo.core.ui.util.rememberPressableButtonAnimation
import com.mandrecode.tempo.core.ui.util.rememberPressableChipAnimation
import com.mandrecode.tempo.features.routines.domain.model.Habit

private val HeaderAddButtonHeight = 36.dp
private val PickerCardRadius = 20.dp
private val CreateButtonHeight = 40.dp

@Composable
internal fun HabitChainEmptyAddRow(
    onAddClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    EditorPropertyRow(
        iconPainter = painterResource(R.drawable.ic_list),
        iconContentDescription = stringResource(R.string.select_habits),
        iconBoxModifier = Modifier.width(48.dp).height(EDITOR_CONTROL_HEIGHT),
        modifier = modifier,
    ) {
        EditorAddButton(
            label = stringResource(R.string.chain_add_habit_short),
            onClick = onAddClick,
            modifier =
                Modifier
                    .padding(start = 4.dp)
                    .testTag(CHAIN_ADD_HABIT_BUTTON_TEST_TAG),
        )
    }
}

@Composable
internal fun HabitChainSectionHeader(
    completedCount: Int,
    totalCount: Int,
    onAddClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    EditorPropertyRow(
        iconPainter = painterResource(R.drawable.ic_list),
        iconContentDescription = stringResource(R.string.select_habits),
        iconBoxModifier = Modifier.width(48.dp).height(EDITOR_CONTROL_HEIGHT),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.weight(1f).padding(start = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.chain_habits_section_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Badge(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.testTag(CHAIN_HABIT_COUNT_BADGE_TEST_TAG),
            ) {
                Text(
                    text = "$completedCount/$totalCount",
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    style = MaterialTheme.typography.metadataLabel,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        HabitChainHeaderAddButton(onClick = onAddClick)
    }
}

@Composable
private fun HabitChainHeaderAddButton(onClick: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val (interactionSource, cornerRadius) =
        rememberPressableButtonAnimation(baseRadius = HeaderAddButtonHeight / 2, pressedRadius = 10.dp)
    FilledTonalButton(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        shape = RoundedCornerShape(cornerRadius.value),
        interactionSource = interactionSource,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
        modifier =
            Modifier
                .height(HeaderAddButtonHeight)
                .testTag(CHAIN_ADD_HABIT_BUTTON_TEST_TAG),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_add),
            contentDescription = null,
            modifier = Modifier.size(ButtonDefaults.IconSize),
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = stringResource(R.string.chain_add_habit_short),
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HabitChainInlineAddPicker(
    availableHabits: List<Habit>,
    onPickHabit: (Long) -> Unit,
    onCreateNewHabit: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(PickerCardRadius),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .testTag(CHAIN_ADD_PICKER_CARD_TEST_TAG)
                    .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.chain_add_existing_habits_header),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.chain_close_picker),
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                availableHabits.forEach { habit ->
                    AvailableHabitQuickChip(
                        title = habit.title,
                        onClick = { onPickHabit(habit.id) },
                    )
                }
            }
            CreateNewChainHabitButton(onClick = onCreateNewHabit)
        }
    }
}

@Composable
private fun AvailableHabitQuickChip(
    title: String,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val cornerRadius =
        rememberPressableChipAnimation(
            isSelected = false,
            interactionSource = interactionSource,
        )
    FilterChip(
        modifier = Modifier.testTag(AVAILABLE_HABIT_CHIP_TEST_TAG),
        selected = false,
        onClick = onClick,
        interactionSource = interactionSource,
        label = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        colors =
            FilterChipDefaults.filterChipColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                labelColor = MaterialTheme.colorScheme.onSurface,
            ),
        shape = RoundedCornerShape(cornerRadius.value),
        border = null,
    )
}

@Composable
private fun CreateNewChainHabitButton(onClick: () -> Unit) {
    val (interactionSource, cornerRadius) =
        rememberPressableButtonAnimation(baseRadius = CreateButtonHeight / 2, pressedRadius = 10.dp)
    FilledTonalButton(
        onClick = onClick,
        shape = RoundedCornerShape(cornerRadius.value),
        interactionSource = interactionSource,
        modifier =
            Modifier
                .fillMaxWidth()
                .height(CreateButtonHeight)
                .testTag(CHAIN_CREATE_NEW_HABIT_BUTTON_TEST_TAG),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_add),
            contentDescription = null,
            modifier = Modifier.size(ButtonDefaults.IconSize),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = stringResource(R.string.chain_create_new_habit),
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
        )
    }
}
