package com.mandrecode.tempo.features.cloud.domain.repository

import com.mandrecode.tempo.features.cloud.domain.model.AccountLinkResult
import com.mandrecode.tempo.features.cloud.domain.model.CachedCloudAccountMetadata
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccountSummary
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.CloudRestoreState
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.model.TransferProtectionStatus
import kotlinx.coroutines.flow.StateFlow

/**
 * Opt-in anonymous cloud account and device management repository (#290, #291).
 *
 * Implementations perform zero network requests until the user explicitly opts in via
 * [createAnonymousAccount] or already has stored credentials.
 */
interface CloudAccountRepository {
    /** Current locally stored account summary, or `null` when opted out or disabled. */
    val currentAccount: StateFlow<CloudAccount?>

    /** Latest locally cached non-secret account metadata bound to [currentAccount] (#696). */
    val cachedMetadata: StateFlow<CachedCloudAccountMetadata?>

    /** Latest outcome of the local-only Block Store restore check (#291). */
    val restoreState: StateFlow<CloudRestoreState>

    /** Latest E2EE Block Store device-transfer protection status (#291). */
    val transferProtectionStatus: StateFlow<TransferProtectionStatus>

    /** Explicitly creates a new anonymous cloud account and persists this device's credentials. */
    suspend fun createAnonymousAccount(): CloudResult<CloudAccount>

    /** Fetches the privacy-preserving summary of the current cloud account (`GET /v1/account`, #292). */
    suspend fun getAccountSummary(): CloudResult<CloudAccountSummary>

    /**
     * Links a Google ID token to the current cloud account (`POST /v1/account/link`, #292).
     *
     * [displayLabel] is cached strictly device-locally and never sent to the Tempo backend.
     * When the server responds with `409 ACCOUNT_MERGE_REQUIRED`, returns `LinkOutcome.MERGE_REQUIRED`
     * without mutating local or remote state.
     */
    suspend fun linkGoogleAccount(
        idToken: String,
        displayLabel: String? = null,
        confirmMerge: Boolean = false,
        nonce: String? = null,
    ): CloudResult<AccountLinkResult>

    /**
     * Recovers an existing Google-linked account onto this device (`POST /v1/auth/sign-in`, #292).
     *
     * [displayLabel] is cached strictly device-locally and never sent to the Tempo backend.
     */
    suspend fun signInWithGoogle(
        idToken: String,
        displayLabel: String? = null,
        nonce: String? = null,
    ): CloudResult<CloudAccount>

    /** Lists all devices registered to the current account. */
    suspend fun listDevices(): CloudResult<List<CloudDevice>>

    /** Revokes [deviceId] from the current account. Clears local and Block Store credentials if it is this device. */
    suspend fun revokeDevice(deviceId: String): CloudResult<Unit>

    /**
     * Exports all server-side data held for the current cloud account as raw JSON
     * (`GET /v1/account/export`, #293), preserving the server payload verbatim.
     */
    suspend fun exportAccountData(): CloudResult<String>

    /**
     * Permanently deletes the current cloud account (`DELETE /v1/account`, #293).
     *
     * On success (or revoked refresh session), clears Keystore and Block Store cloud credentials
     * while leaving local Room data untouched. Transient errors preserve local credentials so the
     * user can retry.
     */
    suspend fun deleteAccount(): CloudResult<Unit>

    /**
     * Clears both local Keystore-wrapped credentials and Block Store transferred credentials (#291).
     * Serves as the clean hook for explicit sign-out and account deletion (#293).
     */
    suspend fun clearCloudAccount()

    /**
     * Reconciles local Keystore credentials against Block Store and local database presence (#291).
     * Strictly local Play Services IPC + local DB existence check — zero Tempo server requests.
     */
    suspend fun checkSecretRestore(): CloudRestoreState

    /** Re-probes Block Store E2EE availability without network requests (#291). */
    suspend fun refreshTransferProtectionStatus(): TransferProtectionStatus
}
