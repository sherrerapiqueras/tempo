package com.mandrecode.tempo.features.cloud.presentation

import androidx.annotation.StringRes
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.CloudRestoreState
import com.mandrecode.tempo.features.cloud.domain.model.TransferProtectionStatus
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/**
 * MVI contract for the opt-in Anonymous Cloud Account screen (#290, #291).
 */
object CloudAccountContract {
    data class UiState(
        val isLoading: Boolean = false,
        val isBusy: Boolean = false,
        val account: CloudAccount? = null,
        val devices: ImmutableList<CloudDevice> = persistentListOf(),
        val pendingRevokeDeviceId: String? = null,
        @param:StringRes val errorMessageRes: Int? = null,
        val isSessionExpired: Boolean = false,
        val transferProtectionStatus: TransferProtectionStatus = TransferProtectionStatus.UNAVAILABLE,
        val restoreState: CloudRestoreState = CloudRestoreState.Unknown,
    )

    sealed interface UiEvent {
        data object CreateAccountClicked : UiEvent

        data object RefreshDevicesClicked : UiEvent

        data class RevokeDeviceClicked(
            val deviceId: String,
        ) : UiEvent

        data object RevokeDeviceConfirmed : UiEvent

        data object RevokeDeviceDismissed : UiEvent

        data object DismissError : UiEvent

        data object OpenDriveRestoreClicked : UiEvent
    }

    sealed interface UiEffect {
        data class ShowMessage(
            @param:StringRes val messageRes: Int,
        ) : UiEffect

        data object NavigateToDriveBackup : UiEffect
    }
}
