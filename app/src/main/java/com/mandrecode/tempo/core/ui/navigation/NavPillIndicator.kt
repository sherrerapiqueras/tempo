package com.mandrecode.tempo.core.ui.navigation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FloatSpringSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.toSize
import com.mandrecode.tempo.core.ui.theme.TempoMotionTokens
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

internal enum class IndicatorAxis {
    Horizontal,
    Vertical,
}

internal data class IndicatorSpan(
    val start: Float,
    val end: Float,
) {
    val center: Float get() = (start + end) / 2f
    val length: Float get() = (end - start).coerceAtLeast(0f)
}

internal enum class IndicatorTravelDirection {
    Forward,
    Backward,
    Stationary,
}

internal data class EdgeSpringSpecs(
    val startSpec: FloatSpringSpec,
    val endSpec: FloatSpringSpec,
)

internal data class SpringEdgeState(
    val value: Float,
    val velocity: Float,
)

private const val CENTER_EPSILON_PX = 0.5f
private const val SETTLE_POSITION_EPSILON_PX = 0.5f
private const val SETTLE_VELOCITY_EPSILON_PX_PER_SEC = 1f
private const val MAX_FRAME_STEP_NANOS = 32_000_000L
private const val LEADING_EDGE_DAMPING_RATIO = 0.78f
private const val LEADING_EDGE_STIFFNESS = 420f
private const val TRAILING_EDGE_DAMPING_RATIO = 0.86f
private const val TRAILING_EDGE_STIFFNESS = 200f
private const val HIDDEN_INDICATOR_SCALE = 0.85f
private const val VISIBLE_INDICATOR_ALPHA = 1f
private const val VISIBLE_INDICATOR_SCALE = 1f

internal val LeadingEdgeSpring: FloatSpringSpec =
    FloatSpringSpec(
        dampingRatio = LEADING_EDGE_DAMPING_RATIO,
        stiffness = LEADING_EDGE_STIFFNESS,
    )

internal val TrailingEdgeSpring: FloatSpringSpec =
    FloatSpringSpec(
        dampingRatio = TRAILING_EDGE_DAMPING_RATIO,
        stiffness = TRAILING_EDGE_STIFFNESS,
    )

internal val ResizeEdgeSpring: FloatSpringSpec =
    FloatSpringSpec(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMedium,
    )

private val RevealScaleSpring =
    spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMedium,
    )

internal fun indicatorTravelDirection(
    current: IndicatorSpan,
    target: IndicatorSpan,
): IndicatorTravelDirection {
    val delta = target.center - current.center
    return when {
        delta > CENTER_EPSILON_PX -> IndicatorTravelDirection.Forward
        delta < -CENTER_EPSILON_PX -> IndicatorTravelDirection.Backward
        else -> IndicatorTravelDirection.Stationary
    }
}

internal fun edgeSpringSpecsFor(
    direction: IndicatorTravelDirection,
    current: IndicatorSpan = IndicatorSpan(0f, 0f),
    target: IndicatorSpan = IndicatorSpan(0f, 0f),
): EdgeSpringSpecs =
    when (direction) {
        IndicatorTravelDirection.Forward -> {
            // Only trail the start edge while it is still behind target.start; if a shrinking
            // previous tab pulls target.start leftward, brake with the critically damped spring.
            val startSpec = if (current.start < target.start) TrailingEdgeSpring else ResizeEdgeSpring
            val endSpec = if (current.end < target.end) LeadingEdgeSpring else ResizeEdgeSpring
            EdgeSpringSpecs(startSpec = startSpec, endSpec = endSpec)
        }

        IndicatorTravelDirection.Backward -> {
            val startSpec = if (current.start > target.start) LeadingEdgeSpring else ResizeEdgeSpring
            val endSpec = if (current.end > target.end) TrailingEdgeSpring else ResizeEdgeSpring
            EdgeSpringSpecs(startSpec = startSpec, endSpec = endSpec)
        }

        IndicatorTravelDirection.Stationary -> {
            EdgeSpringSpecs(startSpec = ResizeEdgeSpring, endSpec = ResizeEdgeSpring)
        }
    }

internal fun stepSpringEdge(
    state: SpringEdgeState,
    target: Float,
    spec: FloatSpringSpec,
    dtNanos: Long,
): SpringEdgeState {
    val clampedDt = dtNanos.coerceIn(1L, MAX_FRAME_STEP_NANOS)
    val nextValue = spec.getValueFromNanos(clampedDt, state.value, target, state.velocity)
    val nextVelocity = spec.getVelocityFromNanos(clampedDt, state.value, target, state.velocity)
    val settled =
        abs(target - nextValue) <= SETTLE_POSITION_EPSILON_PX &&
            abs(nextVelocity) <= SETTLE_VELOCITY_EPSILON_PX_PER_SEC
    return if (settled) {
        SpringEdgeState(value = target, velocity = 0f)
    } else {
        SpringEdgeState(value = nextValue, velocity = nextVelocity)
    }
}

