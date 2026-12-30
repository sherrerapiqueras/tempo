package com.mandrecode.tempo.features.cloud.presentation

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.mandrecode.tempo.core.ui.theme.TempoTheme
import com.mandrecode.tempo.features.cloud.domain.model.CloudActivityDirection
import com.mandrecode.tempo.features.cloud.domain.model.CloudActivitySnapshot
import com.mandrecode.tempo.features.cloud.domain.model.CloudAppLogEntry
import com.mandrecode.tempo.features.cloud.domain.model.CloudLogLevel
import com.mandrecode.tempo.features.cloud.domain.model.CloudNetworkActivityEntry
import com.mandrecode.tempo.features.cloud.domain.model.CloudOperationType
import com.mandrecode.tempo.features.cloud.domain.model.CloudRequestOutcome
import kotlinx.collections.immutable.persistentListOf
import kotlin.time.Instant

private val previewTime = Instant.parse("2026-12-30T11:30:00Z")
private val sampleSnapshot =
    CloudActivitySnapshot(
        networkEntries =
            persistentListOf(
                CloudNetworkActivityEntry(
                    id = "1",
                    timestamp = previewTime,
                    operation = CloudOperationType.SYNC_PULL,
                    direction = CloudActivityDirection.INBOUND,
                    method = "GET",
                    sanitizedPath = "/v1/sync/pull",
                    statusCode = 200,
                    outcome = CloudRequestOutcome.SUCCESS,
                    durationMs = 142,
                    requestBytes = null,
                    responseBytes = 512,
                    correlationId = "req-abc-123",
                    errorSummary = null,
                ),
                CloudNetworkActivityEntry(
                    id = "2",
                    timestamp = previewTime,
                    operation = CloudOperationType.LIST_DEVICES,
                    direction = CloudActivityDirection.INBOUND,
                    method = "GET",
                    sanitizedPath = "/v1/account/devices",
                    statusCode = null,
                    outcome = CloudRequestOutcome.NETWORK_ERROR,
                    durationMs = 31,
                    requestBytes = null,
                    responseBytes = null,
                    correlationId = null,
                    errorSummary = "ConnectException",
                ),
            ),
        appLogs =
            persistentListOf(
                CloudAppLogEntry(
                    id = "a1",
                    timestamp = previewTime,
                    level = CloudLogLevel.INFO,
                    tag = "SyncEngine",
                    message = "Sync started trigger=MANUAL",
                ),
            ),
    )

@Preview(name = "Activity Empty - Light", device = "id:pixel_9", showBackground = true)
@Preview(
    name = "Activity Empty - Dark",
    device = "id:pixel_9",
    showBackground = true,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun CloudActivityEmptyPreview() {
    TempoTheme {
        CloudActivityContent(
            uiState = CloudActivityContract.UiState(),
            onEvent = {},
            onOpenRawLogs = {},
        )
    }
}

@Preview(name = "Activity Populated - Light", device = "id:pixel_9", showBackground = true)
@Preview(
    name = "Activity Populated - Dark",
    device = "id:pixel_9",
    showBackground = true,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun CloudActivityPopulatedPreview() {
    TempoTheme {
        CloudActivityContent(
            uiState =
                CloudActivityContract.UiState(
                    snapshot = sampleSnapshot,
                    expandedEntryId = "1",
                ),
            onEvent = {},
            onOpenRawLogs = {},
        )
    }
}

@Preview(name = "Raw Logs - Light", device = "id:pixel_9", showBackground = true)
@Preview(
    name = "Raw Logs - Dark",
    device = "id:pixel_9",
    showBackground = true,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun CloudRawLogsPreview() {
    TempoTheme {
        CloudRawLogsContent(
            uiState = CloudActivityContract.UiState(snapshot = sampleSnapshot),
            onEvent = {},
        )
    }
}
