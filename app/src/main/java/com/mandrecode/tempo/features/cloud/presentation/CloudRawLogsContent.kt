package com.mandrecode.tempo.features.cloud.presentation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.ui.components.ExpressiveSnackbarHost
import com.mandrecode.tempo.features.cloud.domain.model.CloudLogLevel
import com.mandrecode.tempo.features.cloud.domain.model.CloudLogSanitizer
import com.mandrecode.tempo.features.cloud.domain.model.CloudRequestOutcome
import kotlin.time.Instant

internal const val CLOUD_RAW_LOGS_LIST_TEST_TAG = "cloud_raw_logs_list"
internal const val CLOUD_RAW_LOGS_EMPTY_TEST_TAG = "cloud_raw_logs_empty"
private val CARD_CORNER_RADIUS = 24.dp
private val ZERO_CORNER_RADIUS = 0.dp

private data class RawLogLine(
    val key: String,
    val timestamp: Instant,
    val text: String,
    val level: CloudLogLevel,
)

/**
 * Pure Compose monospaced viewer for sanitized HTTP & internal Tempo lifecycle logs (#697).
 *
 * Adaptive layout: single-column scrollable monospace card inside `SettingsPageScaffold` across
 * compact, medium, and expanded window size classes.
 */
@Composable
fun CloudRawLogsContent(
    uiState: CloudActivityContract.UiState,
    onEvent: (CloudActivityContract.UiEvent) -> Unit,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    val lines =
        remember(uiState.snapshot) {
            buildRawLines(uiState)
        }
    val navPadding = WindowInsets.navigationBars.asPaddingValues()

    Box(modifier = modifier.fillMaxSize()) {
        if (lines.isEmpty()) {
            CloudActivityEmptyState(
                titleRes = R.string.cloud_raw_logs_empty_title,
                subtitleRes = R.string.cloud_raw_logs_empty_subtitle,
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(navPadding)
                        .testTag(CLOUD_RAW_LOGS_EMPTY_TEST_TAG),
            )
        } else {
            CloudRawLogsList(
                lines = lines,
                modifier = Modifier.fillMaxSize().padding(navPadding),
            )
        }

        ExpressiveSnackbarHost(
            hostState = snackbarHostState,
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding(),
        )
    }

    if (uiState.showClearConfirmDialog) {
        ClearCloudActivityDialog(
            onConfirm = { onEvent(CloudActivityContract.UiEvent.ClearConfirmed) },
            onDismiss = { onEvent(CloudActivityContract.UiEvent.ClearDismissed) },
        )
    }
}

@Composable
private fun CloudRawLogsList(
    lines: List<RawLogLine>,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.testTag(CLOUD_RAW_LOGS_LIST_TEST_TAG),
        contentPadding = PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 24.dp),
    ) {
        item(key = "redaction_notice") {
            Text(
                text = stringResource(R.string.cloud_raw_logs_redaction_notice),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 12.dp),
            )
        }
        itemsIndexed(
            items = lines,
            key = { _, line -> line.key },
        ) { index, line ->
            val topRadius = if (index == 0) CARD_CORNER_RADIUS else ZERO_CORNER_RADIUS
            val bottomRadius = if (index == lines.lastIndex) CARD_CORNER_RADIUS else ZERO_CORNER_RADIUS
            val topPadding = if (index == 0) 16.dp else 4.dp
            val bottomPadding = if (index == lines.lastIndex) 16.dp else 4.dp
            val lineColor =
                when (line.level) {
                    CloudLogLevel.ERROR -> MaterialTheme.colorScheme.error
                    CloudLogLevel.WARN -> MaterialTheme.colorScheme.onSurfaceVariant
                    CloudLogLevel.INFO -> MaterialTheme.colorScheme.onSurface
                }
            Surface(
                shape =
                    RoundedCornerShape(
                        topStart = topRadius,
                        topEnd = topRadius,
                        bottomStart = bottomRadius,
                        bottomEnd = bottomRadius,
                    ),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = line.text,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = lineColor,
                    modifier =
                        Modifier.padding(
                            start = 16.dp,
                            end = 16.dp,
                            top = topPadding,
                            bottom = bottomPadding,
                        ),
                )
            }
        }
    }
}

private fun buildRawLines(uiState: CloudActivityContract.UiState): List<RawLogLine> =
    buildList {
        uiState.snapshot.networkEntries.forEach { entry ->
            val level =
                when (entry.outcome) {
                    CloudRequestOutcome.SUCCESS -> CloudLogLevel.INFO
                    CloudRequestOutcome.RATE_LIMITED -> CloudLogLevel.WARN
                    else -> CloudLogLevel.ERROR
                }
            add(
                RawLogLine(
                    key = "http_${entry.id}",
                    timestamp = entry.timestamp,
                    text = CloudLogSanitizer.formatNetworkEntryLine(entry),
                    level = level,
                ),
            )
        }
        uiState.snapshot.appLogs.forEach { entry ->
            add(
                RawLogLine(
                    key = "app_${entry.id}",
                    timestamp = entry.timestamp,
                    text = CloudLogSanitizer.formatAppLogLine(entry),
                    level = entry.level,
                ),
            )
        }
    }.sortedByDescending { it.timestamp }