internal fun clampIndicatorSpan(
    start: Float,
    end: Float,
    maxExtent: Float,
    minLength: Float = 0f,
): IndicatorSpan {
    val safeMax = maxExtent.coerceAtLeast(0f)
    val effectiveMin = minLength.coerceIn(0f, safeMax)
    var clampedStart = start.coerceIn(0f, safeMax)
    var clampedEnd = end.coerceIn(clampedStart, safeMax)
    if (clampedEnd - clampedStart < effectiveMin) {
        val center = (clampedStart + clampedEnd) / 2f
        val half = effectiveMin / 2f
        clampedStart = (center - half).coerceIn(0f, safeMax - effectiveMin)
        clampedEnd = clampedStart + effectiveMin
    }
    return IndicatorSpan(start = clampedStart, end = clampedEnd)
}

internal fun shouldSnapIndicator(
    hasPlacedOnce: Boolean,
    wasHidden: Boolean,
): Boolean = !hasPlacedOnce || wasHidden

internal fun Rect.spanAlong(axis: IndicatorAxis): IndicatorSpan =
    when (axis) {
        IndicatorAxis.Horizontal -> IndicatorSpan(start = left, end = right)
        IndicatorAxis.Vertical -> IndicatorSpan(start = top, end = bottom)
    }

internal fun Rect.crossSpanAlong(axis: IndicatorAxis): IndicatorSpan =
    when (axis) {
        IndicatorAxis.Horizontal -> IndicatorSpan(start = top, end = bottom)
        IndicatorAxis.Vertical -> IndicatorSpan(start = left, end = right)
    }

@Composable
internal fun rememberIndicatorCornerRadius(isPressed: Boolean): State<Dp> =
    animateDpAsState(
        targetValue = if (isPressed) FloatingToolbarPressedRadius else FloatingToolbarItemSize / 2,
        animationSpec = tween(TempoMotionTokens.DURATION_SHORT_MILLIS),
        label = "navIndicatorCornerRadius",
    )

