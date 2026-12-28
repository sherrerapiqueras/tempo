package com.mandrecode.tempo.backend.features.accounts.domain.repository

import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.features.accounts.domain.model.Device
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Parameters for an atomic, RLS-scoped refresh-token rotation check and update.
 */
data class RefreshRotationCommand(
    val accountId: UUID,
    val deviceId: UUID,
    val newRefreshTokenHash: String,
    val graceWindowExpiresAt: Instant,
    val now: Instant = Clock.System.now(),
    val matchesPresentedHash: (storedHash: String) -> Boolean,
)

/**
 * Outcome of an atomic [DeviceRepository.rotateRefreshToken] attempt.
 */
sealed interface RefreshRotationResult {
    data class Rotated(
        val device: Device,
    ) : RefreshRotationResult

    /**
     * Previous token hash was replayed after its grace window elapsed; the device row was deleted.
     */
    data object ReusedRevoked : RefreshRotationResult

    data object NotFoundOrMismatch : RefreshRotationResult
}

/**
 * Persistence contract for tenant-scoped client devices.
 */
interface DeviceRepository {
    suspend fun register(
        accountId: UUID,
        refreshTokenHash: String,
        deviceId: UUID = UUID.randomUUID(),
        now: Instant = Clock.System.now(),
    ): Device

    suspend fun findById(
        accountId: UUID,
        deviceId: UUID,
    ): Device?

    fun findById(
        scope: AccountTransactionScope,
        deviceId: UUID,
    ): Device?

    suspend fun listForAccount(accountId: UUID): List<Device>

    fun listForAccount(scope: AccountTransactionScope): List<Device>

    fun countForAccount(scope: AccountTransactionScope): Int

    suspend fun updateRefreshTokenAndLastSeen(
        accountId: UUID,
        deviceId: UUID,
        refreshTokenHash: String,
        lastSeenAt: Instant = Clock.System.now(),
        clearPreviousToken: Boolean = false,
    ): Device?

    fun updateRefreshTokenAndLastSeen(
        scope: AccountTransactionScope,
        deviceId: UUID,
        refreshTokenHash: String,
        lastSeenAt: Instant = Clock.System.now(),
        clearPreviousToken: Boolean = false,
    ): Device?

    suspend fun rotateRefreshToken(command: RefreshRotationCommand): RefreshRotationResult

    suspend fun delete(
        accountId: UUID,
        deviceId: UUID,
    ): Boolean

    fun delete(
        scope: AccountTransactionScope,
        deviceId: UUID,
    ): Boolean
}
