package com.mandrecode.tempo.features.cloud.domain.repository

import com.mandrecode.tempo.features.cloud.domain.model.CloudCredential
import com.mandrecode.tempo.features.cloud.domain.model.TransferProtectionStatus

/**
 * Encrypted cross-device secret transfer store backed by Google Play Services Block Store (#291).
 *
 * Strict E2EE policy: implementations MUST check `isEndToEndEncryptionAvailable()` before writing
 * with cloud backup enabled. When E2EE or Block Store is unavailable, implementations MUST NOT
 * write non-E2EE secrets to cloud Block Store and instead return the appropriate
 * [TransferProtectionStatus] without throwing or blocking local functionality.
 *
 * Secrets MUST never be logged or persisted in ordinary `SharedPreferences`.
 */
interface CloudSecretTransferStore {
    /** Probes whether E2EE cloud Block Store transfer is currently available on this device. */
    suspend fun checkProtectionStatus(): TransferProtectionStatus

    /** Mirrors [credential] to E2EE Block Store under [CLOUD_ACCOUNT_CREDENTIAL_KEY]. */
    suspend fun saveCloudCredential(credential: CloudCredential): TransferProtectionStatus

    /** Reads the transferred cloud credential from Block Store, or `null` if absent/unreadable/unavailable. */
    suspend fun readCloudCredential(): CloudCredential?

    /**
     * Deletes [CLOUD_ACCOUNT_CREDENTIAL_KEY] from Block Store.
     *
     * @return `true` if deletion succeeded, or `false` if Play Services failed or was unavailable.
     */
    suspend fun deleteCloudCredential(): Boolean

    companion object {
        const val CLOUD_ACCOUNT_CREDENTIAL_KEY = "tempo_cloud_account_credential_v1"
    }
}
