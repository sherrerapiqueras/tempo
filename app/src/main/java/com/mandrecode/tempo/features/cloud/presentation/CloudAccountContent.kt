package com.mandrecode.tempo.features.cloud.presentation

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.ui.glass.DialogWindowGlass
import com.mandrecode.tempo.core.ui.theme.dialogTitle
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.CloudRestoreState
import com.mandrecode.tempo.features.settings.presentation.SettingsGroupScope
import com.mandrecode.tempo.features.settings.presentation.SettingsIcon
import com.mandrecode.tempo.features.settings.presentation.SettingsItem
import com.mandrecode.tempo.features.settings.presentation.SettingsItemPadding
import com.mandrecode.tempo.features.settings.presentation.SettingsRowMinHeight
import com.mandrecode.tempo.features.settings.presentation.SettingsSection
import com.mandrecode.tempo.features.settings.presentation.SettingsSectionContentPadding
import kotlin.time.Instant

internal const val CLOUD_ACCOUNT_ENTRY_TEST_TAG = "cloud_account_entry"
internal const val CLOUD_ACCOUNT_CREATE_BUTTON_TEST_TAG = "cloud_account_create_button"
internal const val CLOUD_ACCOUNT_SIGN_IN_GOOGLE_BUTTON_TEST_TAG = "cloud_account_sign_in_google_button"
internal const val CLOUD_ACCOUNT_DEVICES_LIST_TEST_TAG = "cloud_account_devices_list"
private const val SHORT_ID_LENGTH = 8

/**
 * Row shown on the main Settings page when `FeatureFlag.CLOUD_ACCOUNT` is enabled (#290).
 */
@Composable
internal fun CloudAccountSettingsSection(
    onOpenCloudAccount: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SettingsSection(
        title = stringResource(R.string.cloud_account_section_title),
        modifier = modifier,
    ) {
        item {
            SettingsItem(
                icon = R.drawable.ic_shield,
                title = stringResource(R.string.cloud_account_title),
                subtitle = stringResource(R.string.cloud_account_entry_disconnected),
                trailingIcon = R.drawable.ic_chevron_right,
                onClick = onOpenCloudAccount,
                modifier = Modifier.testTag(CLOUD_ACCOUNT_ENTRY_TEST_TAG),
            )
        }
    }
}

/**
 * Pure Compose layout for the Anonymous Cloud Account page (#290).
 *
 * Adaptive layout: single-column scrollable list rendered inside `SettingsPageScaffold`, which
 * applies the app's floating-rail clearance and content-width constraints across compact, medium,
 * and expanded window size classes.
 */
@Composable
fun CloudAccountContent(
    uiState: CloudAccountContract.UiState,
    onEvent: (CloudAccountContract.UiEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(WindowInsets.navigationBars.asPaddingValues())
                .padding(horizontal = 16.dp)
                .padding(top = 24.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        uiState.errorMessageRes?.let { errorRes ->
            CloudAccountErrorCard(
                message = stringResource(errorRes),
                onDismiss = { onEvent(CloudAccountContract.UiEvent.DismissError) },
            )
        }

        val restoreState = uiState.restoreState
        if (restoreState is CloudRestoreState.RestoredWithoutLocalData) {
            CloudRestoredWithoutLocalDataCard(
                driveBackupAvailable = restoreState.driveBackupAvailable,
                onOpenDriveRestore = { onEvent(CloudAccountContract.UiEvent.OpenDriveRestoreClicked) },
            )
        }

        val account = uiState.account
        if (account == null) {
            CloudAccountOptInCard(
                isBusy = uiState.isBusy,
                onCreateClick = { onEvent(CloudAccountContract.UiEvent.CreateAccountClicked) },
                onSignInWithGoogleClick = { onEvent(CloudAccountContract.UiEvent.SignInWithGoogleClicked) },
            )
        } else {
            CloudAccountDetailsSection(account = account)
            CloudAccountLinkingSection(
                isGoogleLinked = uiState.isGoogleLinked,
                localDisplayLabel = uiState.localDisplayLabel,
                isBusy = uiState.isBusy,
                onLinkGoogleClick = { onEvent(CloudAccountContract.UiEvent.LinkGoogleClicked) },
            )
            CloudTransferProtectionSection(status = uiState.transferProtectionStatus)
            CloudAccountDevicesSection(
                uiState = uiState,
                onEvent = onEvent,
            )
        }
    }

    if (uiState.showMergeConfirmDialog) {
        MergeAccountsDialog(
            onConfirm = { onEvent(CloudAccountContract.UiEvent.MergeConfirmed) },
            onDismiss = { onEvent(CloudAccountContract.UiEvent.MergeDismissed) },
        )
    }

    uiState.pendingRevokeDeviceId?.let { deviceId ->
        RevokeDeviceDialog(
            deviceId = deviceId,
            onConfirm = { onEvent(CloudAccountContract.UiEvent.RevokeDeviceConfirmed) },
            onDismiss = { onEvent(CloudAccountContract.UiEvent.RevokeDeviceDismissed) },
        )
    }
}

@Composable
private fun CloudAccountOptInCard(
    isBusy: Boolean,
    onCreateClick: () -> Unit,
    onSignInWithGoogleClick: () -> Unit,
) {
    SettingsSection(title = stringResource(R.string.cloud_account_title)) {
        item {
            Column(
                modifier = Modifier.fillMaxWidth().padding(SettingsSectionContentPadding),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = stringResource(R.string.cloud_account_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = onCreateClick,
                    enabled = !isBusy,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag(CLOUD_ACCOUNT_CREATE_BUTTON_TEST_TAG),
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.cloud_account_creating))
                    } else {
                        Text(stringResource(R.string.cloud_account_create_action))
                    }
                }
                Text(
                    text = stringResource(R.string.cloud_account_sign_in_google_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = onSignInWithGoogleClick,
                    enabled = !isBusy,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag(CLOUD_ACCOUNT_SIGN_IN_GOOGLE_BUTTON_TEST_TAG),
                ) {
                    Text(text = stringResource(R.string.cloud_account_sign_in_google_action))
                }
            }
        }
    }
}

