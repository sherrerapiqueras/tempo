package com.mandrecode.tempo.features.routines.presentation.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.indication
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.ui.components.CardGroupPosition
import com.mandrecode.tempo.core.ui.components.ConnectedCardGap
import com.mandrecode.tempo.core.ui.theme.LocalIsDarkTheme
import com.mandrecode.tempo.core.ui.theme.metadataLabel
import com.mandrecode.tempo.core.ui.theme.resolveColor
import com.mandrecode.tempo.core.ui.util.rememberPressableIconButtonAnimation
import com.mandrecode.tempo.features.routines.domain.model.Habit
import com.mandrecode.tempo.features.routines.domain.model.HabitChain
import com.mandrecode.tempo.features.routines.domain.model.HabitType
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.ChainMemberRef
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.HabitDraftItem
import com.mandrecode.tempo.util.CompletionHistoryUtil
import com.mandrecode.tempo.util.DateTimeFormatter
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.todayIn
import kotlin.math.roundToInt
import kotlin.time.Clock

private const val CHAIN_DOT_CORNER_PERCENT = 50
private val ChainHabitFallbackItemHeight = 64.dp
private val ChainRowOuterRadius = 20.dp
private val UnlinkButtonTouchSize = 48.dp
private val UnlinkButtonVisualSize = 36.dp
private const val DRAG_ITEM_ALPHA = 0.8f
private const val DRAG_TARGET_ALPHA = 0.5f

internal const val CHAIN_HABITS_SECTION_TEST_TAG = "chain_habits_section"
internal const val CHAIN_ADD_HABIT_BUTTON_TEST_TAG = "chain_add_habit_button"
internal const val CHAIN_HABIT_COUNT_BADGE_TEST_TAG = "chain_habit_count_badge"
internal const val CHAIN_ADD_PICKER_CARD_TEST_TAG = "chain_add_picker_card"
internal const val CHAIN_CREATE_NEW_HABIT_BUTTON_TEST_TAG = "chain_create_new_habit_button"
internal const val AVAILABLE_HABIT_CHIP_TEST_TAG = "available_habit_chip"
internal const val SELECTED_HABIT_ROW_TEST_TAG = "selected_habit_row"
internal const val CHAIN_UNLINK_BUTTON_TEST_TAG = "chain_unlink_button"

internal data class HabitChainMembersState(
    val habits: List<Habit>,
    val members: List<ChainMemberRef>,
    val draftHabits: List<HabitDraftItem>,
    val selectedDate: LocalDate,
    val isPersistedChain: Boolean,
    val chainColorKey: String?,
    val pickerResetKey: Any = Unit,
)

internal data class HabitChainMembersActions(
    val onAddExistingHabit: (Long) -> Unit,
    val onCreateNewHabit: () -> Unit,
    val onOpenHabit: (Habit) -> Unit,
    val onOpenDraftHabit: (Long) -> Unit,
    val onRemoveMember: (ChainMemberRef) -> Unit,
    val onReorderMembers: (fromIndex: Int, toIndex: Int) -> Unit,
    val onToggleHabitCompletion: ((habitId: Long, isCompleted: Boolean) -> Unit)? = null,
)

private data class ChainMemberRowEntry(
    val ref: ChainMemberRef,
    val title: String,
    val colorKey: String?,
    val icon: String?,
    val isCompleted: Boolean,
    val isDraft: Boolean,
    val showCheckbox: Boolean,
    val canToggle: Boolean,
    val onOpen: () -> Unit,
    val onToggle: () -> Unit,
)

/**
 * Full-width connected-group Habits section inside the HabitChain bottom sheet (#661).
 *
 * - Empty: compact [HabitChainEmptyAddRow] aligned with other editor rows.
 * - Populated: aligned header (`Habits [completed/total]` + `+ Add`) over connected Option 2A rows.
 * - Single collapsible Option 2 inline picker expands between header and rows when unassigned
 *   `BUILD` habits exist; otherwise tapping `+ Add` invokes [HabitChainMembersActions.onCreateNewHabit].
 */
