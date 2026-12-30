package com.mandrecode.tempo.features.sync.data.engine

import com.mandrecode.tempo.core.data.entity.CategoryEntity
import com.mandrecode.tempo.core.data.entity.PendingChangeEntity
import com.mandrecode.tempo.core.data.entity.SyncApplyGuardEntity
import com.mandrecode.tempo.core.data.entity.SyncFullResyncStagingEntity
import com.mandrecode.tempo.core.data.entity.SyncInFlightBatchEntity
import com.mandrecode.tempo.core.data.entity.SyncStateEntity
import com.mandrecode.tempo.core.data.entity.SyncedCategoryMembershipEntity
import com.mandrecode.tempo.core.data.entity.SyncedRecordEntity
import com.mandrecode.tempo.core.data.entity.TaskEntity
import com.mandrecode.tempo.core.data.entity.TaskSectionEntity
import com.mandrecode.tempo.core.data.entity.TombstoneEntity
import com.mandrecode.tempo.core.data.local.dao.CategoryDao
import com.mandrecode.tempo.core.data.local.dao.PendingChangeDao
import com.mandrecode.tempo.core.data.local.dao.SyncApplyGuardDao
import com.mandrecode.tempo.core.data.local.dao.SyncFullResyncStagingDao
import com.mandrecode.tempo.core.data.local.dao.SyncInFlightBatchDao
import com.mandrecode.tempo.core.data.local.dao.SyncStateDao
import com.mandrecode.tempo.core.data.local.dao.SyncedCategoryMembershipDao
import com.mandrecode.tempo.core.data.local.dao.SyncedRecordDao
import com.mandrecode.tempo.core.data.local.dao.TaskDao
import com.mandrecode.tempo.core.data.local.dao.TaskSectionDao
import com.mandrecode.tempo.core.data.local.dao.TombstoneDao
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * Stateful in-memory fake database backing [SyncEntityDaos] and [SyncMetaDaos] for JVM tests.
 * Supports verifying `sync_apply_guard` activation, real rollback semantics, and process-death
 * survival across newly instantiated [SyncEngineImpl] instances.
 */
class FakeSyncDatabase {
    var categories = linkedMapOf<Long, CategoryEntity>()
    var sections = linkedMapOf<Long, TaskSectionEntity>()
    var tasks = linkedMapOf<Long, TaskEntity>()
    var tombstones = linkedMapOf<Pair<String, String>, TombstoneEntity>()
    var pendingChanges = linkedMapOf<Pair<String, String>, PendingChangeEntity>()
    var syncedRecords = linkedMapOf<Pair<String, String>, SyncedRecordEntity>()
    var memberships = linkedMapOf<String, SyncedCategoryMembershipEntity>()
    val syncStateFlow = MutableStateFlow<SyncStateEntity?>(null)
    val pendingCountFlow = MutableStateFlow(0)
    var inFlightBatch: SyncInFlightBatchEntity? = null
    var staging = linkedMapOf<Pair<String, String>, SyncFullResyncStagingEntity>()
    var applyGuardEnabled: Boolean = false
    var nextCatId: Long = 1L
    var nextSecId: Long = 1L
    var nextTaskId: Long = 1L
    var nextSeq: Long = 1L
    var throwOnCategoryInsert: RuntimeException? = null
    val guardActiveDuringWrites = mutableListOf<Boolean>()

    val txRunner =
        object : SyncTransactionRunner {
            override suspend fun <R> runInTransaction(block: suspend () -> R): R {
                val snapshot = capture()
                return try {
                    block()
                } catch (t: Throwable) {
                    restore(snapshot)
                    throw t
                }
            }
        }

