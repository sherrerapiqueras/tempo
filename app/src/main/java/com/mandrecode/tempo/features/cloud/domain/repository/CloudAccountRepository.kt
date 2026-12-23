package com.mandrecode.tempo.features.cloud.domain.repository

import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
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

    /** Latest outcome of the local-only Block Store restore check (#291). */
    val restoreState: StateFlow<CloudRestoreState>

    /** Latest E2EE Block Store device-transfer protection status (#291). */
    val transferProtectionStatus: StateFlow<TransferProtectionStatus>

    /** Explicitly creates a new anonymous cloud account and persists this device's credentials. */
    suspend fun createAnonymousAccount(): CloudResult<CloudAccount>

    /** Lists all devices registered to the current account. */
    suspend fun listDevices(): CloudResult<List<CloudDevice>>

    /** Revokes [deviceId] from the current account. Clears local and Block Store credentials if it is this device. */
    suspend fun revokeDevice(deviceId: String): CloudResult<Unit>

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
