package com.mandrecode.tempo.features.cloud.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import com.mandrecode.tempo.features.cloud.domain.model.CloudRequestOutcome
import kotlin.time.Instant

internal const val CLOUD_RAW_LOGS_LIST_TEST_TAG = "cloud_raw_logs_list"
internal const val CLOUD_RAW_LOGS_EMPTY_TEST_TAG = "cloud_raw_logs_empty"

private data class RawLogLine(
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
    Column(
        modifier =
            modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 16.dp, bottom = 24.dp)
                .testTag(CLOUD_RAW_LOGS_LIST_TEST_TAG),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.cloud_raw_logs_redaction_notice),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                lines.forEach { line ->
                    val lineColor =
                        when (line.level) {
                            CloudLogLevel.ERROR -> MaterialTheme.colorScheme.error
                            CloudLogLevel.WARN -> MaterialTheme.colorScheme.onSurfaceVariant
                            CloudLogLevel.INFO -> MaterialTheme.colorScheme.onSurface
                        }
                    Text(
                        text = line.text,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = lineColor,
                    )
                }
            }
        }
    }
}

private fun buildRawLines(uiState: CloudActivityContract.UiState): List<RawLogLine> =
    buildList {
        uiState.snapshot.networkEntries.forEach { entry ->
            val statusPart = entry.statusCode?.toString() ?: "NET_ERR"
            val cidPart = entry.correlationId?.let { " cid=$it" }.orEmpty()
            val errPart = entry.errorSummary?.let { " err=$it" }.orEmpty()
            val level =
                when (entry.outcome) {
                    CloudRequestOutcome.SUCCESS -> CloudLogLevel.INFO
                    CloudRequestOutcome.RATE_LIMITED -> CloudLogLevel.WARN
                    else -> CloudLogLevel.ERROR
                }
            add(
                RawLogLine(
                    timestamp = entry.timestamp,
                    text =
                        "${entry.timestamp} [HTTP] ${entry.method} ${entry.sanitizedPath} -> " +
                            "$statusPart (${entry.durationMs}ms)$cidPart$errPart",
                    level = level,
                ),
            )
        }
        uiState.snapshot.appLogs.forEach { entry ->
            add(
                RawLogLine(
                    timestamp = entry.timestamp,
                    text = "${entry.timestamp} [APP/${entry.level.name}] ${entry.tag}: ${entry.message}",
                    level = entry.level,
                ),
            )
        }
    }.sortedByDescending { it.timestamp }