@Stable
private class NavPillIndicatorState(
    initialSelectedIndex: Int,
) {
    val slotBounds = mutableStateMapOf<Int, Rect>()
    val alphaAnim = Animatable(if (initialSelectedIndex >= 0) VISIBLE_INDICATOR_ALPHA else 0f)
    val scaleAnim = Animatable(if (initialSelectedIndex >= 0) VISIBLE_INDICATOR_SCALE else HIDDEN_INDICATOR_SCALE)

    var startValue by mutableFloatStateOf(0f)
        private set
    var endValue by mutableFloatStateOf(0f)
        private set
    var hasPlacedOnce by mutableStateOf(false)
        private set
    var lastAnimatedIndex by mutableIntStateOf(initialSelectedIndex)
        private set

    private var startVelocity = 0f
    private var endVelocity = 0f
    private var wasHidden = initialSelectedIndex < 0
    private var activeDirection = IndicatorTravelDirection.Stationary
    private var currentSelectedIndex = initialSelectedIndex
    private var currentTargetSpan: IndicatorSpan? = null
    private val wakeSignal = Channel<Unit>(Channel.CONFLATED)

    fun recordSlotBounds(
        index: Int,
        bounds: Rect,
    ) {
        if (slotBounds[index] != bounds) {
            slotBounds[index] = bounds
            if (index == currentSelectedIndex) {
                wakeSignal.trySend(Unit)
            }
        }
    }

    fun updateTarget(
        selectedIndex: Int,
        targetSpan: IndicatorSpan?,
    ) {
        val indexChanged = selectedIndex != currentSelectedIndex
        val spanChanged = targetSpan != currentTargetSpan
        currentSelectedIndex = selectedIndex
        currentTargetSpan = targetSpan
        if (indexChanged || spanChanged) {
            wakeSignal.trySend(Unit)
        }
    }

    suspend fun runAnimationLoop(axis: IndicatorAxis) {
        while (true) {
            processCurrentTarget(axis)
            wakeSignal.receive()
        }
    }

    private suspend fun processCurrentTarget(axis: IndicatorAxis) {
        val selectedIndex = currentSelectedIndex
        val initialSpan = latestSpanFor(selectedIndex, axis)
        when {
            selectedIndex < 0 -> {
                hide()
            }

            initialSpan == null -> {
                // Waiting for first layout pass of the selected slot.
            }

            shouldSnapIndicator(hasPlacedOnce = hasPlacedOnce, wasHidden = wasHidden) -> {
                snapAndReveal(selectedIndex, initialSpan)
            }

            else -> {
                animateUntilSettled(axis)
            }
        }
    }

    private fun latestSpanFor(
        index: Int,
        axis: IndicatorAxis,
    ): IndicatorSpan? = if (index >= 0) slotBounds[index]?.spanAlong(axis) else null

    private suspend fun hide() =
        coroutineScope {
            wasHidden = true
            launch { alphaAnim.animateTo(0f, tween(TempoMotionTokens.DURATION_SHORT_MILLIS)) }
            launch { scaleAnim.animateTo(HIDDEN_INDICATOR_SCALE, tween(TempoMotionTokens.DURATION_SHORT_MILLIS)) }
        }

    private suspend fun snapAndReveal(
        selectedIndex: Int,
        span: IndicatorSpan,
    ) = coroutineScope {
        startValue = span.start
        endValue = span.end
        startVelocity = 0f
        endVelocity = 0f
        hasPlacedOnce = true
        lastAnimatedIndex = selectedIndex
        activeDirection = IndicatorTravelDirection.Stationary
        if (wasHidden) {
            wasHidden = false
            launch { alphaAnim.animateTo(VISIBLE_INDICATOR_ALPHA, tween(TempoMotionTokens.DURATION_SHORT_MILLIS)) }
            launch { scaleAnim.animateTo(VISIBLE_INDICATOR_SCALE, RevealScaleSpring) }
        } else {
            alphaAnim.snapTo(VISIBLE_INDICATOR_ALPHA)
            scaleAnim.snapTo(VISIBLE_INDICATOR_SCALE)
        }
    }

    private suspend fun animateUntilSettled(axis: IndicatorAxis) {
        var lastFrameNanos = withFrameNanos { it }
        var done = false
        while (!done) {
            val selectedIndex = currentSelectedIndex
            val target = latestSpanFor(selectedIndex, axis)
            when {
                selectedIndex < 0 -> {
                    hide()
                    done = true
                }

                target == null -> {
                    done = true
                }

                else -> {
                    val frameNanos = withFrameNanos { it }
                    val dtNanos = (frameNanos - lastFrameNanos).coerceAtLeast(1L)
                    lastFrameNanos = frameNanos
                    done = advanceFrame(selectedIndex = selectedIndex, target = target, dtNanos = dtNanos)
                }
            }
        }
    }

    private fun advanceFrame(
        selectedIndex: Int,
        target: IndicatorSpan,
        dtNanos: Long,
    ): Boolean {
        val currentSpan = IndicatorSpan(start = startValue, end = endValue)
        if (selectedIndex != lastAnimatedIndex) {
            activeDirection = indicatorTravelDirection(current = currentSpan, target = target)
            lastAnimatedIndex = selectedIndex
        }
        val specs = edgeSpringSpecsFor(direction = activeDirection, current = currentSpan, target = target)
        val nextStart =
            stepSpringEdge(
                state = SpringEdgeState(startValue, startVelocity),
                target = target.start,
                spec = specs.startSpec,
                dtNanos = dtNanos,
            )
        val nextEnd =
            stepSpringEdge(
                state = SpringEdgeState(endValue, endVelocity),
                target = target.end,
                spec = specs.endSpec,
                dtNanos = dtNanos,
            )
        startValue = nextStart.value
        startVelocity = nextStart.velocity
        endValue = nextEnd.value
        endVelocity = nextEnd.velocity
        return isSettled(nextStart, nextEnd, target)
    }

    private fun isSettled(
        start: SpringEdgeState,
        end: SpringEdgeState,
        target: IndicatorSpan,
    ): Boolean =
        start.value == target.start &&
            start.velocity == 0f &&
            end.value == target.end &&
            end.velocity == 0f
}

/**
 * Draws a single shared elastic pill indicator behind the navigation slots.
 *
 * The indicator tracks the selected slot's measured bounds along [axis] using asymmetric
 * leading/trailing edge springs evaluated continuously per frame while moving, so the shape
 * stretches organically even while adjacent tab labels expand/collapse, and renders zero frames
 * once settled.
 */
