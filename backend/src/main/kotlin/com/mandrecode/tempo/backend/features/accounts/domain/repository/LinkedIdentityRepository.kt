package com.mandrecode.tempo.backend.features.accounts.domain.repository

import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.features.accounts.domain.model.IdentityProvider
import com.mandrecode.tempo.backend.features.accounts.domain.model.LinkedIdentity
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Persistence contract for zero-PII external identity links and narrow cross-account operations.
 */
interface LinkedIdentityRepository {
    suspend fun link(
        accountId: UUID,
        provider: IdentityProvider,
        providerSubject: String,
        id: UUID = UUID.randomUUID(),
        now: Instant = Clock.System.now(),
    ): LinkedIdentity

    fun link(
        scope: AccountTransactionScope,
        provider: IdentityProvider,
        providerSubject: String,
        id: UUID = UUID.randomUUID(),
        now: Instant = Clock.System.now(),
    ): LinkedIdentity

    suspend fun listProvidersForAccount(accountId: UUID): List<IdentityProvider>

    fun listProvidersForAccount(scope: AccountTransactionScope): List<IdentityProvider>

    suspend fun resolveAccountByLinkedIdentity(
        provider: IdentityProvider,
        providerSubject: String,
    ): UUID?

    suspend fun mergeAccountCore(
        sourceAccountId: UUID,
        targetAccountId: UUID,
        callerDeviceId: UUID,
    )

    fun mergeAccountCore(
        scope: AccountTransactionScope,
        targetAccountId: UUID,
        callerDeviceId: UUID,
    )
}
