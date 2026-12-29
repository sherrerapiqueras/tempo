package com.mandrecode.tempo.backend.features.sync.data.repository

import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.features.sync.data.table.SyncPushIdempotencyTable
import com.mandrecode.tempo.backend.features.sync.domain.repository.CachedPushResult
import com.mandrecode.tempo.backend.features.sync.domain.repository.StorePushResultCommand
import com.mandrecode.tempo.backend.features.sync.domain.repository.SyncIdempotencyRepository
import org.jetbrains.exposed.v1.core.VarCharColumnType
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.lessEq
import org.jetbrains.exposed.v1.core.statements.StatementType
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.upsert
import java.util.UUID
import kotlin.time.Instant

/**
 * Exposed PostgreSQL implementation of [SyncIdempotencyRepository].
 *
 * Uses a transaction-scoped advisory lock per `(accountId, idempotencyKey)` so concurrent
 * duplicate retries serialize cleanly without double-applying mutations.
 */
class PostgresSyncIdempotencyRepository : SyncIdempotencyRepository {
    override fun acquireLock(
        scope: AccountTransactionScope,
        idempotencyKey: UUID,
    ) {
        val lockKey = "sync-idem:${scope.accountId}:$idempotencyKey"
        scope.transaction.exec(
            stmt = "SELECT pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(?, 0))",
            args = listOf(VarCharColumnType() to lockKey),
            explicitStatementType = StatementType.SELECT,
        ) { rs ->
            rs.next()
        }
    }

    override fun findActive(
        scope: AccountTransactionScope,
        idempotencyKey: UUID,
        now: Instant,
    ): CachedPushResult? =
        SyncPushIdempotencyTable
            .selectAll()
            .where {
                (SyncPushIdempotencyTable.accountId eq scope.accountId) and
                    (SyncPushIdempotencyTable.idempotencyKey eq idempotencyKey) and
                    (SyncPushIdempotencyTable.expiresAt greater now)
            }.singleOrNull()
            ?.let { row ->
                CachedPushResult(
                    requestHash = row[SyncPushIdempotencyTable.requestHash],
                    responseJson = row[SyncPushIdempotencyTable.responseJson],
                    expiresAt = row[SyncPushIdempotencyTable.expiresAt],
                )
            }

    override fun store(
        scope: AccountTransactionScope,
        command: StorePushResultCommand,
    ) {
        SyncPushIdempotencyTable.upsert(
            SyncPushIdempotencyTable.accountId,
            SyncPushIdempotencyTable.idempotencyKey,
        ) { row ->
            row[accountId] = scope.accountId
            row[idempotencyKey] = command.idempotencyKey
            row[requestHash] = command.requestHash
            row[responseJson] = command.responseJson
            row[createdAt] = command.createdAt
            row[expiresAt] = command.expiresAt
        }
    }

    fun purgeExpired(
        scope: AccountTransactionScope,
        cutoff: Instant,
    ): Int =
        SyncPushIdempotencyTable.deleteWhere {
            (SyncPushIdempotencyTable.accountId eq scope.accountId) and
                (SyncPushIdempotencyTable.expiresAt lessEq cutoff)
        }
}
