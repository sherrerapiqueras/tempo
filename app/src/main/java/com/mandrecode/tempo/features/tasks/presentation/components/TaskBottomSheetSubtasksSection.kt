package com.mandrecode.tempo.features.tasks.presentation.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.ui.components.CardGroupPosition
import com.mandrecode.tempo.core.ui.components.ConnectedCardGap
import com.mandrecode.tempo.core.ui.editor.EDITOR_CONTROL_HEIGHT
import com.mandrecode.tempo.core.ui.editor.EditorAddButton
import com.mandrecode.tempo.core.ui.editor.EditorPropertyRow
import com.mandrecode.tempo.core.ui.theme.metadataLabel
import com.mandrecode.tempo.core.ui.util.rememberPressableButtonAnimation
import com.mandrecode.tempo.features.tasks.domain.model.Task
import com.mandrecode.tempo.features.tasks.presentation.TasksContract
import com.mandrecode.tempo.features.tasks.presentation.components.cards.SubtaskItem
import kotlin.math.roundToInt

internal const val TASK_SHEET_SUBTASKS_SECTION_TEST_TAG = "task_sheet_subtasks_section"
internal const val TASK_SHEET_ADD_SUBTASK_BUTTON_TEST_TAG = "task_sheet_add_subtask_button"
internal const val TASK_SHEET_SUBTASK_COUNT_BADGE_TEST_TAG = "task_sheet_subtask_count_badge"

private val SubtaskRowFallbackHeight = 64.dp
private val HeaderAddButtonHeight = 36.dp
private const val DRAG_ITEM_ALPHA = 0.8f
private const val DRAG_TARGET_ALPHA = 0.5f

private data class SubtaskListEntry(
    val task: Task,
    val extraBadgeLabel: String? = null,
    val onToggle: () -> Unit,
    val onOpen: () -> Unit,
)

/**
 * Displays a top-level task's subtasks inside [TaskBottomSheet] (#633).
 *
 * - With zero subtasks: a compact [EditorPropertyRow] matching empty Reminder and Attachments rows.
 * - With one or more subtasks: a full-width header (icon, title, `completed/total` badge, "+ Add"
 *   button) over connected-group [SubtaskItem] rows with long-press drag-to-reorder when 2+ items.
 */
@Composable
internal fun TaskBottomSheetSubtasksSection(
    subtasks: List<Task>,
    draftSubtasks: List<TasksContract.SubtaskDraft>,
    isParentCompleted: Boolean,
    actions: TaskSubtaskSectionActions,
    modifier: Modifier = Modifier,
) {
    val isDraftMode = draftSubtasks.isNotEmpty()
    val totalCount = if (isDraftMode) draftSubtasks.size else subtasks.size
    val completedCount =
        if (isDraftMode) draftSubtasks.count { it.isCompleted } else subtasks.count { it.isCompleted }
    val draftLabel = stringResource(R.string.draft_subtask_badge)

    AnimatedContent(
        targetState = totalCount > 0,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        modifier = modifier.testTag(TASK_SHEET_SUBTASKS_SECTION_TEST_TAG),
        label = "subtasks_section_state",
    ) { populated ->
        if (!populated) {
            EmptySubtasksRow(
                addEnabled = !isParentCompleted,
                onAddSubtask = actions.onAddSubtask,
            )
        } else {
            PopulatedSubtasksContent(
                subtasks = subtasks,
                draftSubtasks = draftSubtasks,
                completedCount = completedCount,
                totalCount = totalCount,
                draftLabel = draftLabel,
                isParentCompleted = isParentCompleted,
                actions = actions,
            )
        }
    }
}

@Composable
private fun PopulatedSubtasksContent(
    subtasks: List<Task>,
    draftSubtasks: List<TasksContract.SubtaskDraft>,
    completedCount: Int,
    totalCount: Int,
    draftLabel: String,
    isParentCompleted: Boolean,
    actions: TaskSubtaskSectionActions,
) {
    val isDraftMode = draftSubtasks.isNotEmpty()
    val entries =
        if (isDraftMode) {
            draftSubtasks.map { draft ->
                SubtaskListEntry(
                    task = draft.toPreviewTask(),
                    extraBadgeLabel = draftLabel,
                    onToggle = { actions.onToggleDraftSubtask(draft.tempId) },
                    onOpen = { actions.onOpenDraftSubtask(draft.tempId) },
                )
            }
        } else {
            subtasks.map { subtask ->
                SubtaskListEntry(
                    task = subtask,
                    onToggle = { actions.onToggleSubtask(subtask) },
                    onOpen = { actions.onOpenSubtask(subtask) },
                )
            }
        }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SubtasksSectionHeader(
            completedCount = completedCount,
            totalCount = totalCount,
            addEnabled = !isParentCompleted,
            onAddSubtask = actions.onAddSubtask,
        )
        ReorderableSubtasksList(
            entries = entries,
            itemsKey = if (isDraftMode) draftSubtasks else subtasks,
            onReorder = { from, to ->
                if (isDraftMode) {
                    actions.onReorderDraftSubtasks(from, to)
                } else {
                    actions.onReorderSubtasks(from, to, subtasks)
                }
            },
        )
    }
}

