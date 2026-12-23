package com.mandrecode.tempo.features.cloud.presentation

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mandrecode.tempo.R
import com.mandrecode.tempo.features.cloud.domain.model.AccountLinkResult
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.model.GoogleIdTokenCredential
import com.mandrecode.tempo.features.cloud.domain.model.GoogleSignInPurpose
import com.mandrecode.tempo.features.cloud.domain.model.GoogleSignInResult
import com.mandrecode.tempo.features.cloud.domain.model.LinkOutcome
import com.mandrecode.tempo.features.cloud.domain.usecase.CreateAnonymousAccountUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.GetCloudAccountSummaryUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.LinkGoogleAccountUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ListCloudDevicesUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveCloudAccountUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveCloudRestoreStateUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveTransferProtectionStatusUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.RefreshTransferProtectionStatusUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.RevokeCloudDeviceUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.SignInWithGoogleUseCase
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
 * Thin MVI ViewModel for the Anonymous Cloud Account screen (#290, #291, #292).
 *
 * Strictly local-first: when no account exists locally, initialization performs zero network calls.
 * Any in-flight Google ID token awaiting merge confirmation is kept strictly in memory here (never
 * inside [CloudAccountContract.UiState]) and cleared on confirm, dismiss, or [onCleared].
 */
@HiltViewModel
class CloudAccountViewModel
    @Inject
    constructor(
        observeCloudAccount: ObserveCloudAccountUseCase,
        private val createAnonymousAccount: CreateAnonymousAccountUseCase,
        private val getCloudAccountSummary: GetCloudAccountSummaryUseCase,
        private val linkGoogleAccount: LinkGoogleAccountUseCase,
        private val signInWithGoogle: SignInWithGoogleUseCase,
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

        private var pendingMergeCredential: GoogleIdTokenCredential? = null

        init {
            viewModelScope.launch {
                observeCloudAccount().collect { account ->
                    _uiState.update { state ->
                        if (account == null) {
                            pendingMergeCredential = null
                            state.copy(
                                account = null,
                                linkedProviders = persistentListOf(),
                                devices = persistentListOf(),
                                pendingRevokeDeviceId = null,
                                showMergeConfirmDialog = false,
                            )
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
            viewModelScope.launch { refreshTransferProtectionStatus() }
            if (observeCloudAccount().value != null) {
                refreshAccountState()
            }
        }

        override fun onCleared() {
            pendingMergeCredential = null
            super.onCleared()
        }

        fun onEvent(event: CloudAccountContract.UiEvent) {
            when (event) {
                CloudAccountContract.UiEvent.CreateAccountClicked -> {
                    createAccount()
                }

                CloudAccountContract.UiEvent.LinkGoogleClicked,
                CloudAccountContract.UiEvent.SignInWithGoogleClicked,
                is CloudAccountContract.UiEvent.GoogleCredentialReceived,
                is CloudAccountContract.UiEvent.GoogleSignInFailed,
                CloudAccountContract.UiEvent.MergeConfirmed,
                CloudAccountContract.UiEvent.MergeDismissed,
                -> {
                    handleIdentityEvent(event)
                }

                CloudAccountContract.UiEvent.RefreshDevicesClicked -> {
                    refreshAccountState()
                }

                is CloudAccountContract.UiEvent.RevokeDeviceClicked -> {
                    val device = _uiState.value.devices.find { it.id == event.deviceId }
                    if (device != null && !device.isCurrent) {
                        _uiState.update { it.copy(pendingRevokeDeviceId = event.deviceId) }
                    }
                }

                CloudAccountContract.UiEvent.RevokeDeviceConfirmed -> {
                    confirmRevoke()
                }

                CloudAccountContract.UiEvent.RevokeDeviceDismissed -> {
                    _uiState.update { it.copy(pendingRevokeDeviceId = null) }
                }

                CloudAccountContract.UiEvent.DismissError -> {
                    _uiState.update { it.copy(errorMessageRes = null) }
                }

                CloudAccountContract.UiEvent.OpenDriveRestoreClicked -> {
                    _uiEffect.trySend(CloudAccountContract.UiEffect.NavigateToDriveBackup)
                }
            }
        }

        private fun handleIdentityEvent(event: CloudAccountContract.UiEvent) {
            when (event) {
                CloudAccountContract.UiEvent.LinkGoogleClicked -> {
                    pendingMergeCredential = null
                    _uiState.update { it.copy(showMergeConfirmDialog = false) }
                    requestGoogleCredential(GoogleSignInPurpose.LINK)
                }

                CloudAccountContract.UiEvent.SignInWithGoogleClicked -> {
                    pendingMergeCredential = null
                    _uiState.update { it.copy(showMergeConfirmDialog = false) }
                    requestGoogleCredential(GoogleSignInPurpose.SIGN_IN)
                }

                is CloudAccountContract.UiEvent.GoogleCredentialReceived -> {
                    pendingMergeCredential = null
                    _uiState.update { it.copy(showMergeConfirmDialog = false) }
                    if (event.purpose == GoogleSignInPurpose.LINK) {
                        performLink(event.credential, confirmMerge = false)
                    } else {
                        performSignIn(event.credential)
                    }
                }

                is CloudAccountContract.UiEvent.GoogleSignInFailed -> {
                    pendingMergeCredential = null
                    if (event.result == GoogleSignInResult.Cancelled) {
                        _uiState.update { it.copy(isBusy = false, showMergeConfirmDialog = false) }
                    } else {
                        _uiState.update { it.copy(showMergeConfirmDialog = false) }
                        applyError(event.result.toCloudError())
                    }
                }

                CloudAccountContract.UiEvent.MergeConfirmed -> {
                    val credential = pendingMergeCredential
                    pendingMergeCredential = null
                    if (credential == null) {
                        _uiState.update { it.copy(showMergeConfirmDialog = false, isBusy = false) }
                    } else {
                        _uiState.update { it.copy(showMergeConfirmDialog = false) }
                        performLink(credential = credential, confirmMerge = true)
                    }
                }

                CloudAccountContract.UiEvent.MergeDismissed -> {
                    pendingMergeCredential = null
                    _uiState.update { it.copy(showMergeConfirmDialog = false, isBusy = false) }
                }

                else -> {
                    Unit
                }
            }
        }

        private fun requestGoogleCredential(purpose: GoogleSignInPurpose) {
            if (_uiState.value.isBusy) return
            _uiState.update { it.copy(isBusy = true, errorMessageRes = null) }
            _uiEffect.trySend(CloudAccountContract.UiEffect.RequestGoogleIdToken(purpose))
        }

        private fun performLink(
            credential: GoogleIdTokenCredential,
            confirmMerge: Boolean,
        ) {
            viewModelScope.launch {
                _uiState.update { it.copy(isBusy = true, errorMessageRes = null, isSessionExpired = false) }
                when (
                    val result =
                        linkGoogleAccount(
                            idToken = credential.idToken,
                            displayLabel = credential.displayLabel,
                            confirmMerge = confirmMerge,
                            nonce = credential.rawNonce,
                        )
                ) {
                    is CloudResult.Success -> {
                        applyLinkOutcome(credential, result.data)
                    }

                    is CloudResult.Failure -> {
                        pendingMergeCredential = null
                        _uiState.update { it.copy(showMergeConfirmDialog = false) }
                        applyError(result.error)
                    }
                }
            }
        }

        private fun applyLinkOutcome(
            credential: GoogleIdTokenCredential,
            outcome: AccountLinkResult,
        ) {
            if (outcome.outcome == LinkOutcome.MERGE_REQUIRED) {
                pendingMergeCredential = credential
                _uiState.update { it.copy(isBusy = false, showMergeConfirmDialog = true) }
            } else {
                pendingMergeCredential = null
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        showMergeConfirmDialog = false,
                        linkedProviders = outcome.linkedProviders.toImmutableList(),
                    )
                }
                _uiEffect.trySend(CloudAccountContract.UiEffect.ShowMessage(outcome.outcome.toSuccessMessageRes()))
                if (outcome.outcome == LinkOutcome.SWITCHED || outcome.outcome == LinkOutcome.MERGED) {
                    refreshAccountState()
                }
            }
        }

        private fun performSignIn(credential: GoogleIdTokenCredential) {
            viewModelScope.launch {
                _uiState.update { it.copy(isBusy = true, errorMessageRes = null, isSessionExpired = false) }
                when (
                    val result =
                        signInWithGoogle(
                            idToken = credential.idToken,
                            displayLabel = credential.displayLabel,
                            nonce = credential.rawNonce,
                        )
                ) {
                    is CloudResult.Success -> {
                        _uiState.update { it.copy(account = result.data, isBusy = false) }
                        _uiEffect.trySend(
                            CloudAccountContract.UiEffect.ShowMessage(R.string.cloud_account_sign_in_success),
                        )
                        refreshAccountState()
                    }

                    is CloudResult.Failure -> {
                        applyError(result.error)
                    }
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
                        refreshAccountState()
                    }

                    is CloudResult.Failure -> {
                        applyError(result.error)
                    }
                }
            }
        }

        private fun refreshAccountState() {
            if (_uiState.value.account == null) return
            viewModelScope.launch {
                when (val result = getCloudAccountSummary()) {
                    is CloudResult.Success -> {
                        _uiState.update { it.copy(linkedProviders = result.data.linkedProviders.toImmutableList()) }
                    }

                    is CloudResult.Failure -> {
                        if (result.error == CloudError.SessionRevoked) applyError(result.error)
                    }
                }
            }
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

        private fun confirmRevoke() {
            val deviceId = _uiState.value.pendingRevokeDeviceId ?: return
            _uiState.update { it.copy(pendingRevokeDeviceId = null, isBusy = true, errorMessageRes = null) }
            viewModelScope.launch {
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
    }

private fun GoogleSignInResult.toCloudError(): CloudError =
    when (this) {
        GoogleSignInResult.Cancelled -> CloudError.SignInCancelled

        GoogleSignInResult.NoCredential -> CloudError.SignInNoCredential

        GoogleSignInResult.NotConfigured -> CloudError.SignInNotConfigured

        GoogleSignInResult.Failed,
        is GoogleSignInResult.Success,
        -> CloudError.SignInFailed
    }

@StringRes
private fun LinkOutcome.toSuccessMessageRes(): Int =
    when (this) {
        LinkOutcome.LINKED -> R.string.cloud_account_link_success
        LinkOutcome.ALREADY_LINKED -> R.string.cloud_account_already_linked
        LinkOutcome.SWITCHED -> R.string.cloud_account_switched_success
        LinkOutcome.MERGED -> R.string.cloud_account_merged_success
        LinkOutcome.MERGE_REQUIRED -> R.string.cloud_account_error_unexpected
    }

@StringRes
private fun CloudError.toMessageRes(): Int =
    when (this) {
        CloudError.Disabled -> R.string.cloud_account_error_disabled

        CloudError.NotSignedIn, CloudError.SessionRevoked -> R.string.cloud_account_session_expired

        CloudError.DeviceNotFound -> R.string.cloud_account_error_not_found

        CloudError.AccountNotFound -> R.string.cloud_account_error_account_not_found

        CloudError.ProviderUnavailable -> R.string.cloud_account_error_provider_unavailable

        CloudError.SignInNoCredential -> R.string.cloud_account_error_sign_in_no_credential

        CloudError.SignInNotConfigured -> R.string.cloud_account_error_sign_in_not_configured

        CloudError.SignInCancelled,
        CloudError.SignInFailed,
        -> R.string.cloud_account_error_sign_in_failed

        CloudError.InvalidRequest -> R.string.cloud_account_error_unexpected

        is CloudError.RateLimited -> R.string.cloud_account_error_rate_limited

        is CloudError.ServerError -> R.string.cloud_account_error_unexpected

        CloudError.NetworkError -> R.string.cloud_account_error_network
    }
