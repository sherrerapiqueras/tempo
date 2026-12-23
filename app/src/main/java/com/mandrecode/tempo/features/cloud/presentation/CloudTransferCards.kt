package com.mandrecode.tempo.features.cloud.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mandrecode.tempo.R
import com.mandrecode.tempo.features.cloud.domain.model.TransferProtectionStatus
import com.mandrecode.tempo.features.settings.presentation.SettingsIcon
import com.mandrecode.tempo.features.settings.presentation.SettingsItemPadding
import com.mandrecode.tempo.features.settings.presentation.SettingsRowMinHeight
import com.mandrecode.tempo.features.settings.presentation.SettingsSection

internal const val CLOUD_RESTORE_BANNER_TEST_TAG = "cloud_restore_banner"
internal const val CLOUD_TRANSFER_STATUS_TEST_TAG = "cloud_transfer_status"

@Composable
internal fun CloudRestoredWithoutLocalDataCard(
    driveBackupAvailable: Boolean,
    onOpenDriveRestore: () -> Unit,
) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.fillMaxWidth().testTag(CLOUD_RESTORE_BANNER_TEST_TAG),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_info),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(R.string.cloud_restore_banner_title),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            Text(
                text = stringResource(R.string.cloud_restore_banner_message),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (driveBackupAvailable) {
                TextButton(onClick = onOpenDriveRestore) {
                    Text(
                        text = stringResource(R.string.cloud_restore_banner_drive_action),
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        }
    }
}

@Composable
internal fun CloudTransferProtectionSection(status: TransferProtectionStatus) {
    val iconRes =
        when (status) {
            TransferProtectionStatus.E2EE_CLOUD_AVAILABLE -> R.drawable.ic_shield

            TransferProtectionStatus.LOCAL_ONLY_NO_DEVICE_LOCK,
            TransferProtectionStatus.UNAVAILABLE,
            -> R.drawable.ic_warning
        }
    val titleRes =
        when (status) {
            TransferProtectionStatus.E2EE_CLOUD_AVAILABLE -> R.string.cloud_transfer_status_e2ee_title
            TransferProtectionStatus.LOCAL_ONLY_NO_DEVICE_LOCK -> R.string.cloud_transfer_status_no_lock_title
            TransferProtectionStatus.UNAVAILABLE -> R.string.cloud_transfer_status_unavailable_title
        }
    val descriptionRes =
        when (status) {
            TransferProtectionStatus.E2EE_CLOUD_AVAILABLE -> R.string.cloud_transfer_status_e2ee_description
            TransferProtectionStatus.LOCAL_ONLY_NO_DEVICE_LOCK -> R.string.cloud_transfer_status_no_lock_description
            TransferProtectionStatus.UNAVAILABLE -> R.string.cloud_transfer_status_unavailable_description
        }

    SettingsSection(
        title = stringResource(R.string.cloud_transfer_section_title),
        modifier = Modifier.testTag(CLOUD_TRANSFER_STATUS_TEST_TAG),
    ) {
        item {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = SettingsRowMinHeight)
                        .padding(SettingsItemPadding),
                verticalAlignment = Alignment.Top,
            ) {
                SettingsIcon(icon = iconRes)
                Spacer(modifier = Modifier.width(16.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stringResource(titleRes),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(descriptionRes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
