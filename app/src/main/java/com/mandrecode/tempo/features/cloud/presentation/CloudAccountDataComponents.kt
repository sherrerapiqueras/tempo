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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.ui.components.DialogCancelButton
import com.mandrecode.tempo.core.ui.components.DialogConfirmButton
import com.mandrecode.tempo.core.ui.glass.DialogWindowGlass
import com.mandrecode.tempo.core.ui.theme.dialogTitle
import com.mandrecode.tempo.features.settings.presentation.SettingsIcon
import com.mandrecode.tempo.features.settings.presentation.SettingsItemPadding
import com.mandrecode.tempo.features.settings.presentation.SettingsRowMinHeight
import com.mandrecode.tempo.features.settings.presentation.SettingsSection

internal const val CLOUD_ACCOUNT_EXPORT_BUTTON_TEST_TAG = "cloud_account_export_button"
internal const val CLOUD_ACCOUNT_SIGN_OUT_BUTTON_TEST_TAG = "cloud_account_sign_out_button"
internal const val CLOUD_ACCOUNT_DELETE_BUTTON_TEST_TAG = "cloud_account_delete_button"
internal const val CLOUD_ACCOUNT_DELETE_DIALOG_TEST_TAG = "cloud_account_delete_dialog"
internal const val CLOUD_ACCOUNT_DELETE_CONFIRM_BUTTON_TEST_TAG = "cloud_account_delete_confirm_button"
private const val DISABLED_ROW_ALPHA = 0.38f

@Composable
internal fun CloudAccountDataSection(
    isBusy: Boolean,
    isExportingData: Boolean,
    isSigningOut: Boolean,
    isDeletingAccount: Boolean,
    onExportClick: () -> Unit,
    onSignOutClick: () -> Unit,
    onDeleteClick: () -> Unit,
) {
    SettingsSection(title = stringResource(R.string.cloud_account_data_and_session_section_title)) {
        item {
            ExportCloudDataRow(
                enabled = !isBusy,
                isExporting = isExportingData,
                onClick = onExportClick,
            )
        }
        item {
            if (isSigningOut) {
                SigningOutRow()
            } else {
                SignOutRow(
                    enabled = !isBusy,
                    onClick = onSignOutClick,
                )
            }
        }
        item {
            if (isDeletingAccount) {
                DeletingAccountRow()
            } else {
                DeleteAccountRow(
                    enabled = !isBusy,
                    onClick = onDeleteClick,
                )
            }
        }
    }
}

