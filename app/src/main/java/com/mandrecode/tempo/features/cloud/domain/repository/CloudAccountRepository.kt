package com.mandrecode.tempo.features.cloud.domain.repository

import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import kotlinx.coroutines.flow.StateFlow

/**
 * Opt-in anonymous cloud account and device management repository (#290).
 *
 * Implementations perform zero network requests until the user explicitly opts in via
 * [createAnonymousAccount] or already has stored credentials.
 */
interface CloudAccountRepository {
    /** Current locally stored account summary, or `null` when opted out or disabled. */
    val currentAccount: StateFlow<CloudAccount?>

    /** Explicitly creates a new anonymous cloud account and persists this device's credentials. */
    suspend fun createAnonymousAccount(): CloudResult<CloudAccount>

    /** Lists all devices registered to the current account. */
    suspend fun listDevices(): CloudResult<List<CloudDevice>>

    /** Revokes [deviceId] from the current account. Clears local credentials if it is this device. */
    suspend fun revokeDevice(deviceId: String): CloudResult<Unit>
}
