package com.mandrecode.tempo.backend.features.sync.data.repository

import com.mandrecode.tempo.backend.features.sync.data.repository.SyncRowMappers.toCategory
import com.mandrecode.tempo.backend.features.sync.data.repository.SyncRowMappers.toScopeRemoval
import com.mandrecode.tempo.backend.features.sync.data.repository.SyncRowMappers.toSection
import com.mandrecode.tempo.backend.features.sync.data.repository.SyncRowMappers.toTask
import com.mandrecode.tempo.backend.features.sync.data.repository.SyncRowMappers.toTombstone
import com.mandrecode.tempo.backend.features.sync.data.table.SyncCategoriesTable
import com.mandrecode.tempo.backend.features.sync.data.table.SyncScopeRemovalsTable
import com.mandrecode.tempo.backend.features.sync.data.table.SyncTaskSectionsTable
import com.mandrecode.tempo.backend.features.sync.data.table.SyncTasksTable
import com.mandrecode.tempo.backend.features.sync.data.table.SyncTombstonesTable
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncCategory
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncCursorPayload
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncEntityType
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPulledItem
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncScopeRemoval
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTask
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTaskSection
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTombstone
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.util.UUID

private typealias StreamKey = PostgresSyncQueryRepository.StreamRowKey

/**
 * Batch-hydrates ordered stream keys returned by `UNIFIED_PULL_STREAM_SQL` while preserving order.
 */
internal object SyncPullHydrator {
    fun buildIdleCursor(
        ceilingTxid: String,
        issuedAtMs: Long,
    ): SyncCursorPayload {
        val ceiling = ceilingTxid.toULong()
        return if (ceiling == 0UL) {
            SyncCursorPayload(baseTxid = "0", baseSeq = 0L, issuedAtMs = issuedAtMs)
        } else {
            SyncCursorPayload(
                baseTxid = (ceiling - 1UL).toString(),
                baseSeq = Long.MAX_VALUE,
                issuedAtMs = issuedAtMs,
            )
        }
    }

    fun hydrate(keys: List<PostgresSyncQueryRepository.StreamRowKey>): List<SyncPulledItem> {
        if (keys.isEmpty()) return emptyList()
        val categories = loadCategoriesByUid(keys)
        val sections = loadSectionsByUid(keys)
        val tasks = loadTasksByUid(keys)
        val tombstones = loadTombstonesByKey(keys)
        val removals = loadScopeRemovalsByKey(keys)
        return keys.mapNotNull { key ->
            when (key.entityOrder) {
                SyncEntityType.CATEGORY.pageOrder -> {
                    categories[key.uid]?.let(SyncPulledItem::Category)
                }

                SyncEntityType.TASK_SECTION.pageOrder -> {
                    sections[key.uid]?.let(SyncPulledItem::Section)
                }

                SyncEntityType.TASK.pageOrder -> {
                    tasks[key.uid]?.let(SyncPulledItem::Task)
                }

                SyncEntityType.TOMBSTONE_PAGE_ORDER -> {
                    tombstones[key.uid to key.entityType]?.let(SyncPulledItem::Tombstone)
                }

                SyncEntityType.SCOPE_REMOVAL_PAGE_ORDER -> {
                    removals[Triple(key.uid, key.entityType, key.seq)]?.let(SyncPulledItem::ScopeRemoval)
                }

                else -> {
                    null
                }
            }
        }
    }

    private fun loadCategoriesByUid(keys: List<PostgresSyncQueryRepository.StreamRowKey>): Map<UUID, SyncCategory> {
        val uids = keys.filter { it.entityOrder == SyncEntityType.CATEGORY.pageOrder }.map { it.uid }
        return if (uids.isEmpty()) {
            emptyMap()
        } else {
            SyncCategoriesTable
                .selectAll()
                .where { SyncCategoriesTable.uid inList uids }
                .associate { row -> row[SyncCategoriesTable.uid] to row.toCategory() }
        }
    }

    private fun loadSectionsByUid(keys: List<PostgresSyncQueryRepository.StreamRowKey>): Map<UUID, SyncTaskSection> {
        val uids = keys.filter { it.entityOrder == SyncEntityType.TASK_SECTION.pageOrder }.map { it.uid }
        return if (uids.isEmpty()) {
            emptyMap()
        } else {
            SyncTaskSectionsTable
                .selectAll()
                .where { SyncTaskSectionsTable.uid inList uids }
                .associate { row -> row[SyncTaskSectionsTable.uid] to row.toSection() }
        }
    }

    private fun loadTasksByUid(keys: List<PostgresSyncQueryRepository.StreamRowKey>): Map<UUID, SyncTask> {
        val uids = keys.filter { it.entityOrder == SyncEntityType.TASK.pageOrder }.map { it.uid }
        return if (uids.isEmpty()) {
            emptyMap()
        } else {
            SyncTasksTable
                .selectAll()
                .where { SyncTasksTable.uid inList uids }
                .associate { row -> row[SyncTasksTable.uid] to row.toTask() }
        }
    }

    private fun loadTombstonesByKey(keys: List<StreamKey>): Map<Pair<UUID, SyncEntityType>, SyncTombstone> {
        val uids = keys.filter { it.entityOrder == SyncEntityType.TOMBSTONE_PAGE_ORDER }.map { it.uid }
        return if (uids.isEmpty()) {
            emptyMap()
        } else {
            SyncTombstonesTable
                .selectAll()
                .where { SyncTombstonesTable.uid inList uids }
                .map { it.toTombstone() }
                .associateBy { it.uid to it.entityType }
        }
    }

    private fun loadScopeRemovalsByKey(
        keys: List<PostgresSyncQueryRepository.StreamRowKey>,
    ): Map<Triple<UUID, SyncEntityType, Long>, SyncScopeRemoval> {
        val uids =
            keys
                .filter { it.entityOrder == SyncEntityType.SCOPE_REMOVAL_PAGE_ORDER }
                .map { it.uid }
        return if (uids.isEmpty()) {
            emptyMap()
        } else {
            SyncScopeRemovalsTable
                .selectAll()
                .where { SyncScopeRemovalsTable.uid inList uids }
                .map { it.toScopeRemoval() }
                .associateBy { Triple(it.uid, it.entityType, it.change.seq) }
        }
    }
}