    val categoryDao: CategoryDao =
        mockk(relaxed = true) {
            coEvery { getAllCategoriesSync() } answers { categories.values.sortedBy { it.id } }
            coEvery { getCategoryByUid(any()) } answers {
                val uid = firstArg<String>()
                categories.values.firstOrNull { it.uid == uid }
            }
            coEvery { insertCategory(any()) } answers {
                throwOnCategoryInsert?.let { throw it }
                guardActiveDuringWrites += applyGuardEnabled
                val raw = firstArg<CategoryEntity>()
                val id = if (raw.id == 0L) nextCatId++ else raw.id
                val stored = raw.copy(id = id)
                categories[id] = stored
                id
            }
            coEvery { updateCategory(any()) } answers {
                guardActiveDuringWrites += applyGuardEnabled
                val raw = firstArg<CategoryEntity>()
                categories[raw.id] = raw
            }
            coEvery { deleteCategoryByUid(any()) } answers {
                guardActiveDuringWrites += applyGuardEnabled
                val uid = firstArg<String>()
                categories.entries.removeAll { it.value.uid == uid }
            }
            coEvery { setDefault(any()) } answers {
                guardActiveDuringWrites += applyGuardEnabled
                val id = firstArg<Long>()
                categories[id]?.let { categories[id] = it.copy(isDefault = true) }
            }
        }

    val taskSectionDao: TaskSectionDao =
        mockk(relaxed = true) {
            coEvery { getAllSectionsSync() } answers { sections.values.sortedBy { it.id } }
            coEvery { getSectionsByCategorySync(any()) } answers {
                val catId = firstArg<Long>()
                sections.values.filter { it.categoryId == catId }.sortedBy { it.id }
            }
            coEvery { getSectionByUid(any()) } answers {
                val uid = firstArg<String>()
                sections.values.firstOrNull { it.uid == uid }
            }
            coEvery { insertSection(any()) } answers {
                guardActiveDuringWrites += applyGuardEnabled
                val raw = firstArg<TaskSectionEntity>()
                val id = if (raw.id == 0L) nextSecId++ else raw.id
                sections[id] = raw.copy(id = id)
                id
            }
            coEvery { updateSection(any()) } answers {
                guardActiveDuringWrites += applyGuardEnabled
                val raw = firstArg<TaskSectionEntity>()
                sections[raw.id] = raw
            }
            coEvery { deleteSectionByUid(any()) } answers {
                guardActiveDuringWrites += applyGuardEnabled
                val uid = firstArg<String>()
                sections.entries.removeAll { it.value.uid == uid }
            }
            coEvery { deleteSectionsByCategory(any()) } answers {
                val catId = firstArg<Long>()
                sections.entries.removeAll { it.value.categoryId == catId }
            }
        }

    val taskDao: TaskDao =
        mockk(relaxed = true) {
            coEvery { getAllTasksSync() } answers { tasks.values.sortedBy { it.id } }
            coEvery { getTasksByIds(any()) } answers {
                val ids = firstArg<List<Long>>().toSet()
                tasks.values.filter { it.id in ids }
            }
            coEvery { getTasksByCategoryId(any()) } answers {
                val catId = firstArg<Long>()
                tasks.values.filter { it.categoryId == catId }
            }
            coEvery { getTaskByUid(any()) } answers {
                val uid = firstArg<String>()
                tasks.values.firstOrNull { it.uid == uid }
            }
            coEvery { getTaskTrees(any()) } answers {
                val rootIds = firstArg<List<Long>>()
                collectTree(rootIds)
            }
            coEvery { insertTask(any()) } answers {
                guardActiveDuringWrites += applyGuardEnabled
                val raw = firstArg<TaskEntity>()
                val id = if (raw.id == 0L) nextTaskId++ else raw.id
                tasks[id] = raw.copy(id = id)
                id
            }
            coEvery { updateTask(any()) } answers {
                guardActiveDuringWrites += applyGuardEnabled
                val raw = firstArg<TaskEntity>()
                tasks[raw.id] = raw
            }
            coEvery { updateTaskNextInstanceId(any(), any()) } answers {
                val id = firstArg<Long>()
                val nextId = secondArg<Long?>()
                tasks[id]?.let { tasks[id] = it.copy(nextInstanceId = nextId) }
            }
            coEvery { clearSection(any()) } answers {
                val secId = firstArg<Long>()
                tasks.replaceAll { _, task -> if (task.sectionId == secId) task.copy(sectionId = null) else task }
            }
            coEvery { clearNextInstanceIdReferencing(any()) } answers {
                val targetIds = firstArg<List<Long>>().toSet()
                tasks.replaceAll { _, task ->
                    if (task.nextInstanceId in targetIds) task.copy(nextInstanceId = null) else task
                }
            }
            coEvery { deleteTasksByCategoryId(any()) } answers {
                val catId = firstArg<Long>()
                tasks.entries.removeAll { it.value.categoryId == catId }
            }
            coEvery { deleteTaskTrees(any()) } answers {
                val rootIds = firstArg<List<Long>>()
                val toDelete = collectTree(rootIds).map { it.id }.toSet()
                tasks.entries.removeAll { it.key in toDelete }
            }
        }

