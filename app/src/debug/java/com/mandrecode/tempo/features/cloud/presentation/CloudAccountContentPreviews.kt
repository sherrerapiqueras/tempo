package com.mandrecode.tempo.features.cloud.presentation

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.ui.theme.TempoTheme
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.CloudRestoreState
import com.mandrecode.tempo.features.cloud.domain.model.IdentityProvider
import com.mandrecode.tempo.features.cloud.domain.model.TransferProtectionStatus
import com.mandrecode.tempo.features.settings.domain.model.SettingsCloudSummary
import com.mandrecode.tempo.features.settings.presentation.SettingsSection
import com.mandrecode.tempo.features.sync.domain.model.SyncFailureInfo
import com.mandrecode.tempo.features.sync.domain.model.SyncFailureKind
import com.mandrecode.tempo.features.sync.domain.model.SyncStatus
import com.mandrecode.tempo.features.sync.domain.model.SyncStatusSnapshot
import kotlinx.collections.immutable.persistentListOf
import kotlin.time.Instant

private class CloudAccountUiStateProvider : PreviewParameterProvider<CloudAccountContract.UiState> {
    private val sampleAccount =
        CloudAccount(
            accountId = "11111111-2222-3333-4444-555555555555",
            deviceId = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
        )
    private val sampleTime = Instant.parse("2026-12-22T20:00:00Z")

    override val values: Sequence<CloudAccountContract.UiState> =
        sequenceOf(
            CloudAccountContract.UiState(),
            CloudAccountContract.UiState(
                pendingActivationAction = PendingActivationAction.CREATE_ANONYMOUS,
            ),
            CloudAccountContract.UiState(
                account = sampleAccount,
                syncStatus = SyncStatusSnapshot(status = SyncStatus.IDLE, lastSuccessfulSyncAt = sampleTime),
                transferProtectionStatus = TransferProtectionStatus.E2EE_CLOUD_AVAILABLE,
                devices =
                    persistentListOf(
                        CloudDevice(
                            id = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
                            createdAt = sampleTime,
                            lastSeenAt = sampleTime,
                            isCurrent = true,
                        ),
                        CloudDevice(
                            id = "99999999-8888-7777-6666-555555555555",
                            createdAt = sampleTime,
                            lastSeenAt = sampleTime,
                            isCurrent = false,
                        ),
                    ),
            ),
            CloudAccountContract.UiState(
                account = sampleAccount,
                syncStatus =
                    SyncStatusSnapshot(
                        status = SyncStatus.SYNCING,
                        lastSuccessfulSyncAt = sampleTime,
                        pendingChangeCount = 3,
                    ),
            ),
            CloudAccountContract.UiState(
                account = sampleAccount,
                syncStatus =
                    SyncStatusSnapshot(
                        status = SyncStatus.FAILED,
                        lastSuccessfulSyncAt = sampleTime,
                        pendingChangeCount = 2,
                        lastFailure = SyncFailureInfo(SyncFailureKind.NETWORK),
                    ),
            ),
            CloudAccountContract.UiState(
                account = sampleAccount,
                syncStatus = SyncStatusSnapshot(status = SyncStatus.IDLE),
                isServerConfigured = false,
            ),
            CloudAccountContract.UiState(
                account = sampleAccount,
                transferProtectionStatus = TransferProtectionStatus.LOCAL_ONLY_NO_DEVICE_LOCK,
                restoreState =
                    CloudRestoreState.RestoredWithoutLocalData(
                        account = sampleAccount,
                    ),
            ),
            CloudAccountContract.UiState(
                account = sampleAccount.copy(localDisplayLabel = "Sergio"),
                linkedProviders = persistentListOf(IdentityProvider.GOOGLE),
                syncStatus = SyncStatusSnapshot(status = SyncStatus.IDLE, lastSuccessfulSyncAt = sampleTime),
                transferProtectionStatus = TransferProtectionStatus.E2EE_CLOUD_AVAILABLE,
                devices =
                    persistentListOf(
                        CloudDevice(
                            id = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
                            createdAt = sampleTime,
                            lastSeenAt = sampleTime,
                            isCurrent = true,
                        ),
                    ),
            ),
            CloudAccountContract.UiState(
                account = sampleAccount,
                showSignOutConfirmDialog = true,
            ),
            CloudAccountContract.UiState(
                account = sampleAccount.copy(localDisplayLabel = "Sergio"),
                linkedProviders = persistentListOf(IdentityProvider.GOOGLE),
                showSignOutConfirmDialog = true,
            ),
            CloudAccountContract.UiState(
                account = sampleAccount,
                showMergeConfirmDialog = true,
            ),
            CloudAccountContract.UiState(
                account = sampleAccount,
                showDeleteConfirmDialog = true,
            ),
            CloudAccountContract.UiState(
                account = sampleAccount,
                isBusy = true,
                isDeletingAccount = true,
            ),
            CloudAccountContract.UiState(
                errorMessageRes = R.string.cloud_account_error_network,
            ),
        )
}

