package com.mandrecode.tempo.features.routines.presentation.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.ui.adaptive.SheetPlacement
import com.mandrecode.tempo.core.ui.components.CardGroupPosition
import com.mandrecode.tempo.core.ui.components.ConnectedCardGap
import com.mandrecode.tempo.core.ui.editor.EditorSheetLayout
import com.mandrecode.tempo.core.ui.editor.EditorSlideBackHeader
import com.mandrecode.tempo.core.ui.theme.TempoIcon
import com.mandrecode.tempo.core.ui.theme.resolveColor
import com.mandrecode.tempo.core.ui.util.rememberPressableButtonAnimation
import com.mandrecode.tempo.features.routines.domain.model.Habit
import com.mandrecode.tempo.util.DateTimeFormatter

private val HeroCardBaseRadius = 20.dp
private val HeroCardPressedRadius = 12.dp
private val PickerRowOuterRadius = 20.dp
private val PickerRowSelectedRadius = 28.dp
private val PickerAvatarSize = 36.dp
private val PickerAvatarIconSize = 18.dp
private val PickerAddIconSize = 18.dp
private val ReminderIconSize = 14.dp
private val DoneButtonHeight = 40.dp
private const val PICKER_AVATAR_BG_ALPHA = 0.14f
private const val PICKER_SECONDARY_SELECTED_ALPHA = 0.78f

internal data class ChainAddPickerState(
    val parentChainTitle: String,
    val candidateHabits: List<Habit>,
    val linkedHabitIds: Set<Long>,
    val chainColorKey: String?,
    val isPersistedChain: Boolean,
    val colorScheme: ColorScheme,
    val isDarkTheme: Boolean,
    val placement: SheetPlacement?,
)

internal data class ChainAddPickerActions(
    val onBack: () -> Unit,
    val onCreateNewHabit: () -> Unit,
    val onToggleHabit: (habitId: Long, isCurrentlyLinked: Boolean) -> Unit,
)

/**
 * Option B slide-in picker pane for adding a new or existing `BUILD` habit to a habit chain.
 *
 * Uses the shared [EditorSlideBackHeader] so navigating from the chain to this pane matches the
 * existing chained-habit slide transition, and keeps candidate rows in place while toggling for
 * smooth multi-selection.
 */
@Composable
internal fun ColumnScope.HabitChainAddPickerPane(
    state: ChainAddPickerState,
    actions: ChainAddPickerActions,
) {
    val parentLabel = state.parentChainTitle.ifBlank { stringResource(R.string.habit_chain) }
    EditorSheetLayout(
        pinFooter = true,
        placement = state.placement,
        footer = { ChainAddPickerFooter(onDoneClick = actions.onBack) },
    ) {
        EditorSlideBackHeader(
            parentTitle = parentLabel,
            statusLabel = stringResource(R.string.chain_add_habit_pane_label),
            backContentDescription = stringResource(R.string.back_to_parent_chain, parentLabel),
            onBackClick = actions.onBack,
            backButtonTestTag = HABIT_SHEET_PARENT_PILL_TEST_TAG,
        )
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .testTag(CHAIN_ADD_PICKER_PANE_TEST_TAG),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            CreateNewHabitHeroCard(
                isPersistedChain = state.isPersistedChain,
                onClick = actions.onCreateNewHabit,
            )
            if (state.candidateHabits.isNotEmpty()) {
                ExistingHabitsConnectedSection(
                    state = state,
                    onToggleHabit = actions.onToggleHabit,
                )
            }
        }
    }
}

@Composable
private fun CreateNewHabitHeroCard(
    isPersistedChain: Boolean,
    onClick: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val (interactionSource, cornerRadius) =
        rememberPressableButtonAnimation(
            baseRadius = HeroCardBaseRadius,
            pressedRadius = HeroCardPressedRadius,
        )
    val subtitleRes =
        if (isPersistedChain) {
            R.string.chain_create_new_habit_subtitle_edit
        } else {
            R.string.chain_create_new_habit_subtitle_create
        }

    Surface(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        shape = RoundedCornerShape(cornerRadius.value),
        color = MaterialTheme.colorScheme.secondaryContainer,
        interactionSource = interactionSource,
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag(CHAIN_CREATE_NEW_HABIT_BUTTON_TEST_TAG),
    ) {
        CreateNewHabitHeroContent(subtitleRes = subtitleRes)
    }
}

@Composable
private fun CreateNewHabitHeroContent(subtitleRes: Int) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .size(PickerAvatarSize)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_add),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.chain_create_new_habit),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(subtitleRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ExistingHabitsConnectedSection(
    state: ChainAddPickerState,
    onToggleHabit: (habitId: Long, isCurrentlyLinked: Boolean) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.chain_existing_habits_section_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(ConnectedCardGap),
        ) {
            state.candidateHabits.forEachIndexed { index, habit ->
                val isLinked = habit.id in state.linkedHabitIds
                val position = CardGroupPosition.of(index, state.candidateHabits.size)
                ChainPickerHabitRow(
                    habit = habit,
                    isLinked = isLinked,
                    shape = rememberPickerRowShape(position = position, isLinked = isLinked),
                    chainColorKey = state.chainColorKey,
                    colorScheme = state.colorScheme,
                    isDarkTheme = state.isDarkTheme,
                    onClick = { onToggleHabit(habit.id, isLinked) },
                )
            }
        }
    }
}

