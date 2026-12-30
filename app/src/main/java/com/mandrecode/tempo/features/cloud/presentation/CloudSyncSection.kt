package com.mandrecode.tempo.features.cloud.presentation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mandrecode.tempo.R
import com.mandrecode.tempo.features.settings.presentation.SettingsIcon
import com.mandrecode.tempo.features.settings.presentation.SettingsItem
import com.mandrecode.tempo.features.settings.presentation.SettingsItemPadding
import com.mandrecode.tempo.features.settings.presentation.SettingsRowMinHeight
import com.mandrecode.tempo.features.settings.presentation.SettingsSection
import com.mandrecode.tempo.features.sync.domain.model.SyncStatus
import com.mandrecode.tempo.features.sync.domain.model.SyncStatusSnapshot

internal const val CLOUD_SYNC_STATUS_SECTION_TEST_TAG = "cloud_sync_status_section"
internal const val CLOUD_SYNC_STATUS_ROW_TEST_TAG = "cloud_sync_status_row"
internal const val CLOUD_SYNC_FAILURE_MESSAGE_TEST_TAG = "cloud_sync_failure_message"
internal const val CLOUD_SYNC_PENDING_COUNT_TEST_TAG = "cloud_sync_pending_count"
internal const val CLOUD_SYNC_NOW_BUTTON_TEST_TAG = "cloud_sync_now_button"
private const val DISABLED_ROW_ALPHA = 0.38f

@Composable
internal fun CloudSyncStatusSection(
    syncStatus: SyncStatusSnapshot,
    isServerConfigured: Boolean,
    isBusy: Boolean,
    onSyncNowClick: () -> Unit,
    onOpenActivity: () -> Unit = {},
) {
    val isSyncing = isServerConfigured && syncStatus.status == SyncStatus.SYNCING
    val canSyncNow = isServerConfigured && !isBusy && !isSyncing

    SettingsSection(
        title = stringResource(R.string.cloud_sync_section_title),
        modifier = Modifier.testTag(CLOUD_SYNC_STATUS_SECTION_TEST_TAG),
    ) {
        item {
            SyncHealthStatusRow(
                syncStatus = syncStatus,
                isServerConfigured = isServerConfigured,
            )
        }
        item {
            SyncNowActionRow(
                enabled = canSyncNow,
                isSyncing = isSyncing,
                onClick = onSyncNowClick,
            )
        }
        item {
            SettingsItem(
                icon = R.drawable.ic_history,
                title = stringResource(R.string.cloud_activity_title),
                subtitle = stringResource(R.string.cloud_activity_entry_subtitle),
                trailingIcon = R.drawable.ic_chevron_right,
                onClick = onOpenActivity,
                modifier = Modifier.testTag(CLOUD_ACCOUNT_ACTIVITY_ENTRY_TEST_TAG),
            )
        }
    }
}

@Composable
private fun SyncHealthStatusRow(
    syncStatus: SyncStatusSnapshot,
    isServerConfigured: Boolean,
) {
    val isFailed = isServerConfigured && syncStatus.status == SyncStatus.FAILED
    val titleRes =
        if (!isServerConfigured) {
            R.string.cloud_sync_status_unavailable
        } else {
            when (syncStatus.status) {
                SyncStatus.IDLE -> R.string.cloud_sync_status_idle
                SyncStatus.SYNCING -> R.string.cloud_sync_status_syncing
                SyncStatus.FAILED -> R.string.cloud_sync_status_failed
            }
        }
    val subtitleText =
        if (!isServerConfigured) {
            stringResource(R.string.cloud_sync_server_not_configured)
        } else {
            syncStatus.lastSuccessfulSyncAt?.let { instant ->
                stringResource(R.string.cloud_sync_last_synced, formatLastSeen(instant))
            } ?: stringResource(R.string.cloud_sync_never_synced)
        }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = SettingsRowMinHeight)
                .padding(SettingsItemPadding)
                .testTag(CLOUD_SYNC_STATUS_ROW_TEST_TAG),
        verticalAlignment = Alignment.Top,
    ) {
        SyncStatusLeadingIcon(status = syncStatus.status, isServerConfigured = isServerConfigured)
        Spacer(modifier = Modifier.width(16.dp))
        SyncHealthDetailsColumn(
            titleText = stringResource(titleRes),
            subtitleText = subtitleText,
            isFailed = isFailed,
            pendingChangeCount = if (isServerConfigured) syncStatus.pendingChangeCount else 0,
            lastFailureRes = if (isFailed) syncStatus.lastFailure.toActionableMessageRes() else null,
            modifier = Modifier.weight(1f),
        )
    }
}

@Suppress("LongParameterList")
@Composable
private fun SyncHealthDetailsColumn(
    titleText: String,
    subtitleText: String,
    isFailed: Boolean,
    pendingChangeCount: Int,
    lastFailureRes: Int?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = titleText,
            style = MaterialTheme.typography.titleMedium,
            color = if (isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = subtitleText,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (pendingChangeCount > 0) {
            Text(
                text =
                    pluralStringResource(
                        R.plurals.cloud_sync_pending_changes,
                        pendingChangeCount,
                        pendingChangeCount,
                    ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag(CLOUD_SYNC_PENDING_COUNT_TEST_TAG),
            )
        }
        if (lastFailureRes != null) {
            Text(
                text = stringResource(lastFailureRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag(CLOUD_SYNC_FAILURE_MESSAGE_TEST_TAG),
            )
        }
    }
}

@Composable
private fun SyncStatusLeadingIcon(
    status: SyncStatus,
    isServerConfigured: Boolean,
) {
    if (!isServerConfigured) {
        SettingsIcon(
            icon = R.drawable.ic_info,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    when (status) {
        SyncStatus.IDLE -> {
            SettingsIcon(
                icon = R.drawable.ic_check_circle,
                tint = MaterialTheme.colorScheme.primary,
            )
        }

        SyncStatus.SYNCING -> {
            Box(
                modifier = Modifier.size(40.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                )
            }
        }

        SyncStatus.FAILED -> {
            SettingsIcon(
                icon = R.drawable.ic_warning,
                tint = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun SyncNowActionRow(
    enabled: Boolean,
    isSyncing: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = SettingsRowMinHeight)
                .clickable(enabled = enabled, onClick = onClick)
                .alpha(if (enabled) 1f else DISABLED_ROW_ALPHA)
                .padding(SettingsItemPadding)
                .testTag(CLOUD_SYNC_NOW_BUTTON_TEST_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsIcon(icon = R.drawable.ic_sync)
        Spacer(modifier = Modifier.width(16.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text =
                    stringResource(
                        if (isSyncing) R.string.cloud_sync_now_syncing else R.string.cloud_sync_now_title,
                    ),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.cloud_sync_now_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
