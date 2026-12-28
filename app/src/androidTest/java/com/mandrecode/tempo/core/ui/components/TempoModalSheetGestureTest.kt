package com.mandrecode.tempo.core.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.ui.theme.TempoTheme
import com.mandrecode.tempo.features.tasks.domain.model.TaskSection
import com.mandrecode.tempo.features.tasks.presentation.components.sections.SectionReorderSheet
import com.mandrecode.tempo.features.tasks.presentation.components.sections.SortBottomSheet
import com.mandrecode.tempo.features.tasks.presentation.model.SortOption
import kotlinx.collections.immutable.persistentListOf
import org.junit.Rule
import org.junit.Test

private const val SCROLL_AREA_TAG = "sheet_scroll_area"
private const val ROW_COUNT = 30
private const val ROW_HEIGHT_DP = 56
private const val SLOW_DRAG_DURATION_MS = 600L
private const val FAST_FLING_DURATION_MS = 80L

class TempoModalSheetGestureTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun string(resId: Int): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(resId)

    @Test
    fun scrollableBottomSheet_scrollsContentWithoutDismissing() {
        var dismissed = false
        val scrollState = androidx.compose.foundation.ScrollState(0)
        composeTestRule.setContent {
            TempoTheme {
                TempoModalBottomSheet(onDismissRequest = { dismissed = true }) {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .testTag(SCROLL_AREA_TAG)
                                .verticalScroll(scrollState),
                    ) {
                        repeat(ROW_COUNT) { index ->
                            Text(
                                text = "Row $index",
                                modifier = Modifier.fillMaxWidth().height(ROW_HEIGHT_DP.dp).padding(16.dp),
                            )
                        }
                    }
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag(SCROLL_AREA_TAG).performTouchInput {
            swipeUp(startY = bottom * 0.8f, endY = top + height * 0.1f)
        }
        composeTestRule.waitForIdle()
        val scrolledOffset = scrollState.value
        assertThat(scrolledOffset).isGreaterThan(0)
        assertThat(dismissed).isFalse()

        composeTestRule.onNodeWithTag(SCROLL_AREA_TAG).performTouchInput {
            swipeDown(startY = top + height * 0.2f, endY = top + height * 0.45f, durationMillis = SLOW_DRAG_DURATION_MS)
        }
        composeTestRule.waitForIdle()

        assertThat(scrollState.value).isLessThan(scrolledOffset)
        assertThat(dismissed).isFalse()
    }

    @Test
    fun scrollableBottomSheet_dragDownFromTop_dismissesSheet() {
        var dismissed = false
        composeTestRule.setContent {
            TempoTheme {
                TempoModalBottomSheet(onDismissRequest = { dismissed = true }) {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .testTag(SCROLL_AREA_TAG)
                                .verticalScroll(rememberScrollState()),
                    ) {
                        repeat(ROW_COUNT) { index ->
                            Text(
                                text = "Row $index",
                                modifier = Modifier.fillMaxWidth().height(ROW_HEIGHT_DP.dp).padding(16.dp),
                            )
                        }
                    }
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag(SCROLL_AREA_TAG).performTouchInput {
            swipeDown(startY = top + height * 0.2f, endY = bottom * 0.9f, durationMillis = SLOW_DRAG_DURATION_MS)
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000) { dismissed }
    }

    @Test
    fun scrollableBottomSheet_continuousDragPastTop_dismissesSheet() {
        var dismissed = false
        val scrollState = androidx.compose.foundation.ScrollState(0)
        composeTestRule.setContent {
            TempoTheme {
                TempoModalBottomSheet(onDismissRequest = { dismissed = true }) {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .testTag(SCROLL_AREA_TAG)
                                .verticalScroll(scrollState),
                    ) {
                        repeat(ROW_COUNT) { index ->
                            Text(
                                text = "Row $index",
                                modifier = Modifier.fillMaxWidth().height(ROW_HEIGHT_DP.dp).padding(16.dp),
                            )
                        }
                    }
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag(SCROLL_AREA_TAG).performTouchInput {
            swipeUp(startY = centerY, endY = centerY - 120f, durationMillis = 150L)
        }
        composeTestRule.waitForIdle()
        assertThat(scrollState.value).isGreaterThan(0)

        composeTestRule.onNodeWithTag(SCROLL_AREA_TAG).performTouchInput {
            swipeDown(startY = top + height * 0.15f, endY = bottom * 0.9f, durationMillis = SLOW_DRAG_DURATION_MS)
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000) { dismissed }
    }

    @Test
    fun scrollableBottomSheet_fastFlingToTop_doesNotDismissSheet() {
        var dismissed = false
        val scrollState = androidx.compose.foundation.ScrollState(0)
        composeTestRule.setContent {
            TempoTheme {
                TempoModalBottomSheet(onDismissRequest = { dismissed = true }) {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .testTag(SCROLL_AREA_TAG)
                                .verticalScroll(scrollState),
                    ) {
                        repeat(ROW_COUNT) { index ->
                            Text(
                                text = "Row $index",
                                modifier = Modifier.fillMaxWidth().height(ROW_HEIGHT_DP.dp).padding(16.dp),
                            )
                        }
                    }
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag(SCROLL_AREA_TAG).performTouchInput {
            swipeUp(startY = bottom * 0.9f, endY = top + height * 0.1f, durationMillis = 150L)
            swipeUp(startY = bottom * 0.9f, endY = top + height * 0.1f, durationMillis = 150L)
        }
        composeTestRule.waitForIdle()
        assertThat(scrollState.value).isGreaterThan(300)

        composeTestRule.onNodeWithTag(SCROLL_AREA_TAG).performTouchInput {
            swipeDown(startY = top + height * 0.15f, endY = bottom * 0.95f, durationMillis = FAST_FLING_DURATION_MS)
        }
        composeTestRule.waitForIdle()

        assertThat(dismissed).isFalse()
    }

    @Test
    fun dragHandle_dismissesEvenWhenContentIsScrolledDown() {
        var dismissed = false
        val scrollState = androidx.compose.foundation.ScrollState(0)
        composeTestRule.setContent {
            TempoTheme {
                TempoModalBottomSheet(onDismissRequest = { dismissed = true }) {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .testTag(SCROLL_AREA_TAG)
                                .verticalScroll(scrollState),
                    ) {
                        repeat(ROW_COUNT) { index ->
                            Text(
                                text = "Row $index",
                                modifier = Modifier.fillMaxWidth().height(ROW_HEIGHT_DP.dp).padding(16.dp),
                            )
                        }
                    }
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag(SCROLL_AREA_TAG).performTouchInput {
            swipeUp(startY = bottom * 0.9f, endY = top + height * 0.1f)
        }
        composeTestRule.waitForIdle()
        assertThat(scrollState.value).isGreaterThan(0)

        val handleLabel = string(R.string.dismiss_sheet)
        composeTestRule.onNodeWithContentDescription(handleLabel).performTouchInput {
            swipeDown(startY = centerY, endY = centerY + 600f, durationMillis = SLOW_DRAG_DURATION_MS)
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000) { dismissed }
    }

    @Test
    fun nonScrollableSortBottomSheet_bodyDragDismissesAndTapStillSelects() {
        var dismissed = false
        var selected: SortOption? = null
        var showSheet by mutableStateOf(true)
        composeTestRule.setContent {
            TempoTheme {
                if (showSheet) {
                    SortBottomSheet(
                        currentSortOption = SortOption.MANUAL,
                        onDismiss = {
                            dismissed = true
                            showSheet = false
                        },
                        onSelectSortOption = { selected = it },
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText(string(R.string.sort_by)).performTouchInput {
            swipeDown(startY = centerY, endY = centerY + 600f, durationMillis = SLOW_DRAG_DURATION_MS)
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000) { dismissed }

        dismissed = false
        composeTestRule.runOnIdle { showSheet = true }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText(string(SortOption.BY_DATE.labelResId)).performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000) { dismissed }
        assertThat(selected).isEqualTo(SortOption.BY_DATE)
    }

    @Test
    fun dirtyBottomSheet_bodyDragShowsDiscardConfirmation() {
        var dismissed = false
        composeTestRule.setContent {
            TempoTheme {
                TempoModalBottomSheet(
                    onDismissRequest = { dismissed = true },
                    hasUnsavedChanges = true,
                ) {
                    Text(
                        text = "Dirty sheet body",
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(240.dp)
                                .padding(24.dp)
                                .testTag(SCROLL_AREA_TAG),
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag(SCROLL_AREA_TAG).performTouchInput {
            swipeDown(startY = top + height * 0.1f, endY = bottom + 400f, durationMillis = SLOW_DRAG_DURATION_MS)
        }
        composeTestRule.waitForIdle()

        assertThat(dismissed).isFalse()
        composeTestRule.onNodeWithText(string(R.string.discard_changes)).assertIsDisplayed()
    }

    @Test
    fun sectionReorderSheet_handleDragReordersAndHeaderDragDismisses() {
        var reordered: Pair<Int, Int>? = null
        var dismissed = false
        val sections =
            persistentListOf(
                TaskSection(id = 1L, categoryId = 1L, name = "First", sortOrder = 0),
                TaskSection(id = 2L, categoryId = 1L, name = "Second", sortOrder = 1),
                TaskSection(id = 3L, categoryId = 1L, name = "Third", sortOrder = 2),
            )
        composeTestRule.setContent {
            TempoTheme {
                SectionReorderSheet(
                    sections = sections,
                    onReorder = { from, to, _ -> reordered = from to to },
                    onDismiss = { dismissed = true },
                )
            }
        }
        composeTestRule.waitForIdle()

        val reorderLabel = string(R.string.section_reorder)
        composeTestRule.onAllNodesWithContentDescription(reorderLabel)[0].performTouchInput {
            swipeDown(startY = centerY, endY = centerY + 260f, durationMillis = SLOW_DRAG_DURATION_MS)
        }
        composeTestRule.waitForIdle()

        assertThat(dismissed).isFalse()
        assertThat(reordered).isNotNull()

        composeTestRule.onNodeWithText(reorderLabel).performTouchInput {
            swipeDown(startY = centerY, endY = centerY + 600f, durationMillis = SLOW_DRAG_DURATION_MS)
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000) { dismissed }
    }

    @Test
    fun scrollableBottomSheet_shortFastFlingFromTop_dismissesByVelocity() {
        var dismissed = false
        val shortFlingPx = with(composeTestRule.density) { 70.dp.toPx() }
        composeTestRule.setContent {
            TempoTheme {
                TempoModalBottomSheet(onDismissRequest = { dismissed = true }) {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .testTag(SCROLL_AREA_TAG)
                                .verticalScroll(rememberScrollState()),
                    ) {
                        repeat(ROW_COUNT) { index ->
                            Text(
                                text = "Row $index",
                                modifier = Modifier.fillMaxWidth().height(ROW_HEIGHT_DP.dp).padding(16.dp),
                            )
                        }
                    }
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag(SCROLL_AREA_TAG).performTouchInput {
            val startY = top + height * 0.2f
            swipeDown(startY = startY, endY = startY + shortFlingPx, durationMillis = 50L)
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000) { dismissed }
    }

    @Test
    fun nonScrollableSheet_shortFastFling_dismissesByVelocity() {
        var dismissed = false
        val shortFlingPx = with(composeTestRule.density) { 70.dp.toPx() }
        composeTestRule.setContent {
            TempoTheme {
                TempoModalBottomSheet(onDismissRequest = { dismissed = true }) {
                    Text(
                        text = "Tall non-scrollable sheet body",
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(500.dp)
                                .padding(24.dp)
                                .testTag(SCROLL_AREA_TAG),
                    )
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag(SCROLL_AREA_TAG).performTouchInput {
            val startY = top + height * 0.2f
            swipeDown(startY = startY, endY = startY + shortFlingPx, durationMillis = 50L)
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000) { dismissed }
    }

    @Test
    fun scrollableBottomSheet_dragPastThresholdThenCancelFlickUp_restoresWithoutDismissing() {
        var dismissed = false
        val dragStepPx = with(composeTestRule.density) { 15.dp.toPx() }
        val cancelStepPx = with(composeTestRule.density) { 40.dp.toPx() }
        composeTestRule.setContent {
            TempoTheme {
                TempoModalBottomSheet(onDismissRequest = { dismissed = true }) {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .testTag(SCROLL_AREA_TAG)
                                .verticalScroll(rememberScrollState()),
                    ) {
                        repeat(ROW_COUNT) { index ->
                            Text(
                                text = "Row $index",
                                modifier = Modifier.fillMaxWidth().height(ROW_HEIGHT_DP.dp).padding(16.dp),
                            )
                        }
                    }
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag(SCROLL_AREA_TAG).performTouchInput {
            down(Offset(centerX, top + height * 0.2f))
            // Slowly pull past the 128dp cap (12 * 15dp = 180dp).
            repeat(12) {
                moveBy(Offset(0f, dragStepPx), delayMillis = 16L)
            }
            // Quickly flick upward to cancel before releasing.
            repeat(4) {
                moveBy(Offset(0f, -cancelStepPx), delayMillis = 10L)
            }
            up()
        }
        composeTestRule.waitForIdle()

        assertThat(dismissed).isFalse()
    }

    @Test
    fun scrollableTopSheet_scrollsAndDismissesOnUpwardDragAtBottom() {
        var dismissed = false
        val scrollState = androidx.compose.foundation.ScrollState(0)
        composeTestRule.setContent {
            TempoTheme {
                TempoModalTopSheet(onDismissRequest = { dismissed = true }) {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .testTag(SCROLL_AREA_TAG)
                                .verticalScroll(scrollState),
                    ) {
                        repeat(ROW_COUNT) { index ->
                            Text(
                                text = "Top row $index",
                                modifier = Modifier.fillMaxWidth().height(ROW_HEIGHT_DP.dp).padding(16.dp),
                            )
                        }
                    }
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag(SCROLL_AREA_TAG).performTouchInput {
            swipeUp(startY = bottom * 0.85f, endY = top + height * 0.2f, durationMillis = SLOW_DRAG_DURATION_MS)
        }
        composeTestRule.waitForIdle()
        assertThat(scrollState.value).isGreaterThan(0)
        assertThat(dismissed).isFalse()

        composeTestRule.runOnIdle {
            // Scroll to the bottom so the next upward drag crosses the dismiss boundary.
            scrollState.dispatchRawDelta((scrollState.maxValue - scrollState.value).toFloat())
        }
        composeTestRule.waitForIdle()
        assertThat(scrollState.value).isEqualTo(scrollState.maxValue)

        composeTestRule.onNodeWithTag(SCROLL_AREA_TAG).performTouchInput {
            swipeUp(startY = bottom * 0.85f, endY = top + height * 0.1f, durationMillis = SLOW_DRAG_DURATION_MS)
        }

        composeTestRule.waitUntil(timeoutMillis = 5_000) { dismissed }
    }
}
