package com.mandrecode.tempo.features.cloud.presentation

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.ui.components.CardGroupPosition
import com.mandrecode.tempo.core.ui.components.ConnectedCardGap
import com.mandrecode.tempo.core.ui.components.DialogCancelButton
import com.mandrecode.tempo.core.ui.components.DialogConfirmButton
import com.mandrecode.tempo.core.ui.components.ExpressiveSnackbarHost
import com.mandrecode.tempo.core.ui.components.glassCardElevation
import com.mandrecode.tempo.core.ui.glass.DialogWindowGlass
import com.mandrecode.tempo.core.ui.glass.glassCardColor
import com.mandrecode.tempo.core.ui.theme.TempoSpacing
import com.mandrecode.tempo.core.ui.theme.dialogTitle
import com.mandrecode.tempo.core.ui.theme.emptyStateTitle
import com.mandrecode.tempo.features.cloud.domain.model.CloudActivityDirection
import com.mandrecode.tempo.features.cloud.domain.model.CloudNetworkActivityEntry
import com.mandrecode.tempo.features.cloud.domain.model.CloudOperationType
import com.mandrecode.tempo.features.cloud.domain.model.CloudRequestOutcome
import com.mandrecode.tempo.features.settings.presentation.SettingsIcon
import com.mandrecode.tempo.features.settings.presentation.SettingsItem
import com.mandrecode.tempo.features.settings.presentation.SettingsItemPadding
import com.mandrecode.tempo.features.settings.presentation.SettingsRowMinHeight
import com.mandrecode.tempo.features.settings.presentation.SettingsSection

internal const val CLOUD_ACTIVITY_RAW_BUTTON_TEST_TAG = "cloud_activity_raw_button"
internal const val CLOUD_ACTIVITY_EMPTY_TEST_TAG = "cloud_activity_empty"
internal const val CLOUD_ACTIVITY_CARD_PREFIX = "cloud_activity_card_"
private val ACTIVITY_CARD_RADIUS = 24.dp
private const val EMPTY_TITLE_ALPHA = 0.6f
private const val EMPTY_SUBTITLE_ALPHA = 0.4f

/**
 * Pure Compose screen for Tempo's readable Connection activity history (#697).
 *
 * Adaptive layout: single-column scrollable list inside `SettingsPageScaffold` across compact,
 * medium, and expanded window size classes.
 */
@Composable
fun CloudActivityContent(
    uiState: CloudActivityContract.UiState,
    onEvent: (CloudActivityContract.UiEvent) -> Unit,
    onOpenRawLogs: () -> Unit,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
    val navPadding = WindowInsets.navigationBars.asPaddingValues()
    Box(modifier = modifier.fillMaxSize()) {
        CloudActivityListColumn(
            uiState = uiState,
            onEvent = onEvent,
            onOpenRawLogs = onOpenRawLogs,
            modifier = Modifier.fillMaxSize().padding(navPadding),
        )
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
private fun CloudActivityListColumn(
    uiState: CloudActivityContract.UiState,
    onEvent: (CloudActivityContract.UiEvent) -> Unit,
    onOpenRawLogs: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        if (uiState.snapshot.networkEntries.isEmpty()) {
            CloudActivityEmptyState(
                titleRes = R.string.cloud_activity_empty_title,
                subtitleRes = R.string.cloud_activity_empty_subtitle,
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag(CLOUD_ACTIVITY_EMPTY_TEST_TAG),
            )
        } else {
            LazyColumn(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                contentPadding = PaddingValues(16.dp),
            ) {
                item(key = "privacy_note") {
                    Text(
                        text = stringResource(R.string.cloud_activity_privacy_note),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 12.dp),
                    )
                }
                itemsIndexed(
                    items = uiState.snapshot.networkEntries,
                    key = { _, entry -> entry.id },
                ) { index, entry ->
                    CloudActivityEntryCard(
                        entry = entry,
                        expanded = uiState.expandedEntryId == entry.id,
                        position = CardGroupPosition.of(index, uiState.snapshot.networkEntries.size),
                        hasSeamAbove = index > 0,
                        onClick = { onEvent(CloudActivityContract.UiEvent.EntryClicked(entry.id)) },
                    )
                }
            }
        }
        CloudActivityRawLogFooter(onOpenRawLogs = onOpenRawLogs)
    }
}

@Composable
private fun CloudActivityRawLogFooter(onOpenRawLogs: () -> Unit) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
        SettingsSection(title = stringResource(R.string.cloud_activity_technical_section)) {
            item {
                SettingsItem(
                    icon = R.drawable.ic_code,
                    title = stringResource(R.string.cloud_activity_raw_button),
                    subtitle = stringResource(R.string.cloud_activity_raw_button_subtitle),
                    trailingIcon = R.drawable.ic_chevron_right,
                    onClick = onOpenRawLogs,
                    modifier = Modifier.testTag(CLOUD_ACTIVITY_RAW_BUTTON_TEST_TAG),
                )
            }
        }
    }
}

