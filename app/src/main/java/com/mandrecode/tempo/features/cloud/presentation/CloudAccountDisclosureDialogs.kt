package com.mandrecode.tempo.features.cloud.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.ui.components.DialogCancelButton
import com.mandrecode.tempo.core.ui.components.DialogConfirmButton
import com.mandrecode.tempo.core.ui.glass.DialogWindowGlass
import com.mandrecode.tempo.core.ui.theme.dialogTitle

internal const val CLOUD_PRE_ACTIVATION_DIALOG_TEST_TAG = "cloud_pre_activation_dialog"
internal const val CLOUD_PRE_ACTIVATION_CONFIRM_BUTTON_TEST_TAG = "cloud_pre_activation_confirm_button"
internal const val CLOUD_PRE_ACTIVATION_PRIVACY_BUTTON_TEST_TAG = "cloud_pre_activation_privacy_button"
internal const val CLOUD_SIGN_OUT_DIALOG_TEST_TAG = "cloud_sign_out_dialog"
internal const val CLOUD_SIGN_OUT_CONFIRM_BUTTON_TEST_TAG = "cloud_sign_out_confirm_button"

@Composable
internal fun CloudPreActivationDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    onPrivacyPolicyClick: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(CLOUD_PRE_ACTIVATION_DIALOG_TEST_TAG),
        title = {
            DialogWindowGlass()
            Text(
                text = stringResource(R.string.cloud_pre_activation_title),
                style = MaterialTheme.typography.dialogTitle,
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.cloud_pre_activation_intro),
                    style = MaterialTheme.typography.bodyMedium,
                )
                CloudDisclosureBullet(text = stringResource(R.string.cloud_pre_activation_bullet_shared))
                CloudDisclosureBullet(text = stringResource(R.string.cloud_pre_activation_bullet_local))
                CloudDisclosureBullet(text = stringResource(R.string.cloud_pre_activation_bullet_encryption))
                TextButton(
                    onClick = onPrivacyPolicyClick,
                    modifier = Modifier.testTag(CLOUD_PRE_ACTIVATION_PRIVACY_BUTTON_TEST_TAG),
                ) {
                    Text(text = stringResource(R.string.cloud_pre_activation_privacy_policy))
                }
            }
        },
        confirmButton = {
            DialogConfirmButton(
                label = stringResource(R.string.cloud_pre_activation_confirm),
                onClick = onConfirm,
                modifier = Modifier.testTag(CLOUD_PRE_ACTIVATION_CONFIRM_BUTTON_TEST_TAG),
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
internal fun SignOutCloudAccountDialog(
    isGoogleLinked: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(CLOUD_SIGN_OUT_DIALOG_TEST_TAG),
        title = {
            DialogWindowGlass()
            Text(
                text = stringResource(R.string.cloud_account_sign_out_dialog_title),
                style = MaterialTheme.typography.dialogTitle,
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.cloud_account_sign_out_dialog_intro),
                    style = MaterialTheme.typography.bodyMedium,
                )
                CloudDisclosureBullet(text = stringResource(R.string.cloud_account_sign_out_disclosure_local))
                CloudDisclosureBullet(text = stringResource(R.string.cloud_account_sign_out_disclosure_sync_stops))
                CloudDisclosureBullet(text = stringResource(R.string.cloud_account_sign_out_disclosure_server_kept))
                if (!isGoogleLinked) {
                    CloudDisclosureBullet(
                        text = stringResource(R.string.cloud_account_sign_out_disclosure_anonymous_warning),
                        isCaution = true,
                    )
                }
            }
        },
        confirmButton = {
            DialogConfirmButton(
                label = stringResource(R.string.cloud_account_sign_out_confirm),
                onClick = onConfirm,
                modifier = Modifier.testTag(CLOUD_SIGN_OUT_CONFIRM_BUTTON_TEST_TAG),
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
internal fun CloudDisclosureBullet(
    text: String,
    isCaution: Boolean = false,
) {
    val contentColor =
        if (isCaution) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = "•",
            style = MaterialTheme.typography.bodyMedium,
            color = contentColor,
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = contentColor,
        )
    }
}
