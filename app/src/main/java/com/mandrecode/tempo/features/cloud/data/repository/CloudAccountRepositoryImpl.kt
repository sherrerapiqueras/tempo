package com.mandrecode.tempo.features.cloud.data.repository

import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import com.mandrecode.tempo.features.backup.domain.usecase.HasLocalDataUseCase
import com.mandrecode.tempo.features.cloud.data.remote.CloudAccountApiClient
import com.mandrecode.tempo.features.cloud.domain.model.AccountLinkResult
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccountSummary
import com.mandrecode.tempo.features.cloud.domain.model.CloudCredential
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudRestoreState
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.model.IdentityProvider
import com.mandrecode.tempo.features.cloud.domain.model.LinkOutcome
import com.mandrecode.tempo.features.cloud.domain.model.TransferProtectionStatus
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountRepository
import com.mandrecode.tempo.features.cloud.domain.repository.CloudCredentialStore
import com.mandrecode.tempo.features.cloud.domain.repository.CloudSecretTransferStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Default [CloudAccountRepository] with single-flight `Mutex`-serialized token refresh (#290)
 * and E2EE Block Store secret transfer / restore-trap handling (#291).
 *
 * Strictly local-first and feature-flag gated:
 * - When [FeatureFlag.CLOUD_ACCOUNT] is disabled, every operation fails closed without touching
 *   storage, Block Store IPC, the database, or the network.
 * - Initialization and [checkSecretRestore] never send Tempo server network requests.
 * - Concurrent `401` responses coalesce onto at most one `POST /v1/auth/refresh` call.
 * - Only a `401` from `/v1/auth/refresh` clears credentials (local + Block Store); transient errors keep them.
 */
@Singleton
class CloudAccountRepositoryImpl
    @Inject
    constructor(
        private val apiClient: CloudAccountApiClient,
        private val credentialStore: CloudCredentialStore,
        private val secretTransferStore: CloudSecretTransferStore,
        private val hasLocalData: HasLocalDataUseCase,
        private val featureFlags: FeatureFlags,
    ) : CloudAccountRepository {
        private val refreshMutex = Mutex()
        private val restoreMutex = Mutex()

        private val _currentAccount =
            MutableStateFlow(
                if (featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT)) {
                    credentialStore.read()?.toAccount(localDisplayLabel = credentialStore.readDisplayLabel())
                } else {
                    null
                },
            )
        override val currentAccount: StateFlow<CloudAccount?> = _currentAccount.asStateFlow()

        private val _restoreState = MutableStateFlow<CloudRestoreState>(CloudRestoreState.Unknown)
        override val restoreState: StateFlow<CloudRestoreState> = _restoreState.asStateFlow()

        private val _transferProtectionStatus = MutableStateFlow(TransferProtectionStatus.UNAVAILABLE)
        override val transferProtectionStatus: StateFlow<TransferProtectionStatus> =
            _transferProtectionStatus.asStateFlow()

        override suspend fun createAnonymousAccount(): CloudResult<CloudAccount> {
            if (!featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT)) return CloudResult.Failure(CloudError.Disabled)
            return when (val result = apiClient.createAccount()) {
                is CloudResult.Success -> {
                    saveCredentialAndMirror(
                        credential = result.data,
                        credentialStore = credentialStore,
                        secretTransferStore = secretTransferStore,
                        preserveExistingLabel = true,
                        onAccountChanged = { _currentAccount.value = it },
                        onProtectionStatus = { _transferProtectionStatus.value = it },
                    )
                    _restoreState.value = CloudRestoreState.Active
                    CloudResult.Success(result.data.toAccount())
                }

                is CloudResult.Failure -> {
                    result
                }
            }
        }

        override suspend fun getAccountSummary(): CloudResult<CloudAccountSummary> =
            executeAuthenticatedCall(
                enabled = featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT),
                credentialStore = credentialStore,
                refreshMutex = refreshMutex,
                apiClient = apiClient,
                onSaveCredential = saveRefreshedCredential,
                onClearCredentials = { clearCloudAccount() },
                onAccountCleared = { _currentAccount.value = null },
                block = { accessToken -> apiClient.getAccountSummary(accessToken) },
            )

        override suspend fun linkGoogleAccount(
            idToken: String,
            displayLabel: String?,
            confirmMerge: Boolean,
        ): CloudResult<AccountLinkResult> =
            handleLinkGoogleResult(
                result =
                    executeAuthenticatedCall(
                        enabled = featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT),
                        credentialStore = credentialStore,
                        refreshMutex = refreshMutex,
                        apiClient = apiClient,
                        onSaveCredential = saveRefreshedCredential,
                        onClearCredentials = { clearCloudAccount() },
                        onAccountCleared = { _currentAccount.value = null },
                        block = { accessToken ->
                            apiClient.linkIdentity(
                                accessToken = accessToken,
                                provider = IdentityProvider.GOOGLE,
                                idToken = idToken,
                                confirmMerge = confirmMerge,
                            )
                        },
                    ),
                displayLabel = displayLabel,
                credentialStore = credentialStore,
                onAccountChanged = { _currentAccount.value = it },
                onSaveNewCredential = { credential, label ->
                    saveCredentialAndMirror(
                        credential = credential,
                        credentialStore = credentialStore,
                        secretTransferStore = secretTransferStore,
                        displayLabel = label,
                        onAccountChanged = { _currentAccount.value = it },
                        onProtectionStatus = { _transferProtectionStatus.value = it },
                    )
                    _restoreState.value = CloudRestoreState.Active
                },
            )

        override suspend fun signInWithGoogle(
            idToken: String,
            displayLabel: String?,
        ): CloudResult<CloudAccount> {
            if (!featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT)) return CloudResult.Failure(CloudError.Disabled)
            val normalizedLabel = displayLabel?.trim()?.takeIf { it.isNotEmpty() }
            return when (val result = apiClient.signIn(provider = IdentityProvider.GOOGLE, idToken = idToken)) {
                is CloudResult.Success -> {
                    saveCredentialAndMirror(
                        credential = result.data,
                        credentialStore = credentialStore,
                        secretTransferStore = secretTransferStore,
                        displayLabel = normalizedLabel,
                        onAccountChanged = { _currentAccount.value = it },
                        onProtectionStatus = { _transferProtectionStatus.value = it },
                    )
                    _restoreState.value = CloudRestoreState.Active
                    CloudResult.Success(result.data.toAccount(localDisplayLabel = normalizedLabel))
                }

                is CloudResult.Failure -> {
                    result
                }
            }
        }

        override suspend fun listDevices(): CloudResult<List<CloudDevice>> =
            executeAuthenticatedCall(
                enabled = featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT),
                credentialStore = credentialStore,
                refreshMutex = refreshMutex,
                apiClient = apiClient,
                onSaveCredential = saveRefreshedCredential,
                onClearCredentials = { clearCloudAccount() },
                onAccountCleared = { _currentAccount.value = null },
                block = { accessToken -> apiClient.listDevices(accessToken) },
            )

        override suspend fun revokeDevice(deviceId: String): CloudResult<Unit> {
            val enabled = featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT)
            val currentDeviceId = if (enabled) credentialStore.read()?.deviceId else null
            return when {
                !enabled -> {
                    CloudResult.Failure(CloudError.Disabled)
                }

                currentDeviceId == null -> {
                    CloudResult.Failure(CloudError.NotSignedIn)
                }

                else -> {
                    val result =
                        executeAuthenticatedCall(
                            enabled = true,
                            credentialStore = credentialStore,
                            refreshMutex = refreshMutex,
                            apiClient = apiClient,
                            onSaveCredential = saveRefreshedCredential,
                            onClearCredentials = { clearCloudAccount() },
                            onAccountCleared = { _currentAccount.value = null },
                            block = { accessToken ->
                                apiClient.revokeDevice(accessToken = accessToken, deviceId = deviceId)
                            },
                        )
                    if (result is CloudResult.Success && deviceId == currentDeviceId) {
                        clearCloudAccount()
                    }
                    result
                }
            }
        }

        override suspend fun exportAccountData(): CloudResult<String> =
            executeAuthenticatedCall(
                enabled = featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT),
                credentialStore = credentialStore,
                refreshMutex = refreshMutex,
                apiClient = apiClient,
                onSaveCredential = saveRefreshedCredential,
                onClearCredentials = { clearCloudAccount() },
                onAccountCleared = { _currentAccount.value = null },
                block = { accessToken -> apiClient.exportAccountData(accessToken) },
            )

        override suspend fun deleteAccount(): CloudResult<Unit> {
            val result =
                executeAuthenticatedCall(
                    enabled = featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT),
                    credentialStore = credentialStore,
                    refreshMutex = refreshMutex,
                    apiClient = apiClient,
                    onSaveCredential = saveRefreshedCredential,
                    onClearCredentials = { clearCloudAccount() },
                    onAccountCleared = { _currentAccount.value = null },
                    block = { accessToken -> apiClient.deleteAccount(accessToken) },
                )
            if (result is CloudResult.Success) {
                clearCloudAccount()
            }
            return result
        }

        override suspend fun clearCloudAccount() {
            if (!featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT)) return
            credentialStore.clear()
            _currentAccount.value = null
            _restoreState.value = CloudRestoreState.LocalOnly
            secretTransferStore.deleteCloudCredential()
        }

        override suspend fun refreshTransferProtectionStatus(): TransferProtectionStatus {
            if (!featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT)) return TransferProtectionStatus.UNAVAILABLE
            return secretTransferStore.checkProtectionStatus().also { status ->
                _transferProtectionStatus.value = status
            }
        }

        override suspend fun checkSecretRestore(): CloudRestoreState {
            if (!featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT)) return CloudRestoreState.Unknown
            return restoreMutex.withLock {
                val local = credentialStore.read()
                val status = refreshTransferProtectionStatus()
                val nextState =
                    if (status == TransferProtectionStatus.UNAVAILABLE) {
                        if (local != null) CloudRestoreState.Active else CloudRestoreState.LocalOnly
                    } else {
                        val transferred = secretTransferStore.readCloudCredential()
                        reconcileCredentialState(
                            local = local,
                            transferred = transferred,
                            status = status,
                            credentialStore = credentialStore,
                            secretTransferStore = secretTransferStore,
                            hasLocalData = hasLocalData,
                            driveBackupAvailable = featureFlags.isEnabled(FeatureFlag.DRIVE_BACKUP),
                            onAccountChanged = { _currentAccount.value = it },
                            onProtectionStatus = { _transferProtectionStatus.value = it },
                        )
                    }
                _restoreState.value = nextState
                nextState
            }
        }

        private val saveRefreshedCredential: suspend (CloudCredential) -> Unit = { credential ->
            saveCredentialAndMirror(
                credential = credential,
                credentialStore = credentialStore,
                secretTransferStore = secretTransferStore,
                preserveExistingLabel = true,
                onAccountChanged = { _currentAccount.value = it },
                onProtectionStatus = { _transferProtectionStatus.value = it },
            )
        }
    }