    val tombstoneDao: TombstoneDao =
        mockk(relaxed = true) {
            coEvery { getAll() } answers { tombstones.values.toList() }
            coEvery { get(any(), any()) } answers { tombstones[firstArg<String>() to secondArg()] }
            coEvery { upsert(any()) } answers {
                val row = firstArg<TombstoneEntity>()
                tombstones[row.uid to row.entityType] = row
            }
            coEvery { clearAllSyncedAt() } answers {
                tombstones.replaceAll { _, row -> row.copy(syncedAt = null) }
            }
            coEvery { deleteByKeys(any(), any()) } answers {
                val entityType = firstArg<String>()
                val uids = secondArg<List<String>>().toSet()
                tombstones.entries.removeAll { (k, _) -> k.second == entityType && k.first in uids }
            }
        }

    val pendingChangeDao: PendingChangeDao =
        mockk(relaxed = true) {
            coEvery { getAll() } answers { pendingChanges.values.sortedBy { it.seq } }
            coEvery { get(any(), any()) } answers { pendingChanges[firstArg<String>() to secondArg()] }
            every { observeCount() } returns pendingCountFlow
            coEvery { acknowledge(any(), any(), any()) } answers {
                val uid = firstArg<String>()
                val entityType = secondArg<String>()
                val seq = thirdArg<Long>()
                val key = uid to entityType
                val existing = pendingChanges[key]
                if (existing != null && existing.seq == seq) {
                    pendingChanges.remove(key)
                    pendingCountFlow.value = pendingChanges.size
                    1
                } else {
                    0
                }
            }
            coEvery { deleteByKeys(any(), any()) } answers {
                val entityType = firstArg<String>()
                val uids = secondArg<List<String>>().toSet()
                pendingChanges.entries.removeAll { (k, _) -> k.second == entityType && k.first in uids }
                pendingCountFlow.value = pendingChanges.size
            }
        }

    val syncedRecordDao: SyncedRecordDao =
        mockk(relaxed = true) {
            coEvery { getAll() } answers { syncedRecords.values.toList() }
            coEvery { get(any(), any()) } answers { syncedRecords[firstArg<String>() to secondArg()] }
            coEvery { exists(any(), any()) } answers { (firstArg<String>() to secondArg<String>()) in syncedRecords }
            coEvery { upsert(any()) } answers {
                val rec = firstArg<SyncedRecordEntity>()
                syncedRecords[rec.uid to rec.entityType] = rec
            }
            coEvery { upsertAll(any()) } answers {
                firstArg<List<SyncedRecordEntity>>().forEach { syncedRecords[it.uid to it.entityType] = it }
            }
            coEvery { delete(any(), any()) } answers {
                syncedRecords.remove(firstArg<String>() to secondArg())
            }
            coEvery { deleteByUids(any(), any()) } answers {
                val entityType = firstArg<String>()
                val uids = secondArg<List<String>>().toSet()
                syncedRecords.entries.removeAll { (k, _) -> k.second == entityType && k.first in uids }
            }
            coEvery { deleteAll() } answers { syncedRecords.clear() }
        }

    val membershipDao: SyncedCategoryMembershipDao =
        mockk(relaxed = true) {
            coEvery { getAll() } answers { memberships.values.toList() }
            every { observeAll() } answers { syncStateFlow.map { memberships.values.toList() } }
            coEvery { upsertAll(any()) } answers {
                firstArg<List<SyncedCategoryMembershipEntity>>().forEach { memberships[it.categoryUid] = it }
            }
            coEvery { deleteAll() } answers { memberships.clear() }
            coEvery { replaceAll(any()) } answers {
                memberships.clear()
                firstArg<List<SyncedCategoryMembershipEntity>>().forEach { memberships[it.categoryUid] = it }
            }
        }

    val syncStateDao: SyncStateDao =
        mockk(relaxed = true) {
            every { observe() } returns syncStateFlow
            coEvery { get() } answers { syncStateFlow.value }
            coEvery { upsert(any()) } answers { syncStateFlow.value = firstArg() }
            coEvery { deleteAll() } answers { syncStateFlow.value = null }
        }