@Composable
private fun CloudActivityEntryCard(
    entry: CloudNetworkActivityEntry,
    expanded: Boolean,
    position: CardGroupPosition,
    hasSeamAbove: Boolean,
    onClick: () -> Unit,
) {
    val isError = entry.outcome != CloudRequestOutcome.SUCCESS
    val accentColor = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
    val statusText =
        entry.statusCode?.let { stringResource(R.string.cloud_activity_status_http, it) }
            ?: stringResource(R.string.cloud_activity_status_network_error)
    val shape = position.animatedShape(ACTIVITY_CARD_RADIUS)

    Card(
        shape = shape,
        border = null,
        colors =
            CardDefaults.cardColors(
                containerColor = glassCardColor(MaterialTheme.colorScheme.surfaceContainer),
            ),
        elevation = glassCardElevation(),
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(top = if (hasSeamAbove) ConnectedCardGap else 0.dp)
                .testTag("$CLOUD_ACTIVITY_CARD_PREFIX${entry.id}"),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onClick),
        ) {
            CloudActivityEntryHeader(
                entry = entry,
                expanded = expanded,
                accentColor = accentColor,
                statusText = statusText,
                isError = isError,
            )
            AnimatedVisibility(visible = expanded) {
                CloudActivityExpandedDetails(entry = entry)
            }
        }
    }
}

@Composable
private fun CloudActivityEntryHeader(
    entry: CloudNetworkActivityEntry,
    expanded: Boolean,
    accentColor: androidx.compose.ui.graphics.Color,
    statusText: String,
    isError: Boolean,
) {
    val directionIcon =
        if (entry.direction == CloudActivityDirection.OUTBOUND) {
            R.drawable.ic_file_upload
        } else {
            R.drawable.ic_file_download
        }
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = SettingsRowMinHeight)
                .padding(SettingsItemPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsIcon(
            icon = directionIcon,
            tint = accentColor,
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(entry.operation.labelRes()),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = "$statusText · ${entry.durationMs} ms · ${formatLastSeen(entry.timestamp)}",
                style = MaterialTheme.typography.bodySmall,
                color =
                    if (isError) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
            )
        }
        Icon(
            painter =
                painterResource(
                    id = if (expanded) R.drawable.ic_expand_less else R.drawable.ic_expand_more,
                ),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun CloudActivityExpandedDetails(entry: CloudNetworkActivityEntry) {
    Column(
        modifier = Modifier.padding(start = 72.dp, end = 16.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = "${entry.method} ${entry.sanitizedPath}",
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurface,
        )
        val sizeParts =
            buildList {
                entry.requestBytes?.let { add(stringResource(R.string.cloud_activity_req_bytes, it)) }
                entry.responseBytes?.let { add(stringResource(R.string.cloud_activity_res_bytes, it)) }
            }
        if (sizeParts.isNotEmpty()) {
            Text(
                text = sizeParts.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        entry.correlationId?.let { cid ->
            Text(
                text = stringResource(R.string.cloud_activity_correlation_id, cid),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        entry.errorSummary?.let { err ->
            Text(
                text = stringResource(R.string.cloud_activity_error_summary, err),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
internal fun CloudActivityEmptyState(
    @StringRes titleRes: Int,
    @StringRes subtitleRes: Int,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.padding(horizontal = 32.dp),
        contentAlignment =
            BiasAlignment(
                horizontalBias = 0f,
                verticalBias = TempoSpacing.CENTERED_CONTENT_VERTICAL_BIAS,
            ),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = stringResource(titleRes),
                style = MaterialTheme.typography.emptyStateTitle,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = EMPTY_TITLE_ALPHA),
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(subtitleRes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = EMPTY_SUBTITLE_ALPHA),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
internal fun ClearCloudActivityDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            DialogWindowGlass()
            Text(
                text = stringResource(R.string.cloud_activity_clear_dialog_title),
                style = MaterialTheme.typography.dialogTitle,
            )
        },
        text = {
            Text(
                text = stringResource(R.string.cloud_activity_clear_dialog_body),
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            DialogConfirmButton(
                label = stringResource(R.string.cloud_activity_clear_confirm),
                onClick = onConfirm,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
            )
        },
        dismissButton = {
            DialogCancelButton(
                label = stringResource(R.string.cloud_account_cancel),
                onClick = onDismiss,
            )
        },
    )
}

@StringRes
private fun CloudOperationType.labelRes(): Int =
    when (this) {
        CloudOperationType.CREATE_ACCOUNT -> R.string.cloud_activity_op_create_account
        CloudOperationType.FETCH_ACCOUNT_SUMMARY -> R.string.cloud_activity_op_fetch_summary
        CloudOperationType.DELETE_ACCOUNT -> R.string.cloud_activity_op_delete_account
        CloudOperationType.EXPORT_ACCOUNT_DATA -> R.string.cloud_activity_op_export_data
        CloudOperationType.LINK_GOOGLE_ACCOUNT -> R.string.cloud_activity_op_link_google
        CloudOperationType.SIGN_IN_GOOGLE -> R.string.cloud_activity_op_sign_in_google
        CloudOperationType.REFRESH_SESSION -> R.string.cloud_activity_op_refresh_session
        CloudOperationType.LIST_DEVICES -> R.string.cloud_activity_op_list_devices
        CloudOperationType.REVOKE_DEVICE -> R.string.cloud_activity_op_revoke_device
        CloudOperationType.SYNC_PULL -> R.string.cloud_activity_op_sync_pull
        CloudOperationType.SYNC_PUSH -> R.string.cloud_activity_op_sync_push
        CloudOperationType.OTHER -> R.string.cloud_activity_op_other
    }
