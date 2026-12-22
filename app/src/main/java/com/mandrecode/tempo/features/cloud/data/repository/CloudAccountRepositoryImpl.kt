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

        private val _currentAccount =
            MutableStateFlow(
                if (isEnabled()) credentialStore.read()?.toAccount() else null,
            )

        override val currentAccount: StateFlow<CloudAccount?> = _currentAccount.asStateFlow()

        override suspend fun createAnonymousAccount(): CloudResult<CloudAccount> {
            if (!isEnabled()) return CloudResult.Failure(CloudError.Disabled)
            return when (val result = apiClient.createAccount()) {
                is CloudResult.Success -> {
                    credentialStore.save(result.data)
                    val account = result.data.toAccount()
                    _currentAccount.value = account
                    CloudResult.Success(account)
                }

                is CloudResult.Failure -> {
                    result
                }
            }
        }

        override suspend fun listDevices(): CloudResult<List<CloudDevice>> =
            executeAuthenticated { accessToken ->
                apiClient.listDevices(accessToken)
            }

        override suspend fun revokeDevice(deviceId: String): CloudResult<Unit> {
            val currentDeviceId = if (isEnabled()) credentialStore.read()?.deviceId else null
            return when {
                !isEnabled() -> {
                    CloudResult.Failure(CloudError.Disabled)
                }

                currentDeviceId == null -> {
                    CloudResult.Failure(CloudError.NotSignedIn)
                }

                else -> {
                    val result =
                        executeAuthenticated { accessToken ->
                            apiClient.revokeDevice(accessToken = accessToken, deviceId = deviceId)
                        }
                    if (result is CloudResult.Success && deviceId == currentDeviceId) {
                        clearCredentials()
                    }
                    result
                }
            }
        }

        private suspend fun <T> executeAuthenticated(block: suspend (String) -> CloudResult<T>): CloudResult<T> {
            val initial = if (isEnabled()) credentialStore.read() else null
            return when {
                !isEnabled() -> {
                    CloudResult.Failure(CloudError.Disabled)
                }

                initial == null -> {
                    CloudResult.Failure(CloudError.NotSignedIn)
                }

                else -> {
                    val firstResult = block(initial.accessToken)
                    if (firstResult is CloudResult.Failure && firstResult.error == CloudError.SessionRevoked) {
                        when (val refreshResult = refreshAccessToken(staleAccessToken = initial.accessToken)) {
                            is CloudResult.Success -> block(refreshResult.data)
                            is CloudResult.Failure -> refreshResult
                        }
                    } else {
                        firstResult
                    }
                }
            }
        }

        private suspend fun refreshAccessToken(staleAccessToken: String): CloudResult<String> =
            refreshMutex.withLock {
                val current = credentialStore.read()
                if (current == null) {
                    _currentAccount.value = null
                    return@withLock CloudResult.Failure(CloudError.SessionRevoked)
                }
                if (current.accessToken != staleAccessToken) {
                    return@withLock CloudResult.Success(current.accessToken)
                }
                when (val result = apiClient.refresh(current.refreshToken)) {
                    is CloudResult.Success -> {
                        saveCredential(result.data)
                        CloudResult.Success(result.data.accessToken)
                    }

                    is CloudResult.Failure -> {
                        if (result.error == CloudError.SessionRevoked) {
                            clearCredentials()
                        }
                        result
                    }
                }
            }

        private fun saveCredential(credential: CloudCredential) {
            credentialStore.save(credential)
            _currentAccount.value = credential.toAccount()
        }

        private fun clearCredentials() {
            credentialStore.clear()
            _currentAccount.value = null
        }

        private fun isEnabled(): Boolean = featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT)
    }