@Composable
internal fun NavPillIndicatorContainer(
    selectedIndex: Int,
    axis: IndicatorAxis,
    indicatorColor: Color,
    cornerRadius: Dp,
    modifier: Modifier = Modifier,
    content: @Composable (slotModifier: (index: Int) -> Modifier) -> Unit,
) {
    val currentCornerRadius by rememberUpdatedState(cornerRadius)
    NavPillIndicatorContainer(
        selectedIndex = selectedIndex,
        axis = axis,
        indicatorColor = indicatorColor,
        cornerRadiusProvider = { currentCornerRadius },
        modifier = modifier,
        content = content,
    )
}

@Composable
internal fun NavPillIndicatorContainer(
    selectedIndex: Int,
    axis: IndicatorAxis,
    indicatorColor: Color,
    cornerRadiusProvider: () -> Dp,
    modifier: Modifier = Modifier,
    content: @Composable (slotModifier: (index: Int) -> Modifier) -> Unit,
) {
    val state = remember(axis) { NavPillIndicatorState(selectedIndex) }
    val currentSelectedIndex by rememberUpdatedState(selectedIndex)

    SideEffect {
        val targetRect = if (selectedIndex >= 0) state.slotBounds[selectedIndex] else null
        state.updateTarget(selectedIndex = selectedIndex, targetSpan = targetRect?.spanAlong(axis))
    }

    LaunchedEffect(axis) {
        state.runAnimationLoop(axis)
    }

    val slotModifier: (Int) -> Modifier =
        remember(state) {
            { index ->
                Modifier.onPlaced { coordinates ->
                    val measured = Rect(offset = coordinates.positionInParent(), size = coordinates.size.toSize())
                    state.recordSlotBounds(index = index, bounds = measured)
                }
            }
        }

    Box(
        modifier =
            modifier.drawBehind {
                val activeIndex = currentSelectedIndex
                val targetRect = if (activeIndex >= 0) state.slotBounds[activeIndex] else null
                val targetSpan = targetRect?.spanAlong(axis)
                drawIndicatorLayer(
                    state = state,
                    selectedIndex = activeIndex,
                    axis = axis,
                    targetRect = targetRect,
                    targetSpan = targetSpan,
                    indicatorColor = indicatorColor,
                    cornerRadiusPx = cornerRadiusProvider().toPx(),
                )
            },
    ) {
        content(slotModifier)
    }
}

private fun DrawScope.drawIndicatorLayer(
    state: NavPillIndicatorState,
    selectedIndex: Int,
    axis: IndicatorAxis,
    targetRect: Rect?,
    targetSpan: IndicatorSpan?,
    indicatorColor: Color,
    cornerRadiusPx: Float,
) {
    val activeRect = targetRect ?: state.slotBounds[state.lastAnimatedIndex] ?: return
    val isInitialDraw = !state.hasPlacedOnce && selectedIndex >= 0
    val drawnAlpha = if (isInitialDraw) VISIBLE_INDICATOR_ALPHA else state.alphaAnim.value
    if (drawnAlpha <= 0f) return

    val rawSpan =
        if (isInitialDraw && targetSpan != null) {
            targetSpan
        } else {
            IndicatorSpan(start = state.startValue, end = state.endValue)
        }
    val maxExtent = if (axis == IndicatorAxis.Horizontal) size.width else size.height
    val crossSpan = activeRect.crossSpanAlong(axis)
    val minPillLength = minOf(crossSpan.length, FloatingToolbarItemSize.toPx())
    val mainSpan = clampIndicatorSpan(rawSpan.start, rawSpan.end, maxExtent, minLength = minPillLength)
    if (mainSpan.length > 0f && crossSpan.length > 0f) {
        val drawnScale = if (isInitialDraw) VISIBLE_INDICATOR_SCALE else state.scaleAnim.value
        val topLeft =
            if (axis == IndicatorAxis.Horizontal) {
                Offset(x = mainSpan.start, y = crossSpan.start)
            } else {
                Offset(x = crossSpan.start, y = mainSpan.start)
            }
        val rectSize =
            if (axis == IndicatorAxis.Horizontal) {
                Size(width = mainSpan.length, height = crossSpan.length)
            } else {
                Size(width = crossSpan.length, height = mainSpan.length)
            }
        val pivot = Offset(x = topLeft.x + rectSize.width / 2f, y = topLeft.y + rectSize.height / 2f)
        val clampedRadius = cornerRadiusPx.coerceAtMost(minOf(rectSize.width, rectSize.height) / 2f)

        scale(scale = drawnScale, pivot = pivot) {
            drawRoundRect(
                color = indicatorColor.copy(alpha = indicatorColor.alpha * drawnAlpha),
                topLeft = topLeft,
                size = rectSize,
                cornerRadius = CornerRadius(clampedRadius, clampedRadius),
            )
        }
    }
}
