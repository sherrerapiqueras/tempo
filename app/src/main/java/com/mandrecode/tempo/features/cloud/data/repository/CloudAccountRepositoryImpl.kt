package com.mandrecode.tempo.features.cloud.data.repository

import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import com.mandrecode.tempo.features.backup.domain.usecase.HasLocalDataUseCase
import com.mandrecode.tempo.features.cloud.data.remote.CloudAccountApiClient
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudCredential
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudRestoreState
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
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
import java.util.concurrent.atomic.AtomicLong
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
 * - Credential mutations (`createAnonymousAccount`, `saveCredential`, `clearCloudAccount`, and
 *   token refresh) are serialized under [refreshMutex] and guarded by a mutation generation
 *   counter plus `(accountId, deviceId)` verification so stale refresh responses never overwrite
 *   or wipe a different account or trigger cross-account retries.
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
        internal val credentialGeneration = AtomicLong(0L)

        private val isEnabled: Boolean
            get() = featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT)

        private val _currentAccount =
            MutableStateFlow(
                if (isEnabled) credentialStore.read()?.toAccount() else null,
            )
        override val currentAccount: StateFlow<CloudAccount?> = _currentAccount.asStateFlow()

        private val _restoreState = MutableStateFlow<CloudRestoreState>(CloudRestoreState.Unknown)
        override val restoreState: StateFlow<CloudRestoreState> = _restoreState.asStateFlow()

        private val _transferProtectionStatus = MutableStateFlow(TransferProtectionStatus.UNAVAILABLE)
        override val transferProtectionStatus: StateFlow<TransferProtectionStatus> =
            _transferProtectionStatus.asStateFlow()

        override suspend fun createAnonymousAccount(): CloudResult<CloudAccount> =
            if (!isEnabled) {
                CloudResult.Failure(CloudError.Disabled)
            } else {
                refreshMutex.withLock {
                    if (!isEnabled) {
                        CloudResult.Failure(CloudError.Disabled)
                    } else {
                        when (val result = apiClient.createAccount()) {
                            is CloudResult.Success -> {
                                saveCredentialLocked(result.data)
                                _restoreState.value = CloudRestoreState.Active
                                CloudResult.Success(result.data.toAccount())
                            }

                            is CloudResult.Failure -> {
                                result
                            }
                        }
                    }
                }
            }

        override suspend fun listDevices(): CloudResult<List<CloudDevice>> =
            executeAuthenticated { accessToken ->
                apiClient.listDevices(accessToken)
            }

        override suspend fun revokeDevice(deviceId: String): CloudResult<Unit> {
            val initial = if (isEnabled) refreshMutex.withLock { credentialStore.read() } else null
            return when {
                !isEnabled -> {
                    CloudResult.Failure(CloudError.Disabled)
                }

                initial == null -> {
                    CloudResult.Failure(CloudError.NotSignedIn)
                }

                else -> {
                    val result =
                        executeAuthenticated(initial) { accessToken ->
                            apiClient.revokeDevice(accessToken = accessToken, deviceId = deviceId)
                        }
                    if (result is CloudResult.Success && deviceId == initial.deviceId) {
                        clearCredentialsIfMatching(accountId = initial.accountId, deviceId = initial.deviceId)
                    }
                    result
                }
            }
        }

        override suspend fun clearCloudAccount() {
            if (!isEnabled) return
            refreshMutex.withLock { clearCredentialsLocked() }
        }

        override suspend fun refreshTransferProtectionStatus(): TransferProtectionStatus {
            if (!isEnabled) return TransferProtectionStatus.UNAVAILABLE
            return secretTransferStore.checkProtectionStatus().also { status ->
                _transferProtectionStatus.value = status
            }
        }

        override suspend fun checkSecretRestore(): CloudRestoreState {
            if (!isEnabled) return CloudRestoreState.Unknown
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

        internal suspend fun saveCredential(credential: CloudCredential) {
            refreshMutex.withLock { saveCredentialLocked(credential) }
        }

        internal suspend fun clearCredentials() {
            refreshMutex.withLock { clearCredentialsLocked() }
        }

        private suspend fun <T> executeAuthenticated(
            knownInitial: CloudCredential? = null,
            block: suspend (String) -> CloudResult<T>,
        ): CloudResult<T> {
            val initial =
                knownInitial ?: if (isEnabled) refreshMutex.withLock { credentialStore.read() } else null
            return when {
                !isEnabled -> {
                    CloudResult.Failure(CloudError.Disabled)
                }

                initial == null -> {
                    CloudResult.Failure(CloudError.NotSignedIn)
                }

                else -> {
                    val firstResult = block(initial.accessToken)
                    if (firstResult is CloudResult.Failure && firstResult.error == CloudError.SessionRevoked) {
                        when (val refreshResult = refreshAccessTokenLocked(initial)) {
                            is CloudResult.Success -> block(refreshResult.data)
                            is CloudResult.Failure -> refreshResult
                        }
                    } else {
                        firstResult
                    }
                }
            }
        }

        private suspend fun refreshAccessTokenLocked(initial: CloudCredential): CloudResult<String> =
            refreshMutex.withLock {
                val current = credentialStore.read()
                when {
                    current == null -> {
                        _currentAccount.value = null
                        CloudResult.Failure(CloudError.SessionRevoked)
                    }

                    !current.sameIdentityAs(initial) -> {
                        CloudResult.Failure(CloudError.SessionRevoked)
                    }

                    current.accessToken != initial.accessToken -> {
                        CloudResult.Success(current.accessToken)
                    }

                    else -> {
                        performRefreshLocked(current)
                    }
                }
            }

        private suspend fun performRefreshLocked(current: CloudCredential): CloudResult<String> {
            val generationBeforeRefresh = credentialGeneration.get()
            val result = apiClient.refresh(current.refreshToken)
            val after = credentialStore.read()
            val stateChanged =
                credentialGeneration.get() != generationBeforeRefresh ||
                    after == null ||
                    !after.sameIdentityAs(current) ||
                    after.accessToken != current.accessToken
            return if (stateChanged) {
                CloudResult.Failure(CloudError.SessionRevoked)
            } else {
                when (result) {
                    is CloudResult.Success -> {
                        saveCredentialLocked(result.data)
                        CloudResult.Success(result.data.accessToken)
                    }

                    is CloudResult.Failure -> {
                        if (result.error == CloudError.SessionRevoked) {
                            clearCredentialsLocked()
                        }
                        result
                    }
                }
            }
        }

        private suspend fun clearCredentialsIfMatching(
            accountId: String,
            deviceId: String,
        ) {
            refreshMutex.withLock {
                val current = credentialStore.read()
                if (current != null && current.accountId == accountId && current.deviceId == deviceId) {
                    clearCredentialsLocked()
                }
            }
        }

        private suspend fun saveCredentialLocked(credential: CloudCredential) {
            credentialStore.save(credential)
            credentialGeneration.incrementAndGet()
            _currentAccount.value = credential.toAccount()
            // Best-effort mirror to E2EE Block Store; local Keystore storage remains authoritative.
            _transferProtectionStatus.value = secretTransferStore.saveCloudCredential(credential)
        }

        private suspend fun clearCredentialsLocked() {
            credentialStore.clear()
            credentialGeneration.incrementAndGet()
            _currentAccount.value = null
            _restoreState.value = CloudRestoreState.LocalOnly
            secretTransferStore.deleteCloudCredential()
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
            onAccountChanged(local.toAccount())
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

private fun CloudCredential.sameIdentityAs(other: CloudCredential): Boolean =
    accountId == other.accountId &&
        deviceId == other.deviceId