@Composable
private fun EmptySubtasksRow(
    addEnabled: Boolean,
    onAddSubtask: () -> Unit,
) {
    EditorPropertyRow(
        iconPainter = painterResource(R.drawable.ic_subtasks),
        iconContentDescription = stringResource(R.string.subtasks_section_title),
        iconBoxModifier = Modifier.width(48.dp).height(EDITOR_CONTROL_HEIGHT),
    ) {
        EditorAddButton(
            label = stringResource(R.string.add_subtask),
            onClick = onAddSubtask,
            enabled = addEnabled,
            modifier =
                Modifier
                    .padding(start = 4.dp)
                    .testTag(TASK_SHEET_ADD_SUBTASK_BUTTON_TEST_TAG),
        )
    }
}

@Composable
private fun SubtasksSectionHeader(
    completedCount: Int,
    totalCount: Int,
    addEnabled: Boolean,
    onAddSubtask: () -> Unit,
) {
    EditorPropertyRow(
        iconPainter = painterResource(R.drawable.ic_subtasks),
        iconContentDescription = stringResource(R.string.subtasks_section_title),
        iconBoxModifier = Modifier.width(48.dp).height(EDITOR_CONTROL_HEIGHT),
    ) {
        Row(
            modifier = Modifier.weight(1f).padding(start = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.subtasks_section_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Badge(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.testTag(TASK_SHEET_SUBTASK_COUNT_BADGE_TEST_TAG),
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
        SubtasksHeaderAddButton(
            enabled = addEnabled,
            onClick = onAddSubtask,
        )
    }
}

@Composable
private fun SubtasksHeaderAddButton(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val (addInteractionSource, addCornerRadius) =
        rememberPressableButtonAnimation(baseRadius = HeaderAddButtonHeight / 2, pressedRadius = 10.dp)
    FilledTonalButton(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        enabled = enabled,
        shape = RoundedCornerShape(addCornerRadius.value),
        interactionSource = addInteractionSource,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
        modifier =
            Modifier
                .height(HeaderAddButtonHeight)
                .testTag(TASK_SHEET_ADD_SUBTASK_BUTTON_TEST_TAG),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_add),
            contentDescription = null,
            modifier = Modifier.size(ButtonDefaults.IconSize),
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = stringResource(R.string.add_subtask_short),
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
        )
    }
}

private class SubtasksDragState {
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
private fun ReorderableSubtasksList(
    entries: List<SubtaskListEntry>,
    itemsKey: Any,
    onReorder: (fromIndex: Int, toIndex: Int) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val canReorder = entries.size > 1
    val dragState = remember { SubtasksDragState() }
    val spacingPx = remember(density) { with(density) { ConnectedCardGap.toPx() } }
    val fallbackStepPx = remember(density) { with(density) { SubtaskRowFallbackHeight.toPx() } }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(ConnectedCardGap),
    ) {
        entries.forEachIndexed { index, entry ->
            val dragModifier =
                if (canReorder) {
                    sheetSubtaskDragModifier(
                        index = index,
                        itemsKey = itemsKey,
                        isDragging = dragState.draggedIndex == index,
                        isTarget = dragState.targetIndex == index && dragState.draggedIndex != index,
                        dragOffset = dragState.dragOffset,
                        onMeasure = { if (dragState.measuredItemHeight == 0f) dragState.measuredItemHeight = it },
                        onDragStart = { dragState.start(index) },
                        onDragDelta = { delta ->
                            val stepHeight =
                                if (dragState.measuredItemHeight > 0f) {
                                    dragState.measuredItemHeight + spacingPx
                                } else {
                                    fallbackStepPx
                                }
                            if (dragState.move(index, delta, entries.lastIndex, stepHeight)) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                        },
                        onDragEnd = {
                            if (dragState.draggedIndex != dragState.targetIndex && dragState.targetIndex >= 0) {
                                onReorder(dragState.draggedIndex, dragState.targetIndex)
                            }
                            dragState.reset()
                        },
                        onDragCancel = { dragState.reset() },
                    )
                } else {
                    Modifier
                }

            SubtaskItem(
                subtask = entry.task,
                onToggleCompletion = { entry.onToggle() },
                onEdit = { entry.onOpen() },
                haptic = haptic,
                groupPosition = CardGroupPosition.of(index, entries.size),
                reorderable = canReorder,
                extraBadgeLabel = entry.extraBadgeLabel,
                modifier = dragModifier,
            )
        }
    }
}

private fun TasksContract.SubtaskDraft.toPreviewTask(): Task =
    Task(
        id = -tempId,
        title = title,
        description = description,
        priority = priority,
        reminderDate = reminderDate,
        isCompleted = isCompleted,
        parentTaskId = -1L,
        hasAttachments = attachments.isNotEmpty(),
    )

@Composable
private fun sheetSubtaskDragModifier(
    index: Int,
    itemsKey: Any,
    isDragging: Boolean,
    isTarget: Boolean,
    dragOffset: Float,
    onMeasure: (Float) -> Unit,
    onDragStart: () -> Unit,
    onDragDelta: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
): Modifier {
    val haptic = LocalHapticFeedback.current
    return Modifier
        .onSizeChanged { onMeasure(it.height.toFloat()) }
        .zIndex(if (isDragging) 1f else 0f)
        .graphicsLayer {
            if (isDragging) {
                translationY = dragOffset
                alpha = DRAG_ITEM_ALPHA
            } else if (isTarget) {
                alpha = DRAG_TARGET_ALPHA
            }
        }.pointerInput(itemsKey, index) {
            detectDragGesturesAfterLongPress(
                onDragStart = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onDragStart()
                },
                onDrag = { change, dragAmount ->
                    change.consume()
                    onDragDelta(dragAmount.y)
                },
                onDragEnd = onDragEnd,
                onDragCancel = onDragCancel,
            )
        }
}
