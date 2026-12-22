package com.mandrecode.tempo.features.cloud.presentation

import androidx.annotation.StringRes
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/**
 * MVI contract for the opt-in Anonymous Cloud Account screen (#290).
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
    }

    sealed interface UiEffect {
        data class ShowMessage(
            @param:StringRes val messageRes: Int,
        ) : UiEffect
    }
}
