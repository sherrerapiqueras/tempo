package com.mandrecode.tempo.core.ui.components

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mandrecode.tempo.core.ui.theme.TempoMotionTokens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

private val SIDE_SHEET_WIDTH = 412.dp

internal class TempoModalSheetState(
    val direction: TempoModalSheetDirection,
    private val maxSheetHeightState: State<Dp>,
    private val dismissAxisSizePxState: State<Float>,
    private val maxDismissThresholdPxState: State<Float>,
    private val flingVelocityThresholdPxState: State<Float>,
    private val hasUnsavedChangesState: State<Boolean>,
    private val onDismissState: State<() -> Unit>,
    private val scope: CoroutineScope,
    initialAxisSizePx: Float,
) {
    val maxSheetHeight: Dp
        get() = maxSheetHeightState.value

    val dismissAxisSizePx: Float
        get() = dismissAxisSizePxState.value

    val offsetPx: MutableFloatState = mutableFloatStateOf(direction.hiddenOffset(initialAxisSizePx))
    val sheetExtentPx: MutableFloatState = mutableFloatStateOf(0f)
    val isOpening: MutableState<Boolean> = mutableStateOf(true)
    val dismissing: MutableState<Boolean> = mutableStateOf(false)
    val showDiscardDialog: MutableState<Boolean> = mutableStateOf(false)
    val forceDismiss: MutableState<Boolean> = mutableStateOf(false)
    val isExpandedToStatusBar: MutableState<Boolean> = mutableStateOf(false)

    private var animationJob: Job? = null

    val isDraggedFromRest: Boolean
        get() = !isOpening.value && offsetPx.floatValue != 0f

    val onRequestDismiss: () -> Unit = {
        if (hasUnsavedChangesState.value && !forceDismiss.value) {
            animateRestore()
            showDiscardDialog.value = true
        } else {
            animateDismiss()
        }
    }

    fun effectiveAxisSizePx(): Float =
        if (sheetExtentPx.floatValue > 0f) {
            sheetExtentPx.floatValue
        } else {
            dismissAxisSizePx
        }

    fun startEntranceAnimation() {
        if (dismissing.value) return
        animationJob?.cancel()
        animationJob =
            scope.launch {
                try {
                    animateOffsetTo(0f)
                } finally {
                    isOpening.value = false
                }
            }
    }

    fun dispatchDragDelta(deltaPx: Float): Float {
        if (dismissing.value || isOpening.value) return 0f
        animationJob?.cancel()
        val current = offsetPx.floatValue
        val target = direction.coerceDragOffset(current + deltaPx, effectiveAxisSizePx())
        val consumed = target - current
        if (consumed != 0f) {
            offsetPx.floatValue = target
        }
        return consumed
    }

    fun settle(velocityPxPerSec: Float) {
        if (dismissing.value) return
        val dismiss =
            direction.shouldDismiss(
                offset = offsetPx.floatValue,
                sheetExtentPx = effectiveAxisSizePx(),
                velocityPxPerSec = velocityPxPerSec,
                maxDismissThresholdPx = maxDismissThresholdPxState.value,
                flingVelocityThresholdPx = flingVelocityThresholdPxState.value,
            )
        if (dismiss) {
            onRequestDismiss()
        } else {
            animateRestore()
        }
    }

    fun animateRestore() {
        if (dismissing.value) return
        animationJob?.cancel()
        isOpening.value = false
        animationJob =
            scope.launch {
                animateOffsetTo(0f)
            }
    }

    fun handlePredictiveBackProgress(progress: Float) {
        if (dismissing.value) return
        animationJob?.cancel()
        isOpening.value = false
        offsetPx.floatValue =
            direction.dismissOffsetForProgress(
                axisSizePx = effectiveAxisSizePx(),
                progress = progress,
            )
    }

    fun animateDismiss() {
        if (dismissing.value) return
        dismissing.value = true
        isOpening.value = false
        animationJob?.cancel()
        animationJob =
            scope.launch {
                try {
                    animateOffsetTo(direction.hiddenOffset(effectiveAxisSizePx()))
                } finally {
                    onDismissState.value()
                }
            }
    }

    private suspend fun animateOffsetTo(targetValue: Float) {
        animate(
            initialValue = offsetPx.floatValue,
            targetValue = targetValue,
            animationSpec = tween(TempoMotionTokens.DURATION_SHEET_MILLIS),
        ) { value, _ ->
            offsetPx.floatValue = value
        }
    }
}

@Composable
internal fun rememberTempoModalSheetState(
    direction: TempoModalSheetDirection,
    onDismissRequest: () -> Unit,
    hasUnsavedChanges: Boolean,
): TempoModalSheetState {
    val currentHasUnsavedChanges = rememberUpdatedState(hasUnsavedChanges)
    val currentOnDismiss = rememberUpdatedState(onDismissRequest)
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val initialAxisSizePx = rememberDismissAxisSizePx(direction)
    val currentAxisSizePx = rememberUpdatedState(initialAxisSizePx)
    val maxSheetHeightState =
        rememberUpdatedState(
            rememberTempoModalSheetMaxHeight(direction, rememberWindowHeightDp()),
        )
    val maxDismissThresholdPxState =
        rememberUpdatedState(with(density) { MAX_DISMISS_THRESHOLD.toPx() })
    val flingVelocityThresholdPxState =
        rememberUpdatedState(with(density) { FLING_VELOCITY_THRESHOLD.toPx() })

    return remember(direction) {
        TempoModalSheetState(
            direction = direction,
            maxSheetHeightState = maxSheetHeightState,
            dismissAxisSizePxState = currentAxisSizePx,
            maxDismissThresholdPxState = maxDismissThresholdPxState,
            flingVelocityThresholdPxState = flingVelocityThresholdPxState,
            hasUnsavedChangesState = currentHasUnsavedChanges,
            onDismissState = currentOnDismiss,
            scope = scope,
            initialAxisSizePx = initialAxisSizePx,
        )
    }
}

@Composable
private fun rememberTempoModalSheetMaxHeight(
    direction: TempoModalSheetDirection,
    screenHeightDp: Dp,
): Dp {
    val statusBarTopPadding = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    return remember(direction, screenHeightDp, statusBarTopPadding) {
        direction.maxHeight(
            screenHeight = screenHeightDp,
            topInset = statusBarTopPadding,
        )
    }
}

/**
 * The dismiss axis is vertical for top/bottom sheets (the window height guarantees the sheet
 * fully exits) and horizontal for side sheets (the sheet's own width is enough to hide it).
 */
@Composable
private fun rememberDismissAxisSizePx(direction: TempoModalSheetDirection): Float {
    val windowSize = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    return if (direction.isHorizontal) {
        with(density) { minOf(SIDE_SHEET_WIDTH.toPx(), windowSize.width.toFloat()) }
    } else {
        windowSize.height.toFloat()
    }
}

@Composable
private fun rememberWindowHeightDp(): Dp =
    with(LocalDensity.current) {
        LocalWindowInfo.current.containerSize.height
            .toFloat()
            .toDp()
    }

/** How far the sheet is open along its dismiss axis: 0 hidden, 1 fully in place. */
internal fun TempoModalSheetState.openFraction(): Float {
    val extent = effectiveAxisSizePx()
    return if (extent <= 0f) 1f else (1f - abs(offsetPx.floatValue) / extent).coerceIn(0f, 1f)
}
