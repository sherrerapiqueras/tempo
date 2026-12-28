package com.mandrecode.tempo.core.ui.components

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Velocity

/**
 * Coordinates modal-sheet dragging with nested scrollable content.
 *
 * Continuous slow drags past the scroll boundary hand off into moving the sheet
 * (`UserInput` only, with a pressed non-mouse pointer so mouse wheels never dismiss).
 * Reversing direction moves the sheet back to rest before inner content resumes scrolling.
 * Fling momentum (`SideEffect`) hitting a boundary is ignored so fast scrolls never close the sheet.
 */
internal fun createTempoModalSheetNestedScrollConnection(
    direction: TempoModalSheetDirection,
    layoutFactor: Int,
    isOpening: () -> Boolean,
    isDismissing: () -> Boolean,
    isDraggedFromRest: () -> Boolean,
    hasActiveTouchPointer: () -> Boolean,
    onDragDelta: (Float) -> Float,
    onSettle: (Float) -> Unit,
): NestedScrollConnection =
    object : NestedScrollConnection {
        private var settledInPreFling = false

        override fun onPreScroll(
            available: Offset,
            source: NestedScrollSource,
        ): Offset {
            if (source != NestedScrollSource.UserInput || isDismissing() || !isDraggedFromRest()) {
                return Offset.Zero
            }
            val delta = direction.axisDelta(available, layoutFactor)
            val consumed = onDragDelta(delta)
            return direction.toOffset(consumed, layoutFactor)
        }

        override fun onPostScroll(
            consumed: Offset,
            available: Offset,
            source: NestedScrollSource,
        ): Offset {
            val delta = direction.axisDelta(available, layoutFactor)
            val canDrag =
                source == NestedScrollSource.UserInput &&
                    !isOpening() &&
                    !isDismissing() &&
                    hasActiveTouchPointer() &&
                    delta * direction.dismissSign > 0f
            return if (canDrag) direction.toOffset(onDragDelta(delta), layoutFactor) else Offset.Zero
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (isDismissing() || !isDraggedFromRest()) {
                settledInPreFling = false
                return Velocity.Zero
            }
            settledInPreFling = true
            val axisVelocity = direction.axisVelocity(available, layoutFactor)
            onSettle(axisVelocity)
            return direction.toVelocity(axisVelocity, layoutFactor)
        }

        override suspend fun onPostFling(
            consumed: Velocity,
            available: Velocity,
        ): Velocity {
            val alreadySettled = settledInPreFling
            settledInPreFling = false
            if (alreadySettled || isDismissing() || !isDraggedFromRest()) {
                return Velocity.Zero
            }
            val axisVelocity = direction.axisVelocity(available, layoutFactor)
            onSettle(axisVelocity)
            return direction.toVelocity(axisVelocity, layoutFactor)
        }
    }

/**
 * Passively tracks whether a non-mouse pointer (touch/stylus) is currently pressed inside the
 * sheet without ever consuming events, so wheel-driven `UserInput` scrolls cannot drag the sheet.
 */
internal fun Modifier.trackActiveTouchPointer(hasActiveTouchPointer: MutableState<Boolean>): Modifier =
    pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val nonMouseChanges = event.changes.filter { it.type != PointerType.Mouse }
                if (nonMouseChanges.isNotEmpty()) {
                    hasActiveTouchPointer.value = nonMouseChanges.any { it.pressed }
                }
            }
        }
    }

/**
 * Main-pass sheet drag modifier used by both the sheet container (fallback for non-scrollable
 * regions) and the drag handle (which consumes directly before the parent even when scrolled).
 */
@Composable
internal fun Modifier.tempoModalSheetDrag(
    state: TempoModalSheetState,
    layoutFactor: Int,
): Modifier {
    val horizontal = state.direction.isHorizontal
    val draggableState =
        rememberDraggableState { delta ->
            state.dispatchDragDelta(if (horizontal) delta * layoutFactor else delta)
        }
    return draggable(
        state = draggableState,
        orientation = if (horizontal) Orientation.Horizontal else Orientation.Vertical,
        enabled = !state.dismissing.value && !state.isOpening.value,
        onDragStopped = { velocity ->
            if (state.isDraggedFromRest) {
                state.settle(if (horizontal) velocity * layoutFactor else velocity)
            }
        },
    )
}

private fun TempoModalSheetDirection.axisDelta(
    offset: Offset,
    layoutFactor: Int,
): Float = if (isHorizontal) offset.x * layoutFactor else offset.y

private fun TempoModalSheetDirection.toOffset(
    delta: Float,
    layoutFactor: Int,
): Offset = if (isHorizontal) Offset(delta * layoutFactor, 0f) else Offset(0f, delta)

private fun TempoModalSheetDirection.axisVelocity(
    velocity: Velocity,
    layoutFactor: Int,
): Float = if (isHorizontal) velocity.x * layoutFactor else velocity.y

private fun TempoModalSheetDirection.toVelocity(
    axisVelocity: Float,
    layoutFactor: Int,
): Velocity = if (isHorizontal) Velocity(axisVelocity * layoutFactor, 0f) else Velocity(0f, axisVelocity)