@Composable
internal fun HabitChainMembersSection(
    state: HabitChainMembersState,
    actions: HabitChainMembersActions,
    modifier: Modifier = Modifier,
) {
    val entries = rememberChainMemberEntries(state, actions)
    val selectedExistingIds =
        remember(state.members) {
            state.members.mapNotNull { (it as? ChainMemberRef.Existing)?.habitId }.toSet()
        }
    val availableBuildHabits =
        remember(state.habits, selectedExistingIds) {
            state.habits.filter { it.habitType == HabitType.BUILD && it.id !in selectedExistingIds }
        }
    var isAddPickerExpanded by remember(state.pickerResetKey) { mutableStateOf(false) }
    LaunchedEffect(availableBuildHabits.isEmpty()) {
        if (availableBuildHabits.isEmpty()) isAddPickerExpanded = false
    }
    val onAddTrigger: () -> Unit = {
        if (availableBuildHabits.isNotEmpty()) {
            isAddPickerExpanded = !isAddPickerExpanded
        } else {
            actions.onCreateNewHabit()
        }
    }

    Column(
        modifier = modifier.fillMaxWidth().testTag(CHAIN_HABITS_SECTION_TEST_TAG),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ChainMembersHeaderContent(
            entries = entries,
            onAddClick = onAddTrigger,
        )
        AnimatedVisibility(
            visible = isAddPickerExpanded && availableBuildHabits.isNotEmpty(),
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            HabitChainInlineAddPicker(
                availableHabits = availableBuildHabits,
                onPickHabit = actions.onAddExistingHabit,
                onCreateNewHabit = {
                    isAddPickerExpanded = false
                    actions.onCreateNewHabit()
                },
                onClose = { isAddPickerExpanded = false },
            )
        }
        if (entries.isNotEmpty()) {
            ChainMembersReorderableList(
                entries = entries,
                itemsKey = state.members,
                onRemoveMember = actions.onRemoveMember,
                onReorderMembers = actions.onReorderMembers,
            )
        }
    }
}

@Composable
private fun ChainMembersHeaderContent(
    entries: List<ChainMemberRowEntry>,
    onAddClick: () -> Unit,
) {
    AnimatedContent(
        targetState = entries.isNotEmpty(),
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "chain_habits_header_state",
    ) { populated ->
        if (populated) {
            HabitChainSectionHeader(
                completedCount = entries.count { it.isCompleted },
                totalCount = entries.size,
                onAddClick = onAddClick,
            )
        } else {
            HabitChainEmptyAddRow(onAddClick = onAddClick)
        }
    }
}

@Composable
private fun rememberChainMemberEntries(
    state: HabitChainMembersState,
    actions: HabitChainMembersActions,
): List<ChainMemberRowEntry> {
    val habitsById = remember(state.habits) { state.habits.associateBy { it.id } }
    val draftsByTempId = remember(state.draftHabits) { state.draftHabits.associateBy { it.tempId } }
    val dateStr = remember(state.selectedDate) { state.selectedDate.toString() }
    val canToggleDate =
        remember(state.selectedDate) {
            val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
            val yesterday = today.minus(DatePeriod(days = 1))
            state.selectedDate == today || state.selectedDate == yesterday
        }
    val showExistingCheckbox = state.isPersistedChain && actions.onToggleHabitCompletion != null

    return state.members.mapNotNull { ref ->
        when (ref) {
            is ChainMemberRef.Existing -> {
                habitsById[ref.habitId]?.let { habit ->
                    val completed =
                        showExistingCheckbox &&
                            CompletionHistoryUtil.isDateInHistory(habit.completionHistory, dateStr)
                    ChainMemberRowEntry(
                        ref = ref,
                        title = habit.title,
                        colorKey = state.chainColorKey ?: habit.colorKey,
                        icon = habit.icon,
                        isCompleted = completed,
                        isDraft = false,
                        showCheckbox = showExistingCheckbox,
                        canToggle = showExistingCheckbox && canToggleDate,
                        onOpen = { actions.onOpenHabit(habit) },
                        onToggle = {
                            if (canToggleDate) {
                                actions.onToggleHabitCompletion?.invoke(habit.id, !completed)
                            }
                        },
                    )
                }
            }

            is ChainMemberRef.Draft -> {
                draftsByTempId[ref.tempId]?.let { draft ->
                    ChainMemberRowEntry(
                        ref = ref,
                        title = draft.title,
                        colorKey = state.chainColorKey,
                        icon = draft.icon,
                        isCompleted = false,
                        isDraft = true,
                        showCheckbox = false,
                        canToggle = false,
                        onOpen = { actions.onOpenDraftHabit(draft.tempId) },
                        onToggle = {},
                    )
                }
            }
        }
    }
}

private class ChainDragState {
    var draggedIndex by mutableIntStateOf(-1)
    var dragOffset by mutableFloatStateOf(0f)
    var targetIndex by mutableIntStateOf(-1)
    var measuredItemHeight by mutableFloatStateOf(0f)

    fun start(index: Int) {
        draggedIndex = index
        dragOffset = 0f
        targetIndex = index
    }

    fun move(
        index: Int,
        delta: Float,
        lastIndex: Int,
        stepHeightPx: Float,
    ): Boolean {
        dragOffset += delta
        val next = (index + (dragOffset / stepHeightPx).roundToInt()).coerceIn(0, lastIndex)
        val changed = next != targetIndex
        targetIndex = next
        return changed
    }

    fun reset() {
        draggedIndex = -1
        dragOffset = 0f
        targetIndex = -1
    }
}

