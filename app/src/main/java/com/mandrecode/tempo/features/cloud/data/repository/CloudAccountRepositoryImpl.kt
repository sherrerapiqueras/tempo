package com.mandrecode.tempo.features.cloud.data.repository

import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import com.mandrecode.tempo.features.cloud.data.remote.CloudAccountApiClient
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudCredential
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountRepository
import com.mandrecode.tempo.features.cloud.domain.repository.CloudCredentialStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Default [CloudAccountRepository] with single-flight `Mutex`-serialized token refresh (#290).
 *
 * Strictly local-first and feature-flag gated:
 * - When [FeatureFlag.CLOUD_ACCOUNT] is disabled, every operation fails closed with
 *   [CloudError.Disabled] without touching storage or the network.
 * - Initialization never sends network requests.
 * - Concurrent `401` responses coalesce onto at most one `POST /v1/auth/refresh` call.
 * - Credential mutations (`createAnonymousAccount`, `saveCredential`, `clearCredentials`, and
 *   token refresh) are serialized under [refreshMutex] and guarded by a mutation generation
 *   counter plus `(accountId, deviceId)` verification so stale refresh responses never overwrite
 *   or wipe a different account or trigger cross-account retries.
 * - Only a `401` from `/v1/auth/refresh` clears local credentials; transient errors keep them.
 */
@Singleton
class CloudAccountRepositoryImpl
    @Inject
    constructor(
        private val apiClient: CloudAccountApiClient,
        private val credentialStore: CloudCredentialStore,
        private val featureFlags: FeatureFlags,
    ) : CloudAccountRepository {
        private val refreshMutex = Mutex()
        internal val credentialGeneration = AtomicLong(0L)

        private val isEnabled: Boolean
            get() = featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT)

        private val _currentAccount =
            MutableStateFlow(
                if (isEnabled) credentialStore.read()?.toAccount() else null,
            )

        override val currentAccount: StateFlow<CloudAccount?> = _currentAccount.asStateFlow()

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

        private fun saveCredentialLocked(credential: CloudCredential) {
            credentialStore.save(credential)
            credentialGeneration.incrementAndGet()
            _currentAccount.value = credential.toAccount()
        }

        private fun clearCredentialsLocked() {
            credentialStore.clear()
            credentialGeneration.incrementAndGet()
            _currentAccount.value = null
        }
    }

private fun CloudCredential.sameIdentityAs(other: CloudCredential): Boolean =
    accountId == other.accountId &&
        deviceId == other.deviceId