    val inFlightBatchDao: SyncInFlightBatchDao =
        mockk(relaxed = true) {
            coEvery { get() } answers { inFlightBatch }
            coEvery { upsert(any()) } answers { inFlightBatch = firstArg() }
            coEvery { deleteAll() } answers { inFlightBatch = null }
        }

    val stagingDao: SyncFullResyncStagingDao =
        mockk(relaxed = true) {
            coEvery { getAll() } answers { staging.values.toList() }
            coEvery { upsertAll(any()) } answers {
                firstArg<List<SyncFullResyncStagingEntity>>().forEach { staging[it.uid to it.entityType] = it }
            }
            coEvery { deleteAll() } answers { staging.clear() }
        }

    val applyGuardDao: SyncApplyGuardDao =
        mockk(relaxed = true) {
            coEvery { enable(any()) } answers { applyGuardEnabled = true }
            coEvery { disable() } answers { applyGuardEnabled = false }
        }

    val entityDaos = SyncEntityDaos(categoryDao, taskSectionDao, taskDao, tombstoneDao)
    val metaDaos =
        SyncMetaDaos(
            syncStateDao = syncStateDao,
            membershipDao = membershipDao,
            syncedRecordDao = syncedRecordDao,
            pendingChangeDao = pendingChangeDao,
            inFlightBatchDao = inFlightBatchDao,
            stagingDao = stagingDao,
            applyGuardDao = applyGuardDao,
        )

    fun putPending(
        uid: String,
        entityType: String,
        operation: String,
        changedAt: Long = 100L,
    ): PendingChangeEntity {
        val row =
            PendingChangeEntity(
                seq = nextSeq++,
                uid = uid,
                entityType = entityType,
                operation = operation,
                changedAt = changedAt,
            )
        pendingChanges[uid to entityType] = row
        pendingCountFlow.value = pendingChanges.size
        return row
    }

    private fun collectTree(rootIds: List<Long>): List<TaskEntity> {
        val result = mutableListOf<TaskEntity>()
        val queue = ArrayDeque(rootIds)
        val seen = mutableSetOf<Long>()
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            if (seen.add(id)) {
                tasks[id]?.let { task ->
                    result += task
                    tasks.values.filter { it.parentTaskId == id }.forEach { queue.addLast(it.id) }
                }
            }
        }
        return result
    }

    private data class Snapshot(
        val categories: LinkedHashMap<Long, CategoryEntity>,
        val sections: LinkedHashMap<Long, TaskSectionEntity>,
        val tasks: LinkedHashMap<Long, TaskEntity>,
        val tombstones: LinkedHashMap<Pair<String, String>, TombstoneEntity>,
        val pending: LinkedHashMap<Pair<String, String>, PendingChangeEntity>,
        val synced: LinkedHashMap<Pair<String, String>, SyncedRecordEntity>,
        val memberships: LinkedHashMap<String, SyncedCategoryMembershipEntity>,
        val syncState: SyncStateEntity?,
        val inFlight: SyncInFlightBatchEntity?,
        val staging: LinkedHashMap<Pair<String, String>, SyncFullResyncStagingEntity>,
        val guard: Boolean,
    )

    private fun capture() =
        Snapshot(
            categories = LinkedHashMap(categories),
            sections = LinkedHashMap(sections),
            tasks = LinkedHashMap(tasks),
            tombstones = LinkedHashMap(tombstones),
            pending = LinkedHashMap(pendingChanges),
            synced = LinkedHashMap(syncedRecords),
            memberships = LinkedHashMap(memberships),
            syncState = syncStateFlow.value,
            inFlight = inFlightBatch,
            staging = LinkedHashMap(staging),
            guard = applyGuardEnabled,
        )

    private fun restore(s: Snapshot) {
        categories = s.categories
        sections = s.sections
        tasks = s.tasks
        tombstones = s.tombstones
        pendingChanges = s.pending
        pendingCountFlow.value = pendingChanges.size
        syncedRecords = s.synced
        memberships = s.memberships
        syncStateFlow.value = s.syncState
        inFlightBatch = s.inFlight
        staging = s.staging
        applyGuardEnabled = s.guard
    }
}