@Composable
private fun ChainMembersReorderableList(
    entries: List<ChainMemberRowEntry>,
    itemsKey: Any,
    onRemoveMember: (ChainMemberRef) -> Unit,
    onReorderMembers: (fromIndex: Int, toIndex: Int) -> Unit,
) {
    val dragState = remember { ChainDragState() }
    val canReorder = entries.size > 1
    val density = LocalDensity.current
    val spacingPx = remember(density) { with(density) { ConnectedCardGap.toPx() } }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(ConnectedCardGap),
    ) {
        entries.forEachIndexed { index, entry ->
            val shape = CardGroupPosition.of(index, entries.size).animatedShape(ChainRowOuterRadius)
            val dragModifier =
                if (canReorder) {
                    Modifier.chainMemberDragModifier(
                        index = index,
                        itemsKey = itemsKey,
                        lastIndex = entries.lastIndex,
                        spacingPx = spacingPx,
                        density = density,
                        state = dragState,
                        onReorder = onReorderMembers,
                    )
                } else {
                    Modifier
                }

            ChainMemberRow(
                entry = entry,
                shape = shape,
                showDragHandle = canReorder,
                onRemove = { onRemoveMember(entry.ref) },
                modifier = dragModifier,
            )
        }
    }
}

@Composable
private fun Modifier.chainMemberDragModifier(
    index: Int,
    itemsKey: Any,
    lastIndex: Int,
    spacingPx: Float,
    density: Density,
    state: ChainDragState,
    onReorder: (fromIndex: Int, toIndex: Int) -> Unit,
): Modifier {
    val haptic = LocalHapticFeedback.current
    val isDragging = state.draggedIndex == index
    val isTarget = state.targetIndex == index && state.draggedIndex != index
    val fallbackStepPx = remember(density) { with(density) { ChainHabitFallbackItemHeight.toPx() } }

    return this
        .onSizeChanged { if (state.measuredItemHeight == 0f) state.measuredItemHeight = it.height.toFloat() }
        .zIndex(if (isDragging) 1f else 0f)
        .graphicsLayer {
            if (isDragging) {
                translationY = state.dragOffset
                alpha = DRAG_ITEM_ALPHA
            } else if (isTarget) {
                alpha = DRAG_TARGET_ALPHA
            }
        }.pointerInput(itemsKey, index) {
            detectDragGesturesAfterLongPress(
                onDragStart = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    state.start(index)
                },
                onDrag = { change, dragAmount ->
                    change.consume()
                    val stepHeight =
                        if (state.measuredItemHeight > 0f) {
                            state.measuredItemHeight + spacingPx
                        } else {
                            fallbackStepPx
                        }
                    if (state.move(index, dragAmount.y, lastIndex, stepHeight)) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                },
                onDragEnd = {
                    if (state.draggedIndex != state.targetIndex && state.targetIndex >= 0) {
                        onReorder(state.draggedIndex, state.targetIndex)
                    }
                    state.reset()
                },
                onDragCancel = { state.reset() },
            )
        }
}

@Composable
private fun ChainMemberRow(
    entry: ChainMemberRowEntry,
    shape: Shape,
    showDragHandle: Boolean,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val isDarkTheme = LocalIsDarkTheme.current
    val accentColor =
        remember(entry.colorKey, colorScheme, isDarkTheme) {
            resolveColor(entry.colorKey, colorScheme, isDarkTheme) ?: colorScheme.primary
        }
    val rowBackground by animateColorAsState(
        targetValue = if (entry.isCompleted) colorScheme.surfaceContainerLow else colorScheme.surfaceContainerHigh,
        animationSpec = tween(durationMillis = 250),
        label = "chain_habit_row_bg",
    )
    val checkboxRadius by animateDpAsState(
        targetValue = if (entry.isCompleted) 12.dp else 18.dp,
        animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium),
        label = "chain_habit_checkbox_radius",
    )

    Row(
        modifier =
            modifier
                .testTag(SELECTED_HABIT_ROW_TEST_TAG)
                .fillMaxWidth()
                .clip(shape)
                .background(rowBackground)
                .clickable(onClick = entry.onOpen)
                .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showDragHandle) {
            Icon(
                painter = painterResource(R.drawable.ic_drag_handle),
                contentDescription = stringResource(R.string.reorder_habit),
                modifier = Modifier.size(20.dp),
                tint = colorScheme.onSurface.copy(alpha = 0.5f),
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        ChainHabitLeadingIndicator(
            showCheckbox = entry.showCheckbox,
            isCompleted = entry.isCompleted,
            canToggle = entry.canToggle,
            checkboxRadius = checkboxRadius,
            accentColor = accentColor,
            iconName = entry.icon,
            onToggle = entry.onToggle,
        )
        Spacer(modifier = Modifier.width(if (entry.showCheckbox) 8.dp else 12.dp))
        ChainMemberTitleAndBadge(entry.title, entry.isCompleted, entry.isDraft, Modifier.weight(1f))
        ChainMemberUnlinkButton(title = entry.title, onClick = onRemove)
    }
}

