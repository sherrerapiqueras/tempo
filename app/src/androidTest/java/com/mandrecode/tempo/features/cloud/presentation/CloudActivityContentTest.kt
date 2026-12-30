package com.mandrecode.tempo.features.cloud.presentation

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.ui.theme.TempoTheme
import com.mandrecode.tempo.features.cloud.domain.model.CloudActivityDirection
import com.mandrecode.tempo.features.cloud.domain.model.CloudActivitySnapshot
import com.mandrecode.tempo.features.cloud.domain.model.CloudAppLogEntry
import com.mandrecode.tempo.features.cloud.domain.model.CloudLogLevel
import com.mandrecode.tempo.features.cloud.domain.model.CloudNetworkActivityEntry
import com.mandrecode.tempo.features.cloud.domain.model.CloudOperationType
import com.mandrecode.tempo.features.cloud.domain.model.CloudRequestOutcome
import kotlinx.collections.immutable.persistentListOf
import org.junit.Rule
import org.junit.Test
import kotlin.time.Instant

class CloudActivityContentTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val sampleTime = Instant.parse("2026-12-30T10:00:00Z")
    private val sampleSnapshot =
        CloudActivitySnapshot(
            networkEntries =
                persistentListOf(
                    CloudNetworkActivityEntry(
                        id = "req-1",
                        timestamp = sampleTime,
                        operation = CloudOperationType.SYNC_PULL,
                        direction = CloudActivityDirection.INBOUND,
                        method = "GET",
                        sanitizedPath = "/v1/sync/pull",
                        statusCode = 200,
                        outcome = CloudRequestOutcome.SUCCESS,
                        durationMs = 88,
                        requestBytes = null,
                        responseBytes = 320,
                        correlationId = "cid-99",
                        errorSummary = null,
                    ),
                ),
            appLogs =
                persistentListOf(
                    CloudAppLogEntry(
                        id = "app-1",
                        timestamp = sampleTime,
                        level = CloudLogLevel.INFO,
                        tag = "SyncEngine",
                        message = "Sync started trigger=MANUAL",
                    ),
                ),
        )

    private fun localizedString(
        resId: Int,
        vararg args: Any,
    ): String =
        InstrumentationRegistry
            .getInstrumentation()
            .targetContext
            .getString(resId, *args)

    @Test
    fun givenNoRequests_whenActivityDisplayed_thenShowsEmptyStateAndRawLogButton() {
        var rawOpened = false
        composeTestRule.setContent {
            TempoTheme {
                CloudActivityContent(
                    uiState = CloudActivityContract.UiState(),
                    onEvent = {},
                    onOpenRawLogs = { rawOpened = true },
                )
            }
        }

        composeTestRule.onNodeWithTag(CLOUD_ACTIVITY_EMPTY_TEST_TAG).assertIsDisplayed()
        composeTestRule.onNodeWithText(localizedString(R.string.cloud_activity_empty_title)).assertIsDisplayed()
        composeTestRule.onNodeWithTag(CLOUD_ACTIVITY_RAW_BUTTON_TEST_TAG).assertIsDisplayed().performClick()
        assertThat(rawOpened).isTrue()
    }

    @Test
    fun givenExpandedEntry_whenDisplayed_thenShowsSanitizedPathAndCorrelationId() {
        composeTestRule.setContent {
            TempoTheme {
                CloudActivityContent(
                    uiState =
                        CloudActivityContract.UiState(
                            snapshot = sampleSnapshot,
                            expandedEntryId = "req-1",
                        ),
                    onEvent = {},
                    onOpenRawLogs = {},
                )
            }
        }

        composeTestRule.onNodeWithText("GET /v1/sync/pull").assertIsDisplayed()
        composeTestRule
            .onNodeWithText(localizedString(R.string.cloud_activity_correlation_id, "cid-99"))
            .assertIsDisplayed()
    }

    @Test
    fun givenRawLogsAndClearDialog_whenDisplayed_thenRendersMonospaceLinesAndDialog() {
        composeTestRule.setContent {
            TempoTheme {
                CloudRawLogsContent(
                    uiState =
                        CloudActivityContract.UiState(
                            snapshot = sampleSnapshot,
                            showClearConfirmDialog = true,
                        ),
                    onEvent = {},
                )
            }
        }

        composeTestRule.onNodeWithTag(CLOUD_RAW_LOGS_LIST_TEST_TAG).assertIsDisplayed()
        composeTestRule
            .onNodeWithText(localizedString(R.string.cloud_activity_clear_dialog_title))
            .assertIsDisplayed()
    }
}
