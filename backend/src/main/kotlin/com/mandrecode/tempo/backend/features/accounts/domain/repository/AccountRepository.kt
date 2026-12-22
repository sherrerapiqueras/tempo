package com.mandrecode.tempo.backend.features.accounts.domain.repository

import com.mandrecode.tempo.backend.features.accounts.domain.model.Account
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Persistence contract for anonymous cloud accounts.
 */
interface AccountRepository {
    suspend fun create(
        id: UUID = UUID.randomUUID(),
        now: Instant = Clock.System.now(),
    ): Account

    suspend fun findById(accountId: UUID): Account?

    suspend fun delete(accountId: UUID): Boolean
}