@Suppress("LongParameterList")
private suspend fun saveCredentialAndMirror(
    credential: CloudCredential,
    credentialStore: CloudCredentialStore,
    secretTransferStore: CloudSecretTransferStore,
    displayLabel: String? = null,
    preserveExistingLabel: Boolean = false,
    onAccountChanged: (CloudAccount) -> Unit,
    onProtectionStatus: (TransferProtectionStatus) -> Unit,
) {
    if (preserveExistingLabel) {
        credentialStore.save(credential)
    } else {
        credentialStore.save(credential, displayLabel = displayLabel)
    }
    onAccountChanged(credential.toAccount(localDisplayLabel = credentialStore.readDisplayLabel()))
    // Best-effort mirror of credentials only (never displayLabel) to E2EE Block Store.
    onProtectionStatus(secretTransferStore.saveCloudCredential(credential))
}

@Suppress("LongParameterList")
private suspend fun <T> executeAuthenticatedCall(
    enabled: Boolean,
    credentialStore: CloudCredentialStore,
    refreshMutex: Mutex,
    apiClient: CloudAccountApiClient,
    onSaveCredential: suspend (CloudCredential) -> Unit,
    onClearCredentials: suspend () -> Unit,
    onAccountCleared: () -> Unit,
    block: suspend (String) -> CloudResult<T>,
): CloudResult<T> {
    val initial = if (enabled) credentialStore.read() else null
    return when {
        !enabled -> {
            CloudResult.Failure(CloudError.Disabled)
        }

        initial == null -> {
            CloudResult.Failure(CloudError.NotSignedIn)
        }

        else -> {
            val firstResult = block(initial.accessToken)
            if (firstResult is CloudResult.Failure && firstResult.error == CloudError.SessionRevoked) {
                when (
                    val refreshResult =
                        refreshAccessTokenLocked(
                            staleAccessToken = initial.accessToken,
                            refreshMutex = refreshMutex,
                            credentialStore = credentialStore,
                            apiClient = apiClient,
                            onSaveCredential = onSaveCredential,
                            onClearCredentials = onClearCredentials,
                            onAccountCleared = onAccountCleared,
                        )
                ) {
                    is CloudResult.Success -> block(refreshResult.data)
                    is CloudResult.Failure -> refreshResult
                }
            } else {
                firstResult
            }
        }
    }
}