@Composable
private fun CloudAccountDetailsSection(account: CloudAccount) {
    SettingsSection(title = stringResource(R.string.cloud_account_details_section)) {
        item {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = SettingsRowMinHeight)
                        .padding(SettingsItemPadding),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SettingsIcon(icon = R.drawable.ic_shield)
                Spacer(modifier = Modifier.width(16.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(R.string.cloud_account_id_label),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = account.accountId.shortenedId(),
                        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun CloudAccountDevicesSection(
    uiState: CloudAccountContract.UiState,
    onEvent: (CloudAccountContract.UiEvent) -> Unit,
) {
    SettingsSection(
        title = stringResource(R.string.cloud_account_devices_section),
        modifier = Modifier.testTag(CLOUD_ACCOUNT_DEVICES_LIST_TEST_TAG),
    ) {
        if (uiState.isLoading || uiState.isBusy) {
            item {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }
        if (uiState.devices.isEmpty() && !uiState.isLoading) {
            item {
                Text(
                    text = stringResource(R.string.cloud_account_no_devices),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(SettingsItemPadding),
                )
            }
        } else {
            deviceRows(devices = uiState.devices, isBusy = uiState.isBusy, onEvent = onEvent)
        }
        item {
            SettingsItem(
                icon = R.drawable.ic_sync,
                title = stringResource(R.string.cloud_account_refresh_devices),
                subtitle = stringResource(R.string.cloud_account_refresh_devices_description),
                onClick = { onEvent(CloudAccountContract.UiEvent.RefreshDevicesClicked) },
                enabled = !uiState.isLoading && !uiState.isBusy,
            )
        }
    }
}

private fun SettingsGroupScope.deviceRows(
    devices: List<CloudDevice>,
    isBusy: Boolean,
    onEvent: (CloudAccountContract.UiEvent) -> Unit,
) {
    devices.forEach { device ->
        item {
            CloudDeviceRow(
                device = device,
                enabled = !isBusy,
                onRevokeClick = { onEvent(CloudAccountContract.UiEvent.RevokeDeviceClicked(device.id)) },
            )
        }
    }
}

@Composable
private fun CloudDeviceRow(
    device: CloudDevice,
    enabled: Boolean,
    onRevokeClick: () -> Unit,
) {
    val label =
        if (device.isCurrent) {
            stringResource(R.string.cloud_account_device_current)
        } else {
            stringResource(R.string.cloud_account_device_other)
        }
    val shortId = device.id.shortenedId()
    val lastSeen = formatLastSeen(device.lastSeenAt)

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = SettingsRowMinHeight)
                .padding(SettingsItemPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsIcon(icon = if (device.isCurrent) R.drawable.ic_check_circle else R.drawable.ic_info)
        Spacer(modifier = Modifier.width(16.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = shortId,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.cloud_account_device_last_seen, lastSeen),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!device.isCurrent) {
            IconButton(
                onClick = onRevokeClick,
                enabled = enabled,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_delete_forever),
                    contentDescription = stringResource(R.string.cloud_account_device_revoke_description, shortId),
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun CloudAccountErrorCard(
    message: String,
    onDismiss: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                painter = painterResource(id = R.drawable.ic_warning),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDismiss) {
                Text(
                    text = stringResource(R.string.cloud_account_dismiss),
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
    }
}

@Composable
private fun RevokeDeviceDialog(
    deviceId: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            DialogWindowGlass()
            Text(
                text = stringResource(R.string.cloud_account_revoke_dialog_title),
                style = MaterialTheme.typography.dialogTitle,
            )
        },
        text = {
            Text(
                text = stringResource(R.string.cloud_account_revoke_dialog_message, deviceId.shortenedId()),
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = stringResource(R.string.cloud_account_revoke_confirm),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.cloud_account_cancel))
            }
        },
    )
}

@Composable
private fun formatLastSeen(instant: Instant): String {
    val millis = instant.toEpochMilliseconds()
    val now = System.currentTimeMillis()
    return if (now - millis < DateUtils.MINUTE_IN_MILLIS) {
        stringResource(R.string.drive_backup_just_now)
    } else {
        DateUtils.getRelativeTimeSpanString(millis, now, DateUtils.MINUTE_IN_MILLIS).toString()
    }
}

private fun String.shortenedId(): String = if (length > SHORT_ID_LENGTH) take(SHORT_ID_LENGTH) else this
