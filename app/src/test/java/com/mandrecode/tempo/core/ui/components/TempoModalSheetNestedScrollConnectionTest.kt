package com.mandrecode.tempo.core.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

class TempoModalSheetNestedScrollConnectionTest {
    private class Harness(
        val direction: TempoModalSheetDirection,
        val layoutFactor: Int = 1,
        val axisSizePx: Float = 800f,
        var dismissing: Boolean = false,
        var opening: Boolean = false,
        var touchActive: Boolean = true,
        var offset: Float = 0f,
    ) {
        val settleVelocities = mutableListOf<Float>()

        val connection =
            createTempoModalSheetNestedScrollConnection(
                direction = direction,
                layoutFactor = layoutFactor,
                isOpening = { opening },
                isDismissing = { dismissing },
                isDraggedFromRest = { !opening && offset != 0f },
                hasActiveTouchPointer = { touchActive },
                onDragDelta = { delta ->
                    val target = direction.coerceDragOffset(offset + delta, axisSizePx)
                    val consumed = target - offset
                    offset = target
                    consumed
                },
                onSettle = { velocity -> settleVelocities.add(velocity) },
            )
    }

    @Test
    fun bottom_contentConsumesScroll_sheetDoesNotMove() {
        val harness = Harness(TempoModalSheetDirection.Bottom)

        val pre = harness.connection.onPreScroll(Offset(0f, 80f), NestedScrollSource.UserInput)
        val post = harness.connection.onPostScroll(Offset(0f, 80f), Offset.Zero, NestedScrollSource.UserInput)

        assertThat(pre).isEqualTo(Offset.Zero)
        assertThat(post).isEqualTo(Offset.Zero)
        assertThat(harness.offset).isEqualTo(0f)
    }

    @Test
    fun bottom_atTopWithUserInputAndTouch_pullsSheetAndConsumesLeftover() {
        val harness = Harness(TempoModalSheetDirection.Bottom)

        val post = harness.connection.onPostScroll(Offset(0f, 20f), Offset(0f, 50f), NestedScrollSource.UserInput)

        assertThat(post).isEqualTo(Offset(0f, 50f))
        assertThat(harness.offset).isEqualTo(50f)
    }

    @Test
    fun bottom_whileDisplaced_preScrollRestoresToZeroBeforeChildReceivesRemainder() {
        val harness = Harness(TempoModalSheetDirection.Bottom, offset = 60f)

        val consumed = harness.connection.onPreScroll(Offset(0f, -100f), NestedScrollSource.UserInput)

        assertThat(consumed).isEqualTo(Offset(0f, -60f))
        assertThat(harness.offset).isEqualTo(0f)
    }

    @Test
    fun bottom_sideEffectFlingMomentum_neverMovesOrSettlesSheet() =
        runTest {
            val harness = Harness(TempoModalSheetDirection.Bottom)

            val pre = harness.connection.onPreScroll(Offset(0f, 40f), NestedScrollSource.SideEffect)
            val post = harness.connection.onPostScroll(Offset.Zero, Offset(0f, 200f), NestedScrollSource.SideEffect)
            val preFling = harness.connection.onPreFling(Velocity(0f, 2_000f))
            val postFling = harness.connection.onPostFling(Velocity(0f, 1_000f), Velocity(0f, 1_000f))

            assertThat(pre).isEqualTo(Offset.Zero)
            assertThat(post).isEqualTo(Offset.Zero)
            assertThat(preFling).isEqualTo(Velocity.Zero)
            assertThat(postFling).isEqualTo(Velocity.Zero)
            assertThat(harness.offset).isEqualTo(0f)
            assertThat(harness.settleVelocities).isEmpty()
        }

    @Test
    fun bottom_mouseWheelUserInput_ignoredInPostScroll() {
        val harness = Harness(TempoModalSheetDirection.Bottom, touchActive = false)

        val post = harness.connection.onPostScroll(Offset.Zero, Offset(0f, 120f), NestedScrollSource.UserInput)

        assertThat(post).isEqualTo(Offset.Zero)
        assertThat(harness.offset).isEqualTo(0f)
    }

    @Test
    fun bottom_preFlingWhileDisplaced_settlesOnceAndConsumesVerticalVelocity() =
        runTest {
            val harness = Harness(TempoModalSheetDirection.Bottom, offset = 120f)

            val preFling = harness.connection.onPreFling(Velocity(300f, -1_500f))
            val postFling = harness.connection.onPostFling(Velocity.Zero, Velocity.Zero)

            assertThat(preFling).isEqualTo(Velocity(0f, -1_500f))
            assertThat(postFling).isEqualTo(Velocity.Zero)
            assertThat(harness.settleVelocities).containsExactly(-1_500f)
        }