@Suppress("LongParameterList")
private suspend fun refreshAccessTokenLocked(
    staleAccessToken: String,
    refreshMutex: Mutex,
    credentialStore: CloudCredentialStore,
    apiClient: CloudAccountApiClient,
    onSaveCredential: suspend (CloudCredential) -> Unit,
    onClearCredentials: suspend () -> Unit,
    onAccountCleared: () -> Unit,
): CloudResult<String> =
    refreshMutex.withLock {
        val current = credentialStore.read()
        if (current == null) {
            onAccountCleared()
            return@withLock CloudResult.Failure(CloudError.SessionRevoked)
        }
        if (current.accessToken != staleAccessToken) {
            return@withLock CloudResult.Success(current.accessToken)
        }
        when (val result = apiClient.refresh(current.refreshToken)) {
            is CloudResult.Success -> {
                onSaveCredential(result.data)
                CloudResult.Success(result.data.accessToken)
            }

            is CloudResult.Failure -> {
                if (result.error == CloudError.SessionRevoked) {
                    onClearCredentials()
                }
                result
            }
        }
    }

private suspend fun handleLinkGoogleResult(
    result: CloudResult<AccountLinkResult>,
    displayLabel: String?,
    credentialStore: CloudCredentialStore,
    onAccountChanged: (CloudAccount) -> Unit,
    onSaveNewCredential: suspend (CloudCredential, String?) -> Unit,
): CloudResult<AccountLinkResult> =
    when (result) {
        is CloudResult.Success -> {
            val normalizedLabel = displayLabel?.trim()?.takeIf { it.isNotEmpty() }
            when (result.data.outcome) {
                LinkOutcome.LINKED,
                LinkOutcome.ALREADY_LINKED,
                -> {
                    if (normalizedLabel != null) {
                        credentialStore.saveDisplayLabel(normalizedLabel)
                    }
                    credentialStore.read()?.let { current ->
                        onAccountChanged(current.toAccount(localDisplayLabel = credentialStore.readDisplayLabel()))
                    }
                }

                LinkOutcome.SWITCHED,
                LinkOutcome.MERGED,
                -> {
                    result.data.credential?.let { newCredential ->
                        onSaveNewCredential(newCredential, normalizedLabel)
                    }
                }

                LinkOutcome.MERGE_REQUIRED -> {
                    Unit
                }
            }
            result
        }

        is CloudResult.Failure -> {
            // A 401 after a valid refresh indicates the provider ID token failed verification.
            if (result.error == CloudError.SessionRevoked && credentialStore.read() != null) {
                CloudResult.Failure(CloudError.SignInFailed)
            } else {
                result
            }
        }
    }

