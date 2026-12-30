package com.mandrecode.tempo.features.cloud.domain.usecase

import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/**
 * Signs this device out of its cloud account while keeping all local Room data intact (#295).
 *
 * Attempts a best-effort server revocation for the current device bounded by [REVOKE_TIMEOUT_MS]
 * so the Connected Devices list stays tidy when online, then unconditionally clears local Keystore
 * and Block Store credentials so sign-out always succeeds offline or if cancelled mid-revoke.
 * Clearing `currentAccount` triggers `SyncChangeObserver` to cancel scheduled sync work and clear
 * sync metadata.
 */
class SignOutCloudAccountUseCase
    @Inject
    constructor(
        private val cloudAccountRepository: CloudAccountRepository,
    ) {
        @Suppress("TooGenericExceptionCaught")
        suspend operator fun invoke() {
            val current = cloudAccountRepository.currentAccount.value
            try {
                if (current != null) {
                    try {
                        withTimeoutOrNull(REVOKE_TIMEOUT_MS) {
                            cloudAccountRepository.revokeDevice(current.deviceId)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Best-effort revocation must never block offline or local sign-out.
                    }
                }
            } finally {
                withContext(NonCancellable) {
                    if (current == null || cloudAccountRepository.currentAccount.value != null) {
                        cloudAccountRepository.clearCloudAccount()
                    }
                }
            }
        }

        companion object {
            const val REVOKE_TIMEOUT_MS = 3_000L
        }
    }