@Composable
private fun ExportCloudDataRow(
    enabled: Boolean,
    isExporting: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = SettingsRowMinHeight)
                .clickable(enabled = enabled, onClick = onClick)
                .padding(SettingsItemPadding)
                .alpha(if (enabled || isExporting) 1f else DISABLED_ROW_ALPHA)
                .testTag(CLOUD_ACCOUNT_EXPORT_BUTTON_TEST_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsIcon(icon = R.drawable.ic_file_download)
        Spacer(modifier = Modifier.width(16.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(R.string.cloud_account_export_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.cloud_account_export_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (isExporting) {
            Spacer(modifier = Modifier.width(12.dp))
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
            )
        }
    }
}

@Composable
private fun SignOutRow(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = SettingsRowMinHeight)
                .clickable(enabled = enabled, onClick = onClick)
                .padding(SettingsItemPadding)
                .alpha(if (enabled) 1f else DISABLED_ROW_ALPHA)
                .testTag(CLOUD_ACCOUNT_SIGN_OUT_BUTTON_TEST_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsIcon(icon = R.drawable.ic_arrow_back)
        Spacer(modifier = Modifier.width(16.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(R.string.cloud_account_sign_out_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.cloud_account_sign_out_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SigningOutRow() {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = SettingsRowMinHeight)
                .padding(SettingsItemPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(40.dp),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
            )
        }
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = stringResource(R.string.cloud_account_signing_out),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun DeletingAccountRow() {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = SettingsRowMinHeight)
                .padding(SettingsItemPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(40.dp),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = stringResource(R.string.cloud_account_deleting),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun DeleteAccountRow(
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = SettingsRowMinHeight)
                .clickable(enabled = enabled, onClick = onClick)
                .padding(SettingsItemPadding)
                .alpha(if (enabled) 1f else DISABLED_ROW_ALPHA)
                .testTag(CLOUD_ACCOUNT_DELETE_BUTTON_TEST_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsIcon(
            icon = R.drawable.ic_delete_forever,
            tint = MaterialTheme.colorScheme.error,
        )
        Spacer(modifier = Modifier.width(16.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(R.string.cloud_account_delete_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.error,
            )
            Text(
                text = stringResource(R.string.cloud_account_delete_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun DeleteCloudAccountDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(CLOUD_ACCOUNT_DELETE_DIALOG_TEST_TAG),
        title = {
            DialogWindowGlass()
            Text(
                text = stringResource(R.string.cloud_account_delete_dialog_title),
                style = MaterialTheme.typography.dialogTitle,
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.cloud_account_delete_dialog_intro),
                    style = MaterialTheme.typography.bodyMedium,
                )
                CloudDisclosureBullet(text = stringResource(R.string.cloud_account_delete_disclosure_local))
                CloudDisclosureBullet(text = stringResource(R.string.cloud_account_delete_disclosure_sole_lists))
                CloudDisclosureBullet(text = stringResource(R.string.cloud_account_delete_disclosure_shared_lists))
                CloudDisclosureBullet(
                    text = stringResource(R.string.cloud_account_delete_disclosure_contributed_tasks),
                )
            }
        },
        confirmButton = {
            DialogConfirmButton(
                label = stringResource(R.string.cloud_account_delete_confirm),
                onClick = onConfirm,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                modifier = Modifier.testTag(CLOUD_ACCOUNT_DELETE_CONFIRM_BUTTON_TEST_TAG),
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

@Composable
internal fun CloudAccountDialogs(
    uiState: CloudAccountContract.UiState,
    onEvent: (CloudAccountContract.UiEvent) -> Unit,
) {
    if (uiState.pendingActivationAction != null) {
        CloudPreActivationDialog(
            onConfirm = { onEvent(CloudAccountContract.UiEvent.ActivationConfirmed) },
            onDismiss = { onEvent(CloudAccountContract.UiEvent.ActivationDismissed) },
            onPrivacyPolicyClick = { onEvent(CloudAccountContract.UiEvent.PrivacyPolicyClicked) },
        )
    }

    if (uiState.showMergeConfirmDialog) {
        MergeAccountsDialog(
            onConfirm = { onEvent(CloudAccountContract.UiEvent.MergeConfirmed) },
            onDismiss = { onEvent(CloudAccountContract.UiEvent.MergeDismissed) },
        )
    }

    if (uiState.showSignOutConfirmDialog) {
        SignOutCloudAccountDialog(
            isGoogleLinked = uiState.isGoogleLinked,
            onConfirm = { onEvent(CloudAccountContract.UiEvent.SignOutConfirmed) },
            onDismiss = { onEvent(CloudAccountContract.UiEvent.SignOutDismissed) },
        )
    }

    if (uiState.showDeleteConfirmDialog) {
        DeleteCloudAccountDialog(
            onConfirm = { onEvent(CloudAccountContract.UiEvent.DeleteAccountConfirmed) },
            onDismiss = { onEvent(CloudAccountContract.UiEvent.DeleteAccountDismissed) },
        )
    }
}

@Composable
internal fun RevokeDeviceDialog(
    deviceId: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val shortId = if (deviceId.length > SHORT_DEVICE_ID_LENGTH) deviceId.take(SHORT_DEVICE_ID_LENGTH) else deviceId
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
                text = stringResource(R.string.cloud_account_revoke_dialog_message, shortId),
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            DialogConfirmButton(
                label = stringResource(R.string.cloud_account_revoke_confirm),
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

private const val SHORT_DEVICE_ID_LENGTH = 8
