package com.mandrecode.tempo.core.ui.navigation

import androidx.compose.ui.geometry.Rect
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class NavPillIndicatorTest {
    @Test
    fun `indicatorTravelDirection returns Forward when target center is greater`() {
        val current = IndicatorSpan(start = 0f, end = 48f)
        val target = IndicatorSpan(start = 56f, end = 140f)

        assertThat(indicatorTravelDirection(current, target)).isEqualTo(IndicatorTravelDirection.Forward)
    }

    @Test
    fun `indicatorTravelDirection returns Backward when target center is smaller`() {
        val current = IndicatorSpan(start = 100f, end = 200f)
        val target = IndicatorSpan(start = 0f, end = 48f)

        assertThat(indicatorTravelDirection(current, target)).isEqualTo(IndicatorTravelDirection.Backward)
    }

    @Test
    fun `indicatorTravelDirection returns Stationary within epsilon`() {
        val current = IndicatorSpan(start = 10f, end = 110f)
        val target = IndicatorSpan(start = 10.2f, end = 110.2f)

        assertThat(indicatorTravelDirection(current, target)).isEqualTo(IndicatorTravelDirection.Stationary)
    }

    @Test
    fun `edgeSpringSpecsFor gives leading edge snappier spring in travel direction`() {
        val forward =
            edgeSpringSpecsFor(
                direction = IndicatorTravelDirection.Forward,
                current = IndicatorSpan(0f, 100f),
                target = IndicatorSpan(150f, 250f),
            )
        assertThat(forward.endSpec).isEqualTo(LeadingEdgeSpring)
        assertThat(forward.startSpec).isEqualTo(TrailingEdgeSpring)

        val forwardBraking =
            edgeSpringSpecsFor(
                direction = IndicatorTravelDirection.Forward,
                current = IndicatorSpan(200f, 260f),
                target = IndicatorSpan(150f, 250f),
            )
        assertThat(forwardBraking.startSpec).isEqualTo(ResizeEdgeSpring)
        assertThat(forwardBraking.endSpec).isEqualTo(ResizeEdgeSpring)

        val backward =
            edgeSpringSpecsFor(
                direction = IndicatorTravelDirection.Backward,
                current = IndicatorSpan(150f, 250f),
                target = IndicatorSpan(0f, 100f),
            )
        assertThat(backward.startSpec).isEqualTo(LeadingEdgeSpring)
        assertThat(backward.endSpec).isEqualTo(TrailingEdgeSpring)

        val backwardBraking =
            edgeSpringSpecsFor(
                direction = IndicatorTravelDirection.Backward,
                current = IndicatorSpan(0f, 80f),
                target = IndicatorSpan(20f, 100f),
            )
        assertThat(backwardBraking.startSpec).isEqualTo(ResizeEdgeSpring)
        assertThat(backwardBraking.endSpec).isEqualTo(ResizeEdgeSpring)

        val stationary = edgeSpringSpecsFor(IndicatorTravelDirection.Stationary)
        assertThat(stationary.startSpec).isEqualTo(ResizeEdgeSpring)
        assertThat(stationary.endSpec).isEqualTo(ResizeEdgeSpring)
    }

    @Test
    fun `clampIndicatorSpan enforces minimum circular length without overflowing container`() {
        val pinched = clampIndicatorSpan(start = 180f, end = 195f, maxExtent = 200f, minLength = 48f)
        assertThat(pinched).isEqualTo(IndicatorSpan(start = 152f, end = 200f))
        assertThat(pinched.length).isEqualTo(48f)

        val centeredPinch = clampIndicatorSpan(start = 95f, end = 105f, maxExtent = 200f, minLength = 48f)
        assertThat(centeredPinch).isEqualTo(IndicatorSpan(start = 76f, end = 124f))
    }

    @Test
    fun `clampIndicatorSpan clamps overshoot inside container extent and preserves ordering`() {
        val overshotStart = clampIndicatorSpan(start = -12f, end = 90f, maxExtent = 200f)
        assertThat(overshotStart).isEqualTo(IndicatorSpan(start = 0f, end = 90f))

        val overshotEnd = clampIndicatorSpan(start = 110f, end = 230f, maxExtent = 200f)
        assertThat(overshotEnd).isEqualTo(IndicatorSpan(start = 110f, end = 200f))

        val inverted = clampIndicatorSpan(start = 120f, end = 80f, maxExtent = 200f)
        assertThat(inverted).isEqualTo(IndicatorSpan(start = 120f, end = 120f))

        val zeroMax = clampIndicatorSpan(start = 10f, end = 50f, maxExtent = -5f)
        assertThat(zeroMax).isEqualTo(IndicatorSpan(start = 0f, end = 0f))
    }

    @Test
    fun `shouldSnapIndicator snaps on initial placement or when returning from hidden`() {
        assertThat(shouldSnapIndicator(hasPlacedOnce = false, wasHidden = false)).isTrue()
        assertThat(shouldSnapIndicator(hasPlacedOnce = true, wasHidden = true)).isTrue()
        assertThat(shouldSnapIndicator(hasPlacedOnce = true, wasHidden = false)).isFalse()
    }

    @Test
    fun `rect spans extract main and cross axes accurately`() {
        val rect = Rect(left = 10f, top = 20f, right = 130f, bottom = 68f)

        assertThat(rect.spanAlong(IndicatorAxis.Horizontal)).isEqualTo(IndicatorSpan(10f, 130f))
        assertThat(rect.crossSpanAlong(IndicatorAxis.Horizontal)).isEqualTo(IndicatorSpan(20f, 68f))
        assertThat(rect.spanAlong(IndicatorAxis.Vertical)).isEqualTo(IndicatorSpan(20f, 68f))
        assertThat(rect.crossSpanAlong(IndicatorAxis.Vertical)).isEqualTo(IndicatorSpan(10f, 130f))
    }

    @Test
    fun `stepSpringEdge advances leading edge faster than trailing edge and converges cleanly`() {
        val dtNanos = 16_666_667L
        val leadStep =
            stepSpringEdge(
                state = SpringEdgeState(0f, 0f),
                target = 200f,
                spec = LeadingEdgeSpring,
                dtNanos = dtNanos,
            )
        val trailStep =
            stepSpringEdge(
                state = SpringEdgeState(0f, 0f),
                target = 200f,
                spec = TrailingEdgeSpring,
                dtNanos = dtNanos,
            )

        assertThat(leadStep.value).isGreaterThan(trailStep.value)

        var edge = SpringEdgeState(0f, 0f)
        repeat(120) {
            edge = stepSpringEdge(edge, target = 200f, spec = LeadingEdgeSpring, dtNanos = dtNanos)
        }
        assertThat(edge).isEqualTo(SpringEdgeState(value = 200f, velocity = 0f))

        var backwardEdge = SpringEdgeState(294f, 0f)
        repeat(120) {
            backwardEdge = stepSpringEdge(backwardEdge, target = 0f, spec = LeadingEdgeSpring, dtNanos = dtNanos)
        }
        assertThat(backwardEdge).isEqualTo(SpringEdgeState(value = 0f, velocity = 0f))
    }
}