@Composable
private fun ChainMemberTitleAndBadge(
    title: String,
    isCompleted: Boolean,
    isDraft: Boolean,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = title,
            style =
                MaterialTheme.typography.bodyMedium.copy(
                    textDecoration = if (isCompleted) TextDecoration.LineThrough else null,
                ),
            color = if (isCompleted) colorScheme.onSurface.copy(alpha = 0.5f) else colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (isDraft) {
            Badge(containerColor = colorScheme.tertiaryContainer) {
                Text(
                    text = stringResource(R.string.draft_habit_badge),
                    style = MaterialTheme.typography.metadataLabel,
                    color = colorScheme.onTertiaryContainer,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun ChainMemberUnlinkButton(
    title: String,
    onClick: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val (interactionSource, cornerRadius) =
        rememberPressableIconButtonAnimation(
            baseRadius = UnlinkButtonVisualSize / 2,
            pressedRadius = 10.dp,
        )
    val shape = RoundedCornerShape(cornerRadius.value)
    Box(
        modifier =
            Modifier
                .size(UnlinkButtonTouchSize)
                .testTag(CHAIN_UNLINK_BUTTON_TEST_TAG)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onClick()
                    },
                ),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = shape,
            color = Color.Transparent,
            modifier =
                Modifier
                    .size(UnlinkButtonVisualSize)
                    .clip(shape)
                    .indication(interactionSource, LocalIndication.current),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = stringResource(R.string.unlink_habit_from_chain, title),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun ChainHabitLeadingIndicator(
    showCheckbox: Boolean,
    isCompleted: Boolean,
    canToggle: Boolean,
    checkboxRadius: Dp,
    accentColor: Color,
    iconName: String?,
    onToggle: () -> Unit,
) {
    if (showCheckbox) {
        ChainHabitCheckbox(
            isCompleted = isCompleted,
            canToggle = canToggle,
            radius = checkboxRadius,
            accentColor = accentColor,
            iconName = iconName,
            onToggle = onToggle,
        )
    } else {
        Box(
            modifier =
                Modifier
                    .size(12.dp)
                    .clip(RoundedCornerShape(CHAIN_DOT_CORNER_PERCENT))
                    .background(accentColor),
        )
    }
}

@Composable
internal fun rememberFormattedDateTime(dateTime: LocalDateTime?): String? {
    val context = LocalContext.current
    return remember(dateTime) {
        dateTime?.let {
            DateTimeFormatter.format(
                it,
                DateTimeFormatter.Format.Full,
                context,
            )
        }
    }
}

/**
 * Chain-level counterpart to the single-habit title checkbox (issue #45): shows the chain's
 * icon/color and toggles completion for every member habit at once, so a chain can be
 * completed or undone from the bottom sheet the same way a single habit can.
 */
@Composable
internal fun HabitChainTitleCheckboxRow(
    state: HabitBottomSheetBodyState,
    actions: HabitBottomSheetBodyActions,
    focusConfig: HabitBottomSheetFocusConfig,
    editingHabitChain: HabitChain,
    onToggleHabitCompletion: (habitId: Long, isCompleted: Boolean) -> Unit,
) {
    val dateStr = remember(state.selectedDate) { state.selectedDate.toString() }
    val chainHabits =
        remember(state.habits, editingHabitChain.habitIds) {
            val habitsById = state.habits.associateBy { it.id }
            editingHabitChain.habitIds.mapNotNull { id -> habitsById[id] }
        }
    val isCompleted =
        remember(chainHabits, dateStr) {
            chainHabits.isNotEmpty() &&
                chainHabits.all { CompletionHistoryUtil.isDateInHistory(it.completionHistory, dateStr) }
        }
    val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
    val yesterday = today.minus(DatePeriod(days = 1))

    HabitCheckboxTitleRow(
        state = state,
        actions = actions,
        focusConfig = focusConfig,
        isCompleted = isCompleted,
        canToggle = chainHabits.isNotEmpty() && (state.selectedDate == today || state.selectedDate == yesterday),
        iconName = state.formState.selectedIcon ?: editingHabitChain.icon,
        colorKey = state.formState.selectedColorKey ?: editingHabitChain.colorKey,
        onToggle = {
            val target = !isCompleted
            chainHabits.forEach { habit ->
                val habitIsCompleted = CompletionHistoryUtil.isDateInHistory(habit.completionHistory, dateStr)
                if (habitIsCompleted != target) {
                    onToggleHabitCompletion(habit.id, target)
                }
            }
        },
    )
}
