package com.mandrecode.tempo.backend.features.sync.data.repository

import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.features.sync.data.repository.SyncRowMappers.toCategory
import com.mandrecode.tempo.backend.features.sync.data.repository.SyncRowMappers.toSection
import com.mandrecode.tempo.backend.features.sync.data.repository.SyncRowMappers.toTask
import com.mandrecode.tempo.backend.features.sync.data.repository.SyncRowMappers.toTombstone
import com.mandrecode.tempo.backend.features.sync.data.table.SyncCategoriesTable
import com.mandrecode.tempo.backend.features.sync.data.table.SyncPurgeWatermarkTable
import com.mandrecode.tempo.backend.features.sync.data.table.SyncTaskSectionsTable
import com.mandrecode.tempo.backend.features.sync.data.table.SyncTasksTable
import com.mandrecode.tempo.backend.features.sync.data.table.SyncTombstonesTable
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncCategory
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncCursorPayload
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncEntityType
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPullPage
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPullQuery
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPulledItem
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPurgeWatermark
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTask
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTaskSection
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTombstone
import com.mandrecode.tempo.backend.features.sync.domain.repository.CategoryMembershipRepository
import com.mandrecode.tempo.backend.features.sync.domain.repository.SyncQueryRepository
import org.jetbrains.exposed.v1.core.BooleanColumnType
import org.jetbrains.exposed.v1.core.IntegerColumnType
import org.jetbrains.exposed.v1.core.LongColumnType
import org.jetbrains.exposed.v1.core.VarCharColumnType
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.statements.StatementType
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.util.UUID

/**
 * Exposed PostgreSQL implementation of [SyncQueryRepository] handling snapshot-safe `(xid8, seq)`
 * delta pull streaming, row lookups, cycle checks, and deterministic category locking.
 */
