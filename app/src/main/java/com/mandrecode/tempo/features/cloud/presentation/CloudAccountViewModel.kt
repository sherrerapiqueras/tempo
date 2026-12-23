package com.mandrecode.tempo.features.cloud.presentation

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mandrecode.tempo.R
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.usecase.CreateAnonymousAccountUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ListCloudDevicesUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveCloudAccountUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveCloudRestoreStateUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveTransferProtectionStatusUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.RefreshTransferProtectionStatusUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.RevokeCloudDeviceUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Thin MVI ViewModel for the Anonymous Cloud Account screen (#290, #291).
 *
 * Strictly local-first: when no account exists locally, initialization performs zero network calls.
 */
@HiltViewModel
class CloudAccountViewModel
    @Inject
    constructor(
        observeCloudAccount: ObserveCloudAccountUseCase,
        private val createAnonymousAccount: CreateAnonymousAccountUseCase,
        private val listCloudDevices: ListCloudDevicesUseCase,
        private val revokeCloudDevice: RevokeCloudDeviceUseCase,
        observeCloudRestoreState: ObserveCloudRestoreStateUseCase,
        observeTransferProtectionStatus: ObserveTransferProtectionStatusUseCase,
        private val refreshTransferProtectionStatus: RefreshTransferProtectionStatusUseCase,
    ) : ViewModel() {
        private val _uiState =
            MutableStateFlow(
                CloudAccountContract.UiState(
                    account = observeCloudAccount().value,
                    transferProtectionStatus = observeTransferProtectionStatus().value,
                    restoreState = observeCloudRestoreState().value,
                ),
            )
        val uiState: StateFlow<CloudAccountContract.UiState> = _uiState.asStateFlow()

        private val _uiEffect = Channel<CloudAccountContract.UiEffect>(Channel.BUFFERED)
        val uiEffect = _uiEffect.receiveAsFlow()

        init {
            viewModelScope.launch {
                observeCloudAccount().collect { account ->
                    _uiState.update { state ->
                        if (account == null) {
                            state.copy(account = null, devices = persistentListOf(), pendingRevokeDeviceId = null)
                        } else {
                            state.copy(account = account)
                        }
                    }
                }
            }
            viewModelScope.launch {
                observeTransferProtectionStatus().collect { status ->
                    _uiState.update { it.copy(transferProtectionStatus = status) }
                }
            }
            viewModelScope.launch {
                observeCloudRestoreState().collect { restoreState ->
                    _uiState.update { it.copy(restoreState = restoreState) }
                }
            }
            viewModelScope.launch {
                refreshTransferProtectionStatus()
            }
            if (observeCloudAccount().value != null) {
                loadDevices()
            }
        }

        fun onEvent(event: CloudAccountContract.UiEvent) {
            when (event) {
                CloudAccountContract.UiEvent.CreateAccountClicked -> {
                    createAccount()
                }

                CloudAccountContract.UiEvent.RefreshDevicesClicked -> {
                    loadDevices()
                }

                is CloudAccountContract.UiEvent.RevokeDeviceClicked -> {
                    requestRevoke(event.deviceId)
                }

                CloudAccountContract.UiEvent.RevokeDeviceConfirmed -> {
                    confirmRevoke()
                }

                CloudAccountContract.UiEvent.RevokeDeviceDismissed -> {
                    clearPendingRevoke()
                }

                CloudAccountContract.UiEvent.DismissError -> {
                    _uiState.update { it.copy(errorMessageRes = null) }
                }

                CloudAccountContract.UiEvent.OpenDriveRestoreClicked -> {
                    _uiEffect.trySend(CloudAccountContract.UiEffect.NavigateToDriveBackup)
                }
            }
        }

        private fun createAccount() {
            if (_uiState.value.isBusy) return
            viewModelScope.launch {
                _uiState.update { it.copy(isBusy = true, errorMessageRes = null, isSessionExpired = false) }
                when (val result = createAnonymousAccount()) {
                    is CloudResult.Success -> {
                        _uiState.update { it.copy(account = result.data, isBusy = false) }
                        _uiEffect.trySend(
                            CloudAccountContract.UiEffect.ShowMessage(R.string.cloud_account_created_success),
                        )
                        loadDevices()
                    }

                    is CloudResult.Failure -> {
                        applyError(result.error)
                    }
                }
            }
        }

        private fun loadDevices() {
            if (_uiState.value.account == null) return
            viewModelScope.launch {
                _uiState.update { it.copy(isLoading = true, errorMessageRes = null) }
                when (val result = listCloudDevices()) {
                    is CloudResult.Success -> {
                        _uiState.update {
                            it.copy(
                                isLoading = false,
                                devices = result.data.toImmutableList(),
                                isSessionExpired = false,
                            )
                        }
                    }

                    is CloudResult.Failure -> {
                        applyError(result.error)
                    }
                }
            }
        }

        private fun requestRevoke(deviceId: String) {
            val device = _uiState.value.devices.find { it.id == deviceId } ?: return
            if (device.isCurrent) return
            _uiState.update { it.copy(pendingRevokeDeviceId = deviceId) }
        }

        private fun confirmRevoke() {
            val deviceId = _uiState.value.pendingRevokeDeviceId ?: return
            clearPendingRevoke()
            viewModelScope.launch {
                _uiState.update { it.copy(isBusy = true, errorMessageRes = null) }
                when (val result = revokeCloudDevice(deviceId)) {
                    is CloudResult.Success -> {
                        _uiState.update { state ->
                            state.copy(
                                isBusy = false,
                                devices = state.devices.filterNot { it.id == deviceId }.toImmutableList(),
                            )
                        }
                        _uiEffect.trySend(
                            CloudAccountContract.UiEffect.ShowMessage(R.string.cloud_account_revoke_success),
                        )
                    }

                    is CloudResult.Failure -> {
                        applyError(result.error)
                    }
                }
            }
        }

        private fun clearPendingRevoke() {
            _uiState.update { it.copy(pendingRevokeDeviceId = null) }
        }

        private fun applyError(error: CloudError) {
            val isExpired = error == CloudError.SessionRevoked
            _uiState.update {
                it.copy(
                    isLoading = false,
                    isBusy = false,
                    errorMessageRes = error.toMessageRes(),
                    isSessionExpired = isExpired,
                    devices = if (isExpired) persistentListOf() else it.devices,
                )
            }
        }

        @StringRes
        private fun CloudError.toMessageRes(): Int =
            when (this) {
                CloudError.Disabled -> R.string.cloud_account_error_disabled
                CloudError.NotSignedIn, CloudError.SessionRevoked -> R.string.cloud_account_session_expired
                CloudError.DeviceNotFound -> R.string.cloud_account_error_not_found
                CloudError.InvalidRequest -> R.string.cloud_account_error_unexpected
                is CloudError.RateLimited -> R.string.cloud_account_error_rate_limited
                is CloudError.ServerError -> R.string.cloud_account_error_unexpected
                CloudError.NetworkError -> R.string.cloud_account_error_network
            }
    }