@Suppress("LongParameterList")
private suspend fun reconcileCredentialState(
    local: CloudCredential?,
    transferred: CloudCredential?,
    status: TransferProtectionStatus,
    credentialStore: CloudCredentialStore,
    secretTransferStore: CloudSecretTransferStore,
    hasLocalData: HasLocalDataUseCase,
    driveBackupAvailable: Boolean,
    onAccountChanged: (CloudAccount?) -> Unit,
    onProtectionStatus: (TransferProtectionStatus) -> Unit,
): CloudRestoreState =
    when {
        local != null -> {
            // Never overwrite an existing local credential with a potentially stale Block Store copy.
            onAccountChanged(local.toAccount(localDisplayLabel = credentialStore.readDisplayLabel()))
            if (shouldMirrorLocalToBlockStore(local, transferred, status)) {
                onProtectionStatus(secretTransferStore.saveCloudCredential(local))
            }
            CloudRestoreState.Active
        }

        transferred != null -> {
            hydrateFromBlockStore(
                transferred = transferred,
                credentialStore = credentialStore,
                hasLocalData = hasLocalData,
                driveBackupAvailable = driveBackupAvailable,
                onAccountChanged = onAccountChanged,
            )
        }

        else -> {
            onAccountChanged(null)
            CloudRestoreState.LocalOnly
        }
    }

private fun shouldMirrorLocalToBlockStore(
    local: CloudCredential,
    transferred: CloudCredential?,
    status: TransferProtectionStatus,
): Boolean =
    status == TransferProtectionStatus.E2EE_CLOUD_AVAILABLE &&
        (
            transferred == null ||
                (
                    local.accountId == transferred.accountId &&
                        local.deviceId == transferred.deviceId &&
                        local.expiresAt > transferred.expiresAt
                )
        )

private suspend fun hydrateFromBlockStore(
    transferred: CloudCredential,
    credentialStore: CloudCredentialStore,
    hasLocalData: HasLocalDataUseCase,
    driveBackupAvailable: Boolean,
    onAccountChanged: (CloudAccount?) -> Unit,
): CloudRestoreState {
    val saved =
        try {
            credentialStore.save(transferred)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught") _: Exception,
        ) {
            false
        }
    if (!saved) {
        return CloudRestoreState.LocalOnly
    }
    val account = transferred.toAccount()
    onAccountChanged(account)
    return if (hasLocalData()) {
        CloudRestoreState.Active
    } else {
        CloudRestoreState.RestoredWithoutLocalData(
            account = account,
            driveBackupAvailable = driveBackupAvailable,
        )
    }
}