class PostgresSyncQueryRepository(
    private val membershipRepository: CategoryMembershipRepository,
) : SyncQueryRepository {
    override fun readPurgeWatermark(scope: AccountTransactionScope): SyncPurgeWatermark =
        SyncPurgeWatermarkTable
            .selectAll()
            .where { SyncPurgeWatermarkTable.id eq WATERMARK_ROW_ID }
            .single()
            .let { row ->
                SyncPurgeWatermark(
                    minValidTxid = row[SyncPurgeWatermarkTable.minValidTxid],
                    minValidAt = row[SyncPurgeWatermarkTable.minValidAt],
                    tombstoneRetentionDays = row[SyncPurgeWatermarkTable.tombstoneRetentionDays],
                )
            }

    override fun lockCategoriesForUpdate(
        scope: AccountTransactionScope,
        categoryUids: Collection<UUID>,
    ) {
        categoryUids.distinct().sortedBy { it.toString() }.forEach { categoryUid ->
            scope.transaction.exec(
                stmt = "SELECT pg_catalog.pg_advisory_xact_lock(pg_catalog.hashtextextended(?, 0))",
                args = listOf(VarCharColumnType() to "sync-cat:$categoryUid"),
                explicitStatementType = StatementType.SELECT,
            ) { rs ->
                rs.next()
            }
            scope.transaction.exec(
                stmt = "SELECT uid FROM public.sync_categories WHERE uid = ?::uuid FOR UPDATE",
                args = listOf(VarCharColumnType() to categoryUid.toString()),
                explicitStatementType = StatementType.SELECT,
            ) { rs ->
                rs.next()
            }
        }
    }

    override fun pullPage(
        scope: AccountTransactionScope,
        query: SyncPullQuery,
    ): SyncPullPage {
        val cursor = query.cursor
        val resumeCursor = if (!query.fullResync && cursor?.ceilingTxid != null) cursor else null
        val fullResync = query.fullResync || cursor == null || resumeCursor?.fullResync == true
        val baseTxid = if (fullResync) "0" else cursor.baseTxid
        val baseSeq = if (fullResync) 0L else cursor.baseSeq
        val ceilingTxid = resumeCursor?.ceilingTxid ?: readSnapshotXmin(scope)

        val pageKeys =
            fetchStreamPageKeys(
                scope = scope,
                params =
                    StreamPageParams(
                        ceilingTxid = ceilingTxid,
                        fullResync = fullResync,
                        baseTxid = baseTxid,
                        baseSeq = baseSeq,
                        resumeFrom = resumeCursor,
                        fetchLimit = query.limit + 1,
                    ),
            )
        val hasMore = pageKeys.size > query.limit
        val slice = if (hasMore) pageKeys.take(query.limit) else pageKeys
        val nextCursor =
            if (hasMore) {
                val last = slice.last()
                SyncCursorPayload(
                    baseTxid = baseTxid,
                    baseSeq = baseSeq,
                    ceilingTxid = ceilingTxid,
                    pageTxid = last.txid,
                    pageSeq = last.seq,
                    pageEntityOrder = last.entityOrder,
                    pageUid = last.uid.toString(),
                    fullResync = fullResync,
                    issuedAtMs = query.serverNowMs,
                )
            } else {
                SyncPullHydrator.buildIdleCursor(ceilingTxid, query.serverNowMs)
            }
        return SyncPullPage(
            items = hydratePulledItems(slice),
            memberships = membershipRepository.listForAccount(scope),
            hasMore = hasMore,
            nextCursor = nextCursor,
        )
    }

    override fun findTombstone(
        scope: AccountTransactionScope,
        uid: UUID,
        entityType: SyncEntityType,
    ): SyncTombstone? =
        SyncTombstonesTable
            .selectAll()
            .where { (SyncTombstonesTable.uid eq uid) and (SyncTombstonesTable.entityType eq entityType.name) }
            .singleOrNull()
            ?.toTombstone()

    override fun findCategory(
        scope: AccountTransactionScope,
        uid: UUID,
    ): SyncCategory? =
        SyncCategoriesTable
            .selectAll()
            .where { SyncCategoriesTable.uid eq uid }
            .singleOrNull()
            ?.toCategory()

    override fun findSection(
        scope: AccountTransactionScope,
        uid: UUID,
    ): SyncTaskSection? =
        SyncTaskSectionsTable
            .selectAll()
            .where { SyncTaskSectionsTable.uid eq uid }
            .singleOrNull()
            ?.toSection()

    override fun findTask(
        scope: AccountTransactionScope,
        uid: UUID,
    ): SyncTask? =
        SyncTasksTable
            .selectAll()
            .where { SyncTasksTable.uid eq uid }
            .singleOrNull()
            ?.toTask()

    override fun hasTaskCycle(
        scope: AccountTransactionScope,
        taskUid: UUID,
        proposedParentUid: UUID,
    ): Boolean {
        val sql =
            """
            WITH RECURSIVE ancestors AS (
                SELECT uid, parent_task_uid, 1 AS depth
                FROM public.sync_tasks
                WHERE uid = ?::uuid
                UNION ALL
                SELECT t.uid, t.parent_task_uid, a.depth + 1
                FROM public.sync_tasks t
                JOIN ancestors a ON t.uid = a.parent_task_uid
                WHERE a.depth < ${SyncRowMappers.MAX_TASK_ANCESTOR_DEPTH}
            )
            SELECT 1 FROM ancestors WHERE uid = ?::uuid LIMIT 1
            """.trimIndent()
        return scope.transaction.exec(
            stmt = sql,
            args =
                listOf(
                    VarCharColumnType() to proposedParentUid.toString(),
                    VarCharColumnType() to taskUid.toString(),
                ),
            explicitStatementType = StatementType.SELECT,
        ) { rs ->
            rs.next()
        } == true
    }

    private fun readSnapshotXmin(scope: AccountTransactionScope): String =
        checkNotNull(
            scope.transaction.exec(
                stmt = "SELECT pg_catalog.pg_snapshot_xmin(pg_catalog.pg_current_snapshot())::text",
                args = emptyList<Pair<VarCharColumnType, Any?>>(),
                explicitStatementType = StatementType.SELECT,
            ) { rs ->
                if (rs.next()) rs.getString(COL_TXID) else null
            },
        ) { "Failed to read PostgreSQL snapshot xmin" }

    private fun fetchStreamPageKeys(
        scope: AccountTransactionScope,
        params: StreamPageParams,
    ): List<StreamRowKey> {
        val resume = params.resumeFrom
        val args =
            buildList {
                repeat(STREAM_BRANCH_COUNT) {
                    add(VarCharColumnType() to params.ceilingTxid)
                    add(BooleanColumnType() to params.fullResync)
                    add(VarCharColumnType() to params.baseTxid)
                    add(LongColumnType() to params.baseSeq)
                    add(VarCharColumnType() to params.baseTxid)
                    add(LongColumnType() to params.baseSeq)
                }
                add(BooleanColumnType() to (resume?.pageTxid != null))
                add(VarCharColumnType() to (resume?.pageTxid ?: "0"))
                add(LongColumnType() to (resume?.pageSeq ?: 0L))
                add(IntegerColumnType() to (resume?.pageEntityOrder ?: 0))
                add(VarCharColumnType() to (resume?.pageUid ?: ZERO_UUID_STR))
                add(IntegerColumnType() to params.fetchLimit)
            }
        return scope.transaction
            .exec(
                stmt = UNIFIED_PULL_STREAM_SQL,
                args = args,
                explicitStatementType = StatementType.SELECT,
            ) { rs ->
                buildList {
                    while (rs.next()) {
                        add(
                            StreamRowKey(
                                txid = rs.getString(COL_TXID),
                                seq = rs.getLong(COL_SEQ),
                                entityOrder = rs.getInt(COL_ENTITY_ORDER),
                                uid = UUID.fromString(rs.getString(COL_UID)),
                                entityType = SyncEntityType.valueOf(rs.getString(COL_ENTITY_TYPE)),
                            ),
                        )
                    }
                }
            }.orEmpty()
    }

    private fun hydratePulledItems(keys: List<StreamRowKey>): List<SyncPulledItem> = SyncPullHydrator.hydrate(keys)

    private data class StreamPageParams(
        val ceilingTxid: String,
        val fullResync: Boolean,
        val baseTxid: String,
        val baseSeq: Long,
        val resumeFrom: SyncCursorPayload?,
        val fetchLimit: Int,
    )

    internal data class StreamRowKey(
        val txid: String,
        val seq: Long,
        val entityOrder: Int,
        val uid: UUID,
        val entityType: SyncEntityType,
    )

    companion object {
        private const val WATERMARK_ROW_ID: Short = 1
        private const val STREAM_BRANCH_COUNT = 5
        private const val COL_TXID = 1
        private const val COL_SEQ = 2
        private const val COL_ENTITY_ORDER = 3
        private const val COL_UID = 4
        private const val COL_ENTITY_TYPE = 5
        private const val ZERO_UUID_STR = "00000000-0000-0000-0000-000000000000"

        private val UNIFIED_PULL_STREAM_SQL =
            """
            WITH stream AS (
                SELECT c.change_txid, c.change_seq, 1 AS entity_order, c.uid, 'CATEGORY'::text AS entity_type
                FROM public.sync_categories c
                JOIN public.category_memberships m
                  ON m.category_uid = c.uid
                 AND m.account_id = public.app_current_account_id()
                WHERE c.change_txid < ?::xid8
                  AND (
                      ?::boolean
                      OR (c.change_txid, c.change_seq) > (?::xid8, ?::bigint)
                      OR (m.joined_txid, m.joined_seq) > (?::xid8, ?::bigint)
                  )
                UNION ALL
                SELECT s.change_txid, s.change_seq, 2 AS entity_order, s.uid, 'TASK_SECTION'::text AS entity_type
                FROM public.sync_task_sections s
                JOIN public.category_memberships m
                  ON m.category_uid = s.category_uid
                 AND m.account_id = public.app_current_account_id()
                WHERE s.change_txid < ?::xid8
                  AND (
                      ?::boolean
                      OR (s.change_txid, s.change_seq) > (?::xid8, ?::bigint)
                      OR (m.joined_txid, m.joined_seq) > (?::xid8, ?::bigint)
                  )
                UNION ALL
                SELECT t.change_txid, t.change_seq, 3 AS entity_order, t.uid, 'TASK'::text AS entity_type
                FROM public.sync_tasks t
                JOIN public.category_memberships m
                  ON m.category_uid = t.category_uid
                 AND m.account_id = public.app_current_account_id()
                WHERE t.change_txid < ?::xid8
                  AND (
                      ?::boolean
                      OR (t.change_txid, t.change_seq) > (?::xid8, ?::bigint)
                      OR (m.joined_txid, m.joined_seq) > (?::xid8, ?::bigint)
                  )
                UNION ALL
                SELECT tb.change_txid, tb.change_seq, 4 AS entity_order, tb.uid, tb.entity_type
                FROM public.sync_tombstones tb
                JOIN public.category_memberships m
                  ON m.category_uid = tb.category_uid
                 AND m.account_id = public.app_current_account_id()
                WHERE tb.change_txid < ?::xid8
                  AND (
                      ?::boolean
                      OR (tb.change_txid, tb.change_seq) > (?::xid8, ?::bigint)
                      OR (m.joined_txid, m.joined_seq) > (?::xid8, ?::bigint)
                  )
                UNION ALL
                SELECT r.change_txid, r.change_seq, 5 AS entity_order, r.uid, r.entity_type
                FROM public.sync_scope_removals r
                JOIN public.category_memberships m
                  ON m.category_uid = r.category_uid
                 AND m.account_id = public.app_current_account_id()
                WHERE r.change_txid < ?::xid8
                  AND (
                      ?::boolean
                      OR (r.change_txid, r.change_seq) > (?::xid8, ?::bigint)
                      OR (m.joined_txid, m.joined_seq) > (?::xid8, ?::bigint)
                  )
                  AND NOT EXISTS (
                      SELECT 1 FROM public.sync_tasks t_live
                      WHERE r.entity_type = 'TASK' AND t_live.uid = r.uid
                  )
                  AND NOT EXISTS (
                      SELECT 1 FROM public.sync_tombstones tb_live
                      WHERE tb_live.uid = r.uid AND tb_live.entity_type = r.entity_type
                  )
            )
            SELECT change_txid::text, change_seq, entity_order, uid::text, entity_type
            FROM stream
            WHERE (
                ?::boolean IS NOT TRUE
                OR (change_txid, change_seq, entity_order, uid) > (?::xid8, ?::bigint, ?::int, ?::uuid)
            )
            ORDER BY change_txid ASC, change_seq ASC, entity_order ASC, uid ASC
            LIMIT ?
            """.trimIndent()
    }
}