@Composable
private fun rememberPickerRowShape(
    position: CardGroupPosition,
    isLinked: Boolean,
): Shape {
    val spec = spring<Dp>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium)
    val targetTop = if (isLinked) PickerRowSelectedRadius else position.topRadius(PickerRowOuterRadius)
    val targetBottom = if (isLinked) PickerRowSelectedRadius else position.bottomRadius(PickerRowOuterRadius)
    val top by animateDpAsState(targetValue = targetTop, animationSpec = spec, label = "pickerRowTopRadius")
    val bottom by animateDpAsState(targetValue = targetBottom, animationSpec = spec, label = "pickerRowBottomRadius")
    return RoundedCornerShape(topStart = top, topEnd = top, bottomEnd = bottom, bottomStart = bottom)
}

@Composable
private fun ChainPickerHabitRow(
    habit: Habit,
    isLinked: Boolean,
    shape: Shape,
    chainColorKey: String?,
    colorScheme: ColorScheme,
    isDarkTheme: Boolean,
    onClick: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val accentColor =
        remember(habit.colorKey, chainColorKey, colorScheme, isDarkTheme) {
            resolveColor(habit.colorKey ?: chainColorKey, colorScheme, isDarkTheme) ?: colorScheme.primary
        }
    val containerColor by animateColorAsState(
        targetValue = if (isLinked) colorScheme.primaryContainer else colorScheme.surfaceContainerHigh,
        label = "pickerRowContainerColor",
    )
    val titleColor = if (isLinked) colorScheme.onPrimaryContainer else colorScheme.onSurface
    val secondaryColor =
        if (isLinked) {
            colorScheme.onPrimaryContainer.copy(alpha = PICKER_SECONDARY_SELECTED_ALPHA)
        } else {
            colorScheme.onSurfaceVariant
        }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag(CHAIN_PICKER_HABIT_ROW_TEST_TAG)
                .semantics { selected = isLinked }
                .clip(shape)
                .background(containerColor)
                .indication(interactionSource, LocalIndication.current)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onClick()
                    },
                ).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PickerHabitAvatar(iconName = habit.icon, accentColor = accentColor)
        PickerHabitTextBlock(
            habit = habit,
            titleColor = titleColor,
            secondaryColor = secondaryColor,
            modifier = Modifier.weight(1f),
        )
        PickerHabitTrailingBadge(title = habit.title, isLinked = isLinked)
    }
}

@Composable
private fun PickerHabitAvatar(
    iconName: String?,
    accentColor: Color,
) {
    val habitIcon = remember(iconName) { iconName?.let(TempoIcon::fromName) }
    Box(
        modifier =
            Modifier
                .size(PickerAvatarSize)
                .clip(CircleShape)
                .background(accentColor.copy(alpha = PICKER_AVATAR_BG_ALPHA)),
        contentAlignment = Alignment.Center,
    ) {
        if (habitIcon != null) {
            Icon(
                painter = painterResource(habitIcon.iconRes),
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(PickerAvatarIconSize),
            )
        }
    }
}

@Composable
private fun PickerHabitTextBlock(
    habit: Habit,
    titleColor: Color,
    secondaryColor: Color,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val reminderLabel =
        remember(habit.reminderDate, context) {
            habit.reminderDate?.let { DateTimeFormatter.formatTimeOfDay(it.time, context) }
        }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = habit.title,
            style = MaterialTheme.typography.bodyMedium,
            color = titleColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (reminderLabel != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_reminder),
                    contentDescription = null,
                    tint = secondaryColor,
                    modifier = Modifier.size(ReminderIconSize),
                )
                Text(
                    text = stringResource(R.string.chain_habit_reminder_cleared_hint, reminderLabel),
                    style = MaterialTheme.typography.labelSmall,
                    color = secondaryColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PickerHabitTrailingBadge(
    title: String,
    isLinked: Boolean,
) {
    val badgeColor by animateColorAsState(
        targetValue = if (isLinked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
        label = "pickerTrailingBadgeColor",
    )
    Box(
        modifier =
            Modifier
                .size(PickerAvatarSize)
                .clip(CircleShape)
                .background(badgeColor),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = isLinked,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "chain_picker_habit_badge",
        ) { linked ->
            if (linked) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = stringResource(R.string.unlink_habit_from_chain, title),
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(PickerAddIconSize),
                )
            } else {
                Icon(
                    painter = painterResource(R.drawable.ic_add),
                    contentDescription = stringResource(R.string.chain_habit_add_action, title),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(PickerAddIconSize),
                )
            }
        }
    }
}

@Composable
private fun ChainAddPickerFooter(onDoneClick: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val (interactionSource, cornerRadius) =
        rememberPressableButtonAnimation(baseRadius = DoneButtonHeight / 2, pressedRadius = 10.dp)
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        horizontalArrangement = Arrangement.End,
    ) {
        Button(
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onDoneClick()
            },
            shape = RoundedCornerShape(cornerRadius.value),
            interactionSource = interactionSource,
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 0.dp),
            modifier =
                Modifier
                    .height(DoneButtonHeight)
                    .testTag(CHAIN_PICKER_DONE_BUTTON_TEST_TAG),
        ) {
            Text(
                text = stringResource(R.string.chain_picker_done),
                style = MaterialTheme.typography.labelLarge,
                maxLines = 1,
            )
        }
    }
}
