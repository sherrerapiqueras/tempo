package com.mandrecode.tempo.features.cloud.presentation

import android.net.Uri
import com.mandrecode.tempo.R
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.usecase.DeleteCloudAccountUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.ExportCloudDataUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.SignOutCloudAccountUseCase
import com.mandrecode.tempo.infrastructure.backup.BackupFileDataSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Owns cloud data export, account deletion, and sign-out flows for [CloudAccountViewModel].
 */
class CloudAccountLifecycleDelegate
    @Inject
    constructor(
        private val exportCloudData: ExportCloudDataUseCase,
        private val deleteCloudAccount: DeleteCloudAccountUseCase,
        private val signOutCloudAccount: SignOutCloudAccountUseCase,
        private val backupFileDataSource: BackupFileDataSource,
    ) {
        data class Host(
            val scope: CoroutineScope,
            val state: MutableStateFlow<CloudAccountContract.UiState>,
            val sendEffect: (CloudAccountContract.UiEffect) -> Unit,
            val onError: (CloudError) -> Unit,
        )

        private var pendingExportJson: String? = null

        fun clearPending() {
            pendingExportJson = null
        }

        fun onEvent(
            event: CloudAccountContract.UiEvent,
            host: Host,
        ): Boolean = handleExportEvent(event, host) || handleAccountLifecycleEvent(event, host)

        private fun handleExportEvent(
            event: CloudAccountContract.UiEvent,
            host: Host,
        ): Boolean {
            when (event) {
                CloudAccountContract.UiEvent.ExportCloudDataClicked -> {
                    handleExportClicked(host)
                }

                is CloudAccountContract.UiEvent.ExportDestinationPicked -> {
                    handleExportDestinationPicked(event.uri, host)
                }

                CloudAccountContract.UiEvent.ExportCancelled -> {
                    pendingExportJson = null
                }

                else -> {
                    return false
                }
            }
            return true
        }

        private fun handleAccountLifecycleEvent(
            event: CloudAccountContract.UiEvent,
            host: Host,
        ): Boolean {
            when (event) {
                CloudAccountContract.UiEvent.SignOutClicked -> {
                    if (host.state.value.account != null && !host.state.value.isBusy) {
                        host.state.update { it.copy(showSignOutConfirmDialog = true) }
                    }
                }

                CloudAccountContract.UiEvent.SignOutConfirmed -> {
                    handleSignOutConfirmed(host)
                }

                CloudAccountContract.UiEvent.SignOutDismissed -> {
                    host.state.update { it.copy(showSignOutConfirmDialog = false) }
                }

                CloudAccountContract.UiEvent.DeleteAccountClicked -> {
                    if (host.state.value.account != null && !host.state.value.isBusy) {
                        host.state.update { it.copy(showDeleteConfirmDialog = true) }
                    }
                }

                CloudAccountContract.UiEvent.DeleteAccountConfirmed -> {
                    handleDeleteAccountConfirmed(host)
                }

                CloudAccountContract.UiEvent.DeleteAccountDismissed -> {
                    host.state.update { it.copy(showDeleteConfirmDialog = false) }
                }

                else -> {
                    return false
                }
            }
            return true
        }

        private fun handleExportClicked(host: Host) {
            pendingExportJson = null
            if (host.state.value.isBusy || host.state.value.account == null) return
            host.scope.launch {
                host.state.update {
                    it.copy(isBusy = true, isExportingData = true, errorMessageRes = null, isSessionExpired = false)
                }
                when (val result = exportCloudData()) {
                    is CloudResult.Success -> {
                        pendingExportJson = if (host.state.value.account != null) result.data else null
                        host.state.update { it.copy(isBusy = false, isExportingData = false) }
                        if (pendingExportJson != null) {
                            host.sendEffect(
                                CloudAccountContract.UiEffect.LaunchCloudExportPicker(
                                    CloudAccountViewModel.CLOUD_EXPORT_FILE_NAME,
                                ),
                            )
                        }
                    }

                    is CloudResult.Failure -> {
                        host.onError(result.error)
                    }
                }
            }
        }

        private fun handleExportDestinationPicked(
            uri: Uri,
            host: Host,
        ) {
            val payload = pendingExportJson
            pendingExportJson = null
            if (payload == null) {
                host.state.update { it.copy(errorMessageRes = R.string.cloud_account_error_export_write) }
                return
            }
            host.scope.launch {
                host.state.update { it.copy(isBusy = true, isExportingData = true, errorMessageRes = null) }
                try {
                    backupFileDataSource.write(uri, payload)
                    host.state.update { it.copy(isBusy = false, isExportingData = false) }
                    host.sendEffect(CloudAccountContract.UiEffect.ShowMessage(R.string.cloud_account_export_success))
                } catch (e: CancellationException) {
                    host.state.update { it.copy(isBusy = false, isExportingData = false) }
                    throw e
                } catch (
                    @Suppress("TooGenericExceptionCaught") _: Exception,
                ) {
                    host.state.update {
                        it.copy(
                            isBusy = false,
                            isExportingData = false,
                            errorMessageRes = R.string.cloud_account_error_export_write,
                        )
                    }
                }
            }
        }

        private fun handleSignOutConfirmed(host: Host) {
            if (host.state.value.isBusy) return
            host.state.update {
                it.copy(
                    showSignOutConfirmDialog = false,
                    isBusy = true,
                    isSigningOut = true,
                    errorMessageRes = null,
                    isSessionExpired = false,
                )
            }
            host.scope.launch {
                try {
                    signOutCloudAccount()
                    pendingExportJson = null
                    host.sendEffect(
                        CloudAccountContract.UiEffect.ShowMessage(R.string.cloud_account_sign_out_success),
                    )
                } finally {
                    host.state.update { it.copy(isBusy = false, isSigningOut = false) }
                }
            }
        }

        private fun handleDeleteAccountConfirmed(host: Host) {
            if (host.state.value.isBusy) return
            host.state.update {
                it.copy(
                    showDeleteConfirmDialog = false,
                    isBusy = true,
                    isDeletingAccount = true,
                    errorMessageRes = null,
                    isSessionExpired = false,
                )
            }
            host.scope.launch {
                when (val result = deleteCloudAccount()) {
                    is CloudResult.Success -> {
                        pendingExportJson = null
                        host.state.update { it.copy(isBusy = false, isDeletingAccount = false) }
                        host.sendEffect(
                            CloudAccountContract.UiEffect.ShowMessage(R.string.cloud_account_delete_success),
                        )
                    }

                    is CloudResult.Failure -> {
                        host.onError(result.error)
                    }
                }
            }
        }
    }