    @Test
    fun bottom_horizontalAndOppositeScrollAtRest_ignored() {
        val harness = Harness(TempoModalSheetDirection.Bottom)

        val horizontal = harness.connection.onPostScroll(Offset.Zero, Offset(90f, 0f), NestedScrollSource.UserInput)
        val upward = harness.connection.onPostScroll(Offset.Zero, Offset(0f, -90f), NestedScrollSource.UserInput)

        assertThat(horizontal).isEqualTo(Offset.Zero)
        assertThat(upward).isEqualTo(Offset.Zero)
        assertThat(harness.offset).isEqualTo(0f)
    }

    @Test
    fun top_upwardOverflowDragsNegativeAndDownwardPreScrollRestoresFirst() =
        runTest {
            val harness = Harness(TempoModalSheetDirection.Top)

            val post = harness.connection.onPostScroll(Offset.Zero, Offset(0f, -80f), NestedScrollSource.UserInput)
            assertThat(post).isEqualTo(Offset(0f, -80f))
            assertThat(harness.offset).isEqualTo(-80f)

            val pre = harness.connection.onPreScroll(Offset(0f, 120f), NestedScrollSource.UserInput)
            assertThat(pre).isEqualTo(Offset(0f, 80f))
            assertThat(harness.offset).isEqualTo(0f)

            val sideEffect =
                harness.connection.onPostScroll(
                    Offset.Zero,
                    Offset(0f, -80f),
                    NestedScrollSource.SideEffect,
                )
            assertThat(sideEffect).isEqualTo(Offset.Zero)
            assertThat(harness.offset).isEqualTo(0f)
        }

    @Test
    fun end_ltrAndRtl_mirrorBottomSemanticsAlongXAxis() =
        runTest {
            val ltr = Harness(TempoModalSheetDirection.End, layoutFactor = 1)
            val ltrPost = ltr.connection.onPostScroll(Offset.Zero, Offset(90f, 0f), NestedScrollSource.UserInput)
            assertThat(ltrPost).isEqualTo(Offset(90f, 0f))
            assertThat(ltr.offset).isEqualTo(90f)
            val ltrFling = ltr.connection.onPreFling(Velocity(1_200f, 400f))
            assertThat(ltrFling).isEqualTo(Velocity(1_200f, 0f))
            assertThat(ltr.settleVelocities).containsExactly(1_200f)

            val rtl = Harness(TempoModalSheetDirection.End, layoutFactor = -1)
            val rtlPost = rtl.connection.onPostScroll(Offset.Zero, Offset(-90f, 0f), NestedScrollSource.UserInput)
            assertThat(rtlPost).isEqualTo(Offset(-90f, 0f))
            assertThat(rtl.offset).isEqualTo(90f)
            val rtlPre = rtl.connection.onPreScroll(Offset(50f, 0f), NestedScrollSource.UserInput)
            assertThat(rtlPre).isEqualTo(Offset(50f, 0f))
            assertThat(rtl.offset).isEqualTo(40f)
            val rtlFling = rtl.connection.onPreFling(Velocity(-1_200f, 400f))
            assertThat(rtlFling).isEqualTo(Velocity(-1_200f, 0f))
            assertThat(rtl.settleVelocities).containsExactly(1_200f)
        }

    @Test
    fun openingOrDismissingGuards_skipScrollAndSettle() =
        runTest {
            val opening = Harness(TempoModalSheetDirection.Bottom, opening = true, offset = 200f)
            assertThat(opening.connection.onPreScroll(Offset(0f, -50f), NestedScrollSource.UserInput))
                .isEqualTo(Offset.Zero)
            assertThat(opening.connection.onPostScroll(Offset.Zero, Offset(0f, 50f), NestedScrollSource.UserInput))
                .isEqualTo(Offset.Zero)
            assertThat(opening.offset).isEqualTo(200f)
            assertThat(opening.connection.onPreFling(Velocity(0f, 1_500f))).isEqualTo(Velocity.Zero)
            assertThat(opening.settleVelocities).isEmpty()

            val dismissing = Harness(TempoModalSheetDirection.Bottom, dismissing = true, offset = 200f)
            assertThat(dismissing.connection.onPreScroll(Offset(0f, -50f), NestedScrollSource.UserInput))
                .isEqualTo(Offset.Zero)
            assertThat(dismissing.connection.onPostScroll(Offset.Zero, Offset(0f, 50f), NestedScrollSource.UserInput))
                .isEqualTo(Offset.Zero)
            assertThat(dismissing.connection.onPreFling(Velocity(0f, 1_500f))).isEqualTo(Velocity.Zero)
            assertThat(dismissing.settleVelocities).isEmpty()
        }

    @Test
    fun bottom_postFlingFallback_settlesWhenDisplacedWithoutPreFling() =
        runTest {
            val harness = Harness(TempoModalSheetDirection.Bottom, offset = 90f)

            val postFling = harness.connection.onPostFling(Velocity.Zero, Velocity(100f, 800f))

            assertThat(postFling).isEqualTo(Velocity(0f, 800f))
            assertThat(harness.settleVelocities).containsExactly(800f)
        }
}
