package com.mandrecode.tempo.backend.features.sync.data.repository

import com.mandrecode.tempo.backend.core.db.toUtcOffsetDateTime
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
import java.sql.Connection
import java.sql.SQLException
import javax.sql.DataSource
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/**
 * Summary of a maintenance purge pass executed under the privileged `tempo_migrator` role.
 */
data class SyncPurgeResult(
    val tombstonesDeleted: Int,
    val scopeRemovalsDeleted: Int,
    val idempotencyKeysDeleted: Int,
    val advancedMinValidTxid: String?,
)

/**
 * Privileged maintenance helper for purging expired tombstones, scope removals, and push
 * idempotency records while advancing `sync_purge_watermark`.
 *
 * Intentionally runs against the migrator/maintenance [DataSource] so the restricted `tempo_app`
 * runtime role retains read-only access to `sync_purge_watermark`.
 */
object SyncPurgeMaintenance {
    fun purgeExpired(
        migratorDataSource: DataSource,
        now: Instant,
    ): SyncPurgeResult {
        val removalCutoffMs = (now - SyncConstants.TOMBSTONE_RETENTION_DAYS.days).toEpochMilliseconds()
        migratorDataSource.connection.use { connection ->
            val previousAutoCommit = connection.autoCommit
            connection.autoCommit = false
            try {
                val maxPurgedTxid = readMaxPurgedTxid(connection, now, removalCutoffMs)
                val (tombstonesDeleted, purgedCategoryUids) = deleteExpiredTombstones(connection, now)
                deleteOrphanCategoryMemberships(connection, purgedCategoryUids)
                val scopeRemovalsDeleted = deleteExpiredScopeRemovals(connection, removalCutoffMs)
                val idempotencyKeysDeleted = deleteExpiredIdempotencyKeys(connection, now)
                val advancedMinValidTxid =
                    maxPurgedTxid?.let { txid -> advanceWatermark(connection, txid, now) }
                connection.commit()
                return SyncPurgeResult(
                    tombstonesDeleted = tombstonesDeleted,
                    scopeRemovalsDeleted = scopeRemovalsDeleted,
                    idempotencyKeysDeleted = idempotencyKeysDeleted,
                    advancedMinValidTxid = advancedMinValidTxid,
                )
            } catch (ex: SQLException) {
                runCatching { connection.rollback() }.onFailure(ex::addSuppressed)
                throw ex
            } catch (ex: IllegalStateException) {
                runCatching { connection.rollback() }.onFailure(ex::addSuppressed)
                throw ex
            } finally {
                connection.autoCommit = previousAutoCommit
            }
        }
    }

    private fun readMaxPurgedTxid(
        connection: Connection,
        now: Instant,
        removalCutoffMs: Long,
    ): String? {
        val sql =
            """
            SELECT MAX(txid)::text FROM (
                SELECT change_txid AS txid FROM public.sync_tombstones WHERE purged_after <= ?
                UNION ALL
                SELECT change_txid AS txid FROM public.sync_scope_removals WHERE removed_at_ms <= ?
            ) expired
            """.trimIndent()
        return connection.prepareStatement(sql).use { stmt ->
            stmt.setObject(1, now.toUtcOffsetDateTime())
            stmt.setLong(2, removalCutoffMs)
            stmt.executeQuery().use { rs ->
                if (rs.next()) rs.getString(1) else null
            }
        }
    }

    private fun deleteExpiredTombstones(
        connection: Connection,
        now: Instant,
    ): Pair<Int, List<String>> {
        val sql =
            """
            DELETE FROM public.sync_tombstones
            WHERE purged_after <= ?
            RETURNING uid::text, entity_type
            """.trimIndent()
        var deletedCount = 0
        val purgedCategoryUids = mutableListOf<String>()
        connection.prepareStatement(sql).use { stmt ->
            stmt.setObject(1, now.toUtcOffsetDateTime())
            stmt.executeQuery().use { rs ->
                while (rs.next()) {
                    deletedCount++
                    if (rs.getString(2) == "CATEGORY") {
                        purgedCategoryUids += rs.getString(1)
                    }
                }
            }
        }
        return deletedCount to purgedCategoryUids
    }

    private fun deleteOrphanCategoryMemberships(
        connection: Connection,
        purgedCategoryUids: List<String>,
    ) {
        if (purgedCategoryUids.isEmpty()) return
        val sql =
            """
            DELETE FROM public.category_memberships m
            WHERE m.category_uid = ?::uuid
              AND NOT EXISTS (
                  SELECT 1 FROM public.sync_categories c WHERE c.uid = m.category_uid
              )
            """.trimIndent()
        connection.prepareStatement(sql).use { stmt ->
            purgedCategoryUids.distinct().forEach { categoryUid ->
                stmt.setString(1, categoryUid)
                stmt.executeUpdate()
            }
        }
    }

    private fun deleteExpiredScopeRemovals(
        connection: Connection,
        removalCutoffMs: Long,
    ): Int =
        connection.prepareStatement("DELETE FROM public.sync_scope_removals WHERE removed_at_ms <= ?").use { stmt ->
            stmt.setLong(1, removalCutoffMs)
            stmt.executeUpdate()
        }

    private fun deleteExpiredIdempotencyKeys(
        connection: Connection,
        now: Instant,
    ): Int =
        connection.prepareStatement("DELETE FROM public.sync_push_idempotency WHERE expires_at <= ?").use { stmt ->
            stmt.setObject(1, now.toUtcOffsetDateTime())
            stmt.executeUpdate()
        }

    private fun advanceWatermark(
        connection: Connection,
        maxPurgedTxid: String,
        now: Instant,
    ): String {
        val nextMinValidTxid = (maxPurgedTxid.toULong() + 1UL).toString()
        val sql =
            """
            UPDATE public.sync_purge_watermark
            SET min_valid_txid = GREATEST(min_valid_txid, ?::xid8),
                min_valid_at = GREATEST(min_valid_at, ?)
            WHERE id = 1
            RETURNING min_valid_txid::text
            """.trimIndent()
        return connection.prepareStatement(sql).use { stmt ->
            stmt.setString(1, nextMinValidTxid)
            stmt.setObject(2, now.toUtcOffsetDateTime())
            stmt.executeQuery().use { rs ->
                if (rs.next()) rs.getString(1) else nextMinValidTxid
            }
        }
    }
}