@Preview(name = "Light Mode", device = "id:pixel_9", showBackground = true)
@Preview(
    name = "Dark Mode",
    device = "id:pixel_9",
    showBackground = true,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun CloudAccountContentPreview(
    @PreviewParameter(CloudAccountUiStateProvider::class) uiState: CloudAccountContract.UiState,
) {
    TempoTheme {
        CloudAccountContent(
            uiState = uiState,
            onEvent = {},
        )
    }
}

@Preview(name = "Settings Entry - Light", showBackground = true)
@Preview(name = "Settings Entry - Dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun CloudAccountSettingsSectionPreview() {
    val sampleTime = Instant.parse("2026-12-22T20:00:00Z")
    TempoTheme {
        SettingsSection(title = stringResource(R.string.settings_accounts_and_sync)) {
            cloudAccountEntry(cloudSummary = SettingsCloudSummary.Inactive, onOpenCloudAccount = {})
            cloudAccountEntry(cloudSummary = SettingsCloudSummary.Active(sampleTime), onOpenCloudAccount = {})
            cloudAccountEntry(cloudSummary = SettingsCloudSummary.Syncing(sampleTime), onOpenCloudAccount = {})
            cloudAccountEntry(cloudSummary = SettingsCloudSummary.Failed(sampleTime), onOpenCloudAccount = {})
        }
    }
}

@Preview(name = "Connected Devices - Light", device = "id:pixel_9", showBackground = true)
@Preview(
    name = "Connected Devices - Dark",
    device = "id:pixel_9",
    showBackground = true,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun CloudDevicesContentPreview() {
    val sampleTime = Instant.parse("2026-12-22T20:00:00Z")
    TempoTheme {
        CloudDevicesContent(
            uiState =
                CloudAccountContract.UiState(
                    account =
                        CloudAccount(
                            accountId = "11111111-2222-3333-4444-555555555555",
                            deviceId = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
                        ),
                    devices =
                        persistentListOf(
                            CloudDevice(
                                id = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
                                createdAt = sampleTime,
                                lastSeenAt = sampleTime,
                                isCurrent = true,
                            ),
                            CloudDevice(
                                id = "99999999-8888-7777-6666-555555555555",
                                createdAt = sampleTime,
                                lastSeenAt = sampleTime,
                                isCurrent = false,
                            ),
                        ),
                ),
            onEvent = {},
        )
    }
}

@Preview(name = "Connected Devices Empty - Light", device = "id:pixel_9", showBackground = true)
@Preview(
    name = "Connected Devices Empty - Dark",
    device = "id:pixel_9",
    showBackground = true,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun CloudDevicesEmptyPreview() {
    TempoTheme {
        CloudDevicesContent(
            uiState =
                CloudAccountContract.UiState(
                    account =
                        CloudAccount(
                            accountId = "11111111-2222-3333-4444-555555555555",
                            deviceId = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
                        ),
                ),
            onEvent = {},
        )
    }
}

@Preview(name = "Connected Devices Offline Cached - Light", device = "id:pixel_9", showBackground = true)
@Preview(
    name = "Connected Devices Offline Cached - Dark",
    device = "id:pixel_9",
    showBackground = true,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun CloudDevicesOfflineCachedPreview() {
    val sampleTime = Instant.parse("2026-12-22T20:00:00Z")
    TempoTheme {
        CloudDevicesContent(
            uiState =
                CloudAccountContract.UiState(
                    account =
                        CloudAccount(
                            accountId = "11111111-2222-3333-4444-555555555555",
                            deviceId = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
                        ),
                    devices =
                        persistentListOf(
                            CloudDevice(
                                id = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
                                createdAt = sampleTime,
                                lastSeenAt = sampleTime,
                                isCurrent = true,
                            ),
                        ),
                    devicesUpdatedAt = sampleTime,
                    isDevicesRefreshOffline = true,
                ),
            onEvent = {},
        )
    }
}
