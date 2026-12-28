package com.mandrecode.tempo.backend.features.accounts.domain.repository

import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.features.accounts.domain.model.Account
import com.mandrecode.tempo.backend.features.accounts.domain.model.Device
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Result of atomically minting a new anonymous [Account] and its initial [Device].
 */
data class CreatedAccountWithDevice(
    val account: Account,
    val device: Device,
)

/**
 * Persistence contract for anonymous cloud accounts.
 */
interface AccountRepository {
    suspend fun create(
        id: UUID = UUID.randomUUID(),
        now: Instant = Clock.System.now(),
    ): Account

    suspend fun createWithInitialDevice(
        accountId: UUID,
        deviceId: UUID,
        refreshTokenHash: String,
        now: Instant = Clock.System.now(),
    ): CreatedAccountWithDevice

    suspend fun findById(accountId: UUID): Account?

    fun findById(scope: AccountTransactionScope): Account?

    suspend fun delete(accountId: UUID): Boolean

    /**
     * Executes [cleanup] and hard-deletes the [accountId] row inside a single account-scoped
     * transaction. If [cleanup] throws, PostgreSQL rolls back both participant writes and the
     * account deletion.
     */
    suspend fun deleteWithCleanup(
        accountId: UUID,
        cleanup: (AccountTransactionScope) -> Unit,
    ): Boolean

    fun deleteWithCleanup(
        scope: AccountTransactionScope,
        cleanup: (AccountTransactionScope) -> Unit,
    ): Boolean
}
