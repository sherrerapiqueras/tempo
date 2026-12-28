package com.mandrecode.tempo.features.tasks.presentation.components

import androidx.activity.ExperimentalActivityApi
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.ui.util.rememberPressableButtonAnimation
import com.mandrecode.tempo.core.ui.util.rememberPressableIconButtonAnimation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private const val SUBTASK_SLIDE_DURATION_MS = 280
private val BackButtonSize = 40.dp
private val BackIconSize = 20.dp
private val BackColumnWidth = 48.dp
private val HeaderTitleBaseRadius = 16.dp
private val HeaderTitlePressedRadius = 10.dp
private val BackButtonBaseRadius = 20.dp
private val BackButtonPressedRadius = 12.dp

/**
 * Slides between the parent task pane (`0f`) and subtask pane (`1f`) side by side with no
 * crossfade bleed-through, smooth height interpolation, and live predictive-back peeking when
 * [predictiveBackEnabled] is true.
 */
@OptIn(ExperimentalActivityApi::class)
@Composable
internal fun SubtaskSlideContainer(
    isSubtaskVisible: Boolean,
    predictiveBackEnabled: Boolean,
    isDockedPane: Boolean,
    onReturnToParent: () -> Unit,
    parentContent: @Composable ColumnScope.() -> Unit,
    modifier: Modifier = Modifier,
    subtaskContent: @Composable ColumnScope.() -> Unit,
) {
    val currentOnReturnToParent by rememberUpdatedState(onReturnToParent)
    val slideProgress = remember { Animatable(if (isSubtaskVisible) 1f else 0f) }

    LaunchedEffect(isSubtaskVisible) {
        val target = if (isSubtaskVisible) 1f else 0f
        if (slideProgress.value != target) {
            slideProgress.animateTo(
                targetValue = target,
                animationSpec = tween(SUBTASK_SLIDE_DURATION_MS, easing = FastOutSlowInEasing),
            )
        }
    }

    if (predictiveBackEnabled) {
        SubtaskSlidePredictiveBackHandler(
            slideProgress = slideProgress,
            onReturnToParent = currentOnReturnToParent,
        )
    }

    val p = slideProgress.value
    val showParent = !isSubtaskVisible || p < 1f
    val showSubtask = isSubtaskVisible || p > 0f
    val paneModifier =
        Modifier
            .fillMaxWidth()
            .then(if (isDockedPane) Modifier.fillMaxHeight() else Modifier)

    Layout(
        modifier = modifier.fillMaxWidth().clipToBounds(),
        content = {
            if (showParent) {
                Column(modifier = paneModifier, content = parentContent)
            }
            if (showSubtask) {
                Column(modifier = paneModifier, content = subtaskContent)
            }
        },
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints) }
        layoutSlidePanes(placeables, constraints, p)
    }
}

@OptIn(ExperimentalActivityApi::class)
@Composable
private fun SubtaskSlidePredictiveBackHandler(
    slideProgress: Animatable<Float, *>,
    onReturnToParent: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    PredictiveBackHandler { progress ->
        try {
            progress.collect { backEvent ->
                slideProgress.snapTo((1f - backEvent.progress).coerceIn(0f, 1f))
            }
            onReturnToParent()
        } catch (cancellation: CancellationException) {
            scope.launch {
                slideProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(SUBTASK_SLIDE_DURATION_MS, easing = FastOutSlowInEasing),
                )
            }
            throw cancellation
        }
    }
}

private fun androidx.compose.ui.layout.MeasureScope.layoutSlidePanes(
    placeables: List<androidx.compose.ui.layout.Placeable>,
    constraints: androidx.compose.ui.unit.Constraints,
    progress: Float,
): androidx.compose.ui.layout.MeasureResult {
    if (placeables.size == 1) {
        val single = placeables[0]
        return layout(single.width, single.height) {
            single.placeRelative(0, 0)
        }
    }
    val parentPlaceable = placeables[0]
    val subtaskPlaceable = placeables[1]
    val width =
        if (constraints.hasBoundedWidth) {
            constraints.maxWidth
        } else {
            maxOf(parentPlaceable.width, subtaskPlaceable.width)
        }
    val height =
        lerp(parentPlaceable.height.toFloat(), subtaskPlaceable.height.toFloat(), progress)
            .roundToInt()
            .coerceIn(constraints.minHeight, constraints.maxHeight)
    return layout(width, height) {
        val parentX = (-progress * width).roundToInt()
        val subtaskX = ((1f - progress) * width).roundToInt()
        parentPlaceable.placeRelative(parentX, 0)
        subtaskPlaceable.placeRelative(subtaskX, 0)
    }
}

/**
 * Option B subtask header: circular shape-reactive back button aligned with the 48dp property
 * icon rail below, plus a shape-reactive parent context block with eyebrow label and no divider.
 */
@Composable
internal fun SubtaskBreadcrumbHeader(
    parentTitle: String,
    statusLabel: String,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptic = LocalHapticFeedback.current
    val label = parentTitle.ifBlank { stringResource(R.string.subtasks_section_title) }
    val backContentDescription = stringResource(R.string.back_to_parent_task, label)
    val triggerBack: () -> Unit = {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        onBackClick()
    }

    Row(
        modifier = modifier.fillMaxWidth().padding(bottom = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SubtaskHeaderBackButton(
            contentDescription = backContentDescription,
            onClick = triggerBack,
        )
        SubtaskHeaderTitleBlock(
            statusLabel = statusLabel,
            parentTitle = label,
            onClick = triggerBack,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SubtaskHeaderBackButton(
    contentDescription: String,
    onClick: () -> Unit,
) {
    val (backInteraction, backRadius) =
        rememberPressableIconButtonAnimation(
            baseRadius = BackButtonBaseRadius,
            pressedRadius = BackButtonPressedRadius,
        )
    Box(
        modifier = Modifier.width(BackColumnWidth),
        contentAlignment = Alignment.CenterStart,
    ) {
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(backRadius.value),
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            interactionSource = backInteraction,
            modifier =
                Modifier
                    .size(BackButtonSize)
                    .testTag(TASK_SHEET_PARENT_PILL_TEST_TAG),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_back),
                    contentDescription = contentDescription,
                    modifier = Modifier.size(BackIconSize),
                )
            }
        }
    }
}

@Composable
private fun SubtaskHeaderTitleBlock(
    statusLabel: String,
    parentTitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (titleInteraction, titleRadius) =
        rememberPressableButtonAnimation(
            baseRadius = HeaderTitleBaseRadius,
            pressedRadius = HeaderTitlePressedRadius,
        )
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(titleRadius.value),
        color = Color.Transparent,
        interactionSource = titleInteraction,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
        ) {
            Text(
                text = statusLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Text(
                text = parentTitle,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
