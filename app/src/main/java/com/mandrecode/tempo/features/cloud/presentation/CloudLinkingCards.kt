package com.mandrecode.tempo.features.cloud.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.ui.glass.DialogWindowGlass
import com.mandrecode.tempo.core.ui.theme.dialogTitle
import com.mandrecode.tempo.features.settings.presentation.SettingsIcon
import com.mandrecode.tempo.features.settings.presentation.SettingsItemPadding
import com.mandrecode.tempo.features.settings.presentation.SettingsRowMinHeight
import com.mandrecode.tempo.features.settings.presentation.SettingsSection
import com.mandrecode.tempo.features.settings.presentation.SettingsSectionContentPadding

internal const val CLOUD_ACCOUNT_LINK_GOOGLE_BUTTON_TEST_TAG = "cloud_account_link_google_button"
internal const val CLOUD_ACCOUNT_LINKED_GOOGLE_ROW_TEST_TAG = "cloud_account_linked_google_row"
internal const val CLOUD_ACCOUNT_MERGE_DIALOG_TEST_TAG = "cloud_account_merge_dialog"

@Composable
internal fun CloudAccountLinkingSection(
    isGoogleLinked: Boolean,
    localDisplayLabel: String?,
    isBusy: Boolean,
    onLinkGoogleClick: () -> Unit,
) {
    SettingsSection(title = stringResource(R.string.cloud_account_linking_section_title)) {
        item {
            if (isGoogleLinked) {
                GoogleLinkedStatusRow(localDisplayLabel = localDisplayLabel)
            } else {
                GoogleLinkActionContent(
                    isBusy = isBusy,
                    onLinkGoogleClick = onLinkGoogleClick,
                )
            }
        }
    }
}

@Composable
private fun GoogleLinkedStatusRow(localDisplayLabel: String?) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = SettingsRowMinHeight)
                .padding(SettingsItemPadding)
                .testTag(CLOUD_ACCOUNT_LINKED_GOOGLE_ROW_TEST_TAG),
        verticalAlignment = Alignment.Top,
    ) {
        SettingsIcon(icon = R.drawable.ic_check_circle)
        Spacer(modifier = Modifier.width(16.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(R.string.cloud_account_linked_google_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (!localDisplayLabel.isNullOrBlank()) {
                Text(
                    text = stringResource(R.string.cloud_account_linked_google_local_label, localDisplayLabel),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = stringResource(R.string.cloud_account_linked_google_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun GoogleLinkActionContent(
    isBusy: Boolean,
    onLinkGoogleClick: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(SettingsSectionContentPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.Top,
        ) {
            SettingsIcon(icon = R.drawable.ic_shield)
            Spacer(modifier = Modifier.width(16.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.cloud_account_link_google_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(R.string.cloud_account_link_google_description),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        OutlinedButton(
            onClick = onLinkGoogleClick,
            enabled = !isBusy,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag(CLOUD_ACCOUNT_LINK_GOOGLE_BUTTON_TEST_TAG),
        ) {
            Text(text = stringResource(R.string.cloud_account_link_google_action))
        }
    }
}

@Composable
internal fun MergeAccountsDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(CLOUD_ACCOUNT_MERGE_DIALOG_TEST_TAG),
        title = {
            DialogWindowGlass()
            Text(
                text = stringResource(R.string.cloud_account_merge_dialog_title),
                style = MaterialTheme.typography.dialogTitle,
            )
        },
        text = {
            Text(
                text = stringResource(R.string.cloud_account_merge_dialog_message),
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(text = stringResource(R.string.cloud_account_merge_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.cloud_account_cancel))
            }
        },
    )
}
