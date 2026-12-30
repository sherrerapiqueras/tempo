package com.mandrecode.tempo.features.sync.data.engine

import com.mandrecode.tempo.core.data.entity.CategoryEntity
import com.mandrecode.tempo.core.data.entity.SyncedRecordEntity
import com.mandrecode.tempo.core.data.entity.TaskEntity
import com.mandrecode.tempo.core.data.entity.TaskSectionEntity
import com.mandrecode.tempo.core.data.entity.TombstoneEntity
import com.mandrecode.tempo.core.domain.model.DEFAULT_INBOX_UID
import com.mandrecode.tempo.core.domain.model.DayOfWeek
import com.mandrecode.tempo.core.domain.model.MonthDayOption
import com.mandrecode.tempo.core.domain.model.Periodicity
import com.mandrecode.tempo.core.domain.model.Priority
import com.mandrecode.tempo.features.sync.data.diff.CategorySnapshot
import com.mandrecode.tempo.features.sync.data.diff.SyncJson
import com.mandrecode.tempo.features.sync.data.diff.TaskSectionSnapshot
import com.mandrecode.tempo.features.sync.data.diff.TaskSnapshot
import com.mandrecode.tempo.features.sync.data.mapper.SyncEntityTypeMapper
import com.mandrecode.tempo.features.sync.data.remote.CategoryRecordDto
import com.mandrecode.tempo.features.sync.data.remote.SyncRecordEnvelopeDto
import com.mandrecode.tempo.features.sync.data.remote.TaskRecordDto
import com.mandrecode.tempo.features.sync.data.remote.TaskSectionRecordDto
import com.mandrecode.tempo.features.sync.domain.model.SyncEntityType
import com.mandrecode.tempo.features.tasks.data.mapper.toDomain
import com.mandrecode.tempo.features.tasks.domain.model.Task
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject

/**
 * Applies canonical server [SyncRecordEnvelopeDto] upserts and tombstones inside an active
 * `sync_apply_guard` transaction (#294). Translates remote `uid` links to local Room IDs and
 * records synced tombstones so `SyncProvenanceStore` reflects server state accurately.
 */
internal class SyncRecordApplier(
    private val entityDaos: SyncEntityDaos,
    private val metaDaos: SyncMetaDaos,
) {
    suspend fun applyEnvelopes(
        envelopes: List<SyncRecordEnvelopeDto>,
        nowMs: Long,
        roleOverrides: Map<String, String> = emptyMap(),
    ): SyncPostCommitEffects {
        val v2Envelopes =
            envelopes.filter { envelope ->
                SyncEntityType.fromWireName(envelope.entityType)?.isSupportedInV2 == true
            }
        val upsertedTaskIds = linkedSetOf<Long>()
        val deletedTasks = mutableListOf<Task>()

        val upserts = v2Envelopes.filterNot { it.deleted }
        val deletes = v2Envelopes.filter { it.deleted }

        applyCategoryUpserts(upserts, nowMs, roleOverrides)
        applySectionUpserts(upserts, nowMs)
        resolveNextInstanceLinks(entityDaos, applyTaskUpserts(upserts, nowMs, upsertedTaskIds))
        deletes.forEach { envelope ->
            applyTombstone(
                uid = envelope.uid,
                wireEntityType = envelope.entityType,
                syncedDeletedAtMs = envelope.deletedAt ?: envelope.updatedAt,
                deletedTasks = deletedTasks,
            )
        }
        return SyncPostCommitEffects(upsertedTaskIds = upsertedTaskIds, deletedTasks = deletedTasks)
    }

    /**
     * Removes a revoked/left shared category and its children locally inside `sync_apply_guard`
     * without recording local tombstones, clearing `synced_records` and `pending_changes`, and
     * falling back `isDefault` to Inbox if needed (#298).
     */
    suspend fun removeRevokedCategoryLocally(
        uid: String,
        deletedTasks: MutableList<Task>,
    ) {
        val category = entityDaos.categoryDao.getCategoryByUid(uid)
        if (category != null) {
            val tasks = entityDaos.taskDao.getTasksByCategoryId(category.id)
            if (tasks.isNotEmpty()) {
                deletedTasks += tasks.map { it.toDomain() }
                tasks
                    .map { it.id }
                    .chunked(SQLITE_IN_CLAUSE_CHUNK_SIZE)
                    .forEach { chunk -> entityDaos.taskDao.clearNextInstanceIdReferencing(chunk) }
                entityDaos.taskDao.deleteTasksByCategoryId(category.id)
                tasks
                    .map { it.uid }
                    .chunked(SQLITE_IN_CLAUSE_CHUNK_SIZE)
                    .forEach { chunk ->
                        entityDaos.tombstoneDao.deleteByKeys(SyncEntityTypeMapper.TABLE_TASKS, chunk)
                        metaDaos.pendingChangeDao.deleteByKeys(SyncEntityTypeMapper.TABLE_TASKS, chunk)
                    }
                tasks.forEach { task -> metaDaos.syncedRecordDao.delete(task.uid, SyncEntityTypeMapper.TABLE_TASKS) }
            }
            val sections = entityDaos.taskSectionDao.getSectionsByCategorySync(category.id)
            if (sections.isNotEmpty()) {
                entityDaos.taskSectionDao.deleteSectionsByCategory(category.id)
                sections
                    .map { it.uid }
                    .chunked(SQLITE_IN_CLAUSE_CHUNK_SIZE)
                    .forEach { chunk ->
                        entityDaos.tombstoneDao.deleteByKeys(SyncEntityTypeMapper.TABLE_TASK_SECTIONS, chunk)
                        metaDaos.pendingChangeDao.deleteByKeys(SyncEntityTypeMapper.TABLE_TASK_SECTIONS, chunk)
                    }
                sections.forEach { section ->
                    metaDaos.syncedRecordDao.delete(section.uid, SyncEntityTypeMapper.TABLE_TASK_SECTIONS)
                }
            }
            entityDaos.categoryDao.deleteCategoryByUid(uid)
            if (category.isDefault) {
                val fallback =
                    entityDaos.categoryDao.getCategoryByUid(DEFAULT_INBOX_UID)
                        ?: entityDaos.categoryDao.getAllCategoriesSync().firstOrNull()
                if (fallback != null) {
                    entityDaos.categoryDao.setDefault(fallback.id)
                }
            }
        }
        entityDaos.tombstoneDao.deleteByKeys(SyncEntityTypeMapper.TABLE_CATEGORIES, listOf(uid))
        metaDaos.pendingChangeDao.deleteByKeys(SyncEntityTypeMapper.TABLE_CATEGORIES, listOf(uid))
        metaDaos.syncedRecordDao.delete(uid, SyncEntityTypeMapper.TABLE_CATEGORIES)
    }

    suspend fun applyTombstone(
        uid: String,
        wireEntityType: String,
        syncedDeletedAtMs: Long,
        deletedTasks: MutableList<Task>,
    ) {
        when (SyncEntityType.fromWireName(wireEntityType)) {
            SyncEntityType.CATEGORY -> deleteCategoryLocally(uid, syncedDeletedAtMs, deletedTasks)
            SyncEntityType.TASK_SECTION -> deleteSectionLocally(uid, syncedDeletedAtMs)
            SyncEntityType.TASK -> deleteTaskSubtreeLocally(uid, syncedDeletedAtMs, deletedTasks)
            else -> Unit
        }
    }

    suspend fun upsertSyncedRecordFromEnvelope(
        envelope: SyncRecordEnvelopeDto,
        nowMs: Long,
    ): Boolean {
        val roomTable = SyncEntityTypeMapper.toRoomTable(envelope.entityType)
        val snapshotJson = envelope.payload?.let { canonicalSnapshotJson(envelope.entityType, it) }
        val canSave = roomTable != null && snapshotJson != null
        if (canSave) {
            metaDaos.syncedRecordDao.upsert(
                SyncedRecordEntity(
                    uid = envelope.uid,
                    entityType = roomTable,
                    serverVersion = envelope.version,
                    lastSyncedSnapshotJson = snapshotJson,
                    syncedAt = nowMs,
                ),
            )
        }
        return canSave
    }

    private suspend fun applyCategoryUpserts(
        upserts: List<SyncRecordEnvelopeDto>,
        nowMs: Long,
        roleOverrides: Map<String, String>,
    ) {
        val categoryUpserts =
            upserts
                .filter { it.entityType == SyncEntityType.CATEGORY.name }
                .mapNotNull { env ->
                    decodePayload(env.payload, CategoryRecordDto.serializer())?.let { env to it }
                }
        if (categoryUpserts.isEmpty()) return
        val storedRoles = metaDaos.membershipDao.getAll().associate { it.categoryUid to it.role }
        categoryUpserts.forEach { (envelope, record) ->
            val existing = entityDaos.categoryDao.getCategoryByUid(envelope.uid)
            val effectiveRole = roleOverrides[envelope.uid] ?: storedRoles[envelope.uid]
            val preserveLocalRank = existing != null && effectiveRole != null && effectiveRole != ROLE_OWNER
            val entity = record.toCategoryEntity(envelope, existing, preserveLocalRank = preserveLocalRank)
            if (existing == null) {
                entityDaos.categoryDao.insertCategory(entity)
            } else {
                entityDaos.categoryDao.updateCategory(entity)
            }
            val snapshot =
                SyncJson.SNAPSHOT.encodeToString(
                    CategorySnapshot.serializer(),
                    CategorySnapshot.fromRecord(record),
                )
            metaDaos.syncedRecordDao.upsert(
                SyncedRecordEntity(
                    uid = envelope.uid,
                    entityType = SyncEntityTypeMapper.TABLE_CATEGORIES,
                    serverVersion = envelope.version,
                    lastSyncedSnapshotJson = snapshot,
                    syncedAt = nowMs,
                ),
            )
        }
    }

    private suspend fun applySectionUpserts(
        upserts: List<SyncRecordEnvelopeDto>,
        nowMs: Long,
    ) {
        upserts
            .filter { it.entityType == SyncEntityType.TASK_SECTION.name }
            .mapNotNull { env ->
                decodePayload(env.payload, TaskSectionRecordDto.serializer())?.let { env to it }
            }.forEach { (envelope, record) ->
                val category = entityDaos.categoryDao.getCategoryByUid(record.categoryUid)
                if (category != null) {
                    val existing = entityDaos.taskSectionDao.getSectionByUid(envelope.uid)
                    val entity = record.toSectionEntity(envelope, category.id, existing)
                    if (existing == null) {
                        entityDaos.taskSectionDao.insertSection(entity)
                    } else {
                        entityDaos.taskSectionDao.updateSection(entity)
                    }
                    val snapshot =
                        SyncJson.SNAPSHOT.encodeToString(
                            TaskSectionSnapshot.serializer(),
                            TaskSectionSnapshot.fromRecord(record),
                        )
                    metaDaos.syncedRecordDao.upsert(
                        SyncedRecordEntity(
                            uid = envelope.uid,
                            entityType = SyncEntityTypeMapper.TABLE_TASK_SECTIONS,
                            serverVersion = envelope.version,
                            lastSyncedSnapshotJson = snapshot,
                            syncedAt = nowMs,
                        ),
                    )
                }
            }
    }

    private suspend fun applyTaskUpserts(
        upserts: List<SyncRecordEnvelopeDto>,
        nowMs: Long,
        upsertedTaskIds: MutableSet<Long>,
    ): List<Pair<String, String?>> {
        val decoded =
            upserts
                .filter { it.entityType == SyncEntityType.TASK.name }
                .mapNotNull { env ->
                    decodePayload(env.payload, TaskRecordDto.serializer())?.let { env to it }
                }
        val nextLinks = mutableListOf<Pair<String, String?>>()
        topologicalOrderTasks(decoded).forEach { (envelope, record) ->
            val category = entityDaos.categoryDao.getCategoryByUid(record.categoryUid)
            if (category != null) {
                val localId = persistTask(envelope, record, category.id, nowMs)
                upsertedTaskIds += localId
                nextLinks += envelope.uid to record.nextInstanceUid
            }
        }
        return nextLinks
    }

    private suspend fun persistTask(
        envelope: SyncRecordEnvelopeDto,
        record: TaskRecordDto,
        categoryId: Long,
        nowMs: Long,
    ): Long {
        val sectionId = record.sectionUid?.let { entityDaos.taskSectionDao.getSectionByUid(it)?.id }
        val parentTaskId = record.parentTaskUid?.let { entityDaos.taskDao.getTaskByUid(it)?.id }
        val existing = entityDaos.taskDao.getTaskByUid(envelope.uid)
        val entity = record.toTaskEntity(envelope, categoryId, sectionId, parentTaskId, existing)
        val localId =
            if (existing == null) {
                entityDaos.taskDao.insertTask(entity)
            } else {
                entityDaos.taskDao.updateTask(entity)
                existing.id
            }
        val snapshot =
            SyncJson.SNAPSHOT.encodeToString(TaskSnapshot.serializer(), TaskSnapshot.fromRecord(record))
        metaDaos.syncedRecordDao.upsert(
            SyncedRecordEntity(
                uid = envelope.uid,
                entityType = SyncEntityTypeMapper.TABLE_TASKS,
                serverVersion = envelope.version,
                lastSyncedSnapshotJson = snapshot,
                syncedAt = nowMs,
            ),
        )
        return localId
    }

    private suspend fun deleteCategoryLocally(
        uid: String,
        deletedAtMs: Long,
        deletedTasks: MutableList<Task>,
    ) {
        val category = entityDaos.categoryDao.getCategoryByUid(uid)
        if (category != null) {
            val tasks = entityDaos.taskDao.getTasksByCategoryId(category.id)
            if (tasks.isNotEmpty()) {
                deletedTasks += tasks.map { it.toDomain() }
                tasks
                    .map { it.id }
                    .chunked(SQLITE_IN_CLAUSE_CHUNK_SIZE)
                    .forEach { chunk -> entityDaos.taskDao.clearNextInstanceIdReferencing(chunk) }
                entityDaos.taskDao.deleteTasksByCategoryId(category.id)
                tasks.forEach { task ->
                    recordSyncedTombstone(entityDaos, task.uid, SyncEntityTypeMapper.TABLE_TASKS, deletedAtMs)
                    metaDaos.syncedRecordDao.delete(task.uid, SyncEntityTypeMapper.TABLE_TASKS)
                }
            }
            val sections = entityDaos.taskSectionDao.getSectionsByCategorySync(category.id)
            if (sections.isNotEmpty()) {
                entityDaos.taskSectionDao.deleteSectionsByCategory(category.id)
                sections.forEach { section ->
                    recordSyncedTombstone(
                        entityDaos,
                        section.uid,
                        SyncEntityTypeMapper.TABLE_TASK_SECTIONS,
                        deletedAtMs,
                    )
                    metaDaos.syncedRecordDao.delete(section.uid, SyncEntityTypeMapper.TABLE_TASK_SECTIONS)
                }
            }
            entityDaos.categoryDao.deleteCategoryByUid(uid)
            if (category.isDefault) {
                val fallback =
                    entityDaos.categoryDao.getCategoryByUid(DEFAULT_INBOX_UID)
                        ?: entityDaos.categoryDao.getAllCategoriesSync().firstOrNull()
                if (fallback != null) {
                    entityDaos.categoryDao.setDefault(fallback.id)
                }
            }
        }
        recordSyncedTombstone(entityDaos, uid, SyncEntityTypeMapper.TABLE_CATEGORIES, deletedAtMs)
        metaDaos.syncedRecordDao.delete(uid, SyncEntityTypeMapper.TABLE_CATEGORIES)
    }

    private suspend fun deleteSectionLocally(
        uid: String,
        deletedAtMs: Long,
    ) {
        val section = entityDaos.taskSectionDao.getSectionByUid(uid)
        if (section != null) {
            entityDaos.taskDao.clearSection(section.id)
            entityDaos.taskSectionDao.deleteSectionByUid(uid)
        }
        recordSyncedTombstone(entityDaos, uid, SyncEntityTypeMapper.TABLE_TASK_SECTIONS, deletedAtMs)
        metaDaos.syncedRecordDao.delete(uid, SyncEntityTypeMapper.TABLE_TASK_SECTIONS)
    }

    private suspend fun deleteTaskSubtreeLocally(
        uid: String,
        deletedAtMs: Long,
        deletedTasks: MutableList<Task>,
    ) {
        val task = entityDaos.taskDao.getTaskByUid(uid)
        if (task != null) {
            val tree = entityDaos.taskDao.getTaskTrees(listOf(task.id))
            val ids = tree.map { it.id }
            deletedTasks += tree.map { it.toDomain() }
            if (ids.isNotEmpty()) {
                ids.chunked(SQLITE_IN_CLAUSE_CHUNK_SIZE).forEach { chunk ->
                    entityDaos.taskDao.clearNextInstanceIdReferencing(chunk)
                    entityDaos.taskDao.deleteTaskTrees(chunk)
                }
            }
            tree.forEach { node ->
                recordSyncedTombstone(entityDaos, node.uid, SyncEntityTypeMapper.TABLE_TASKS, deletedAtMs)
                metaDaos.syncedRecordDao.delete(node.uid, SyncEntityTypeMapper.TABLE_TASKS)
            }
        } else {
            recordSyncedTombstone(entityDaos, uid, SyncEntityTypeMapper.TABLE_TASKS, deletedAtMs)
            metaDaos.syncedRecordDao.delete(uid, SyncEntityTypeMapper.TABLE_TASKS)
        }
    }
}

internal suspend fun recordSyncedTombstone(
    entityDaos: SyncEntityDaos,
    uid: String,
    roomTable: String,
    deletedAtMs: Long,
) {
    val existing = entityDaos.tombstoneDao.get(uid, roomTable)
    entityDaos.tombstoneDao.upsert(
        TombstoneEntity(
            uid = uid,
            entityType = roomTable,
            deletedAt = existing?.deletedAt ?: deletedAtMs,
            syncedAt = deletedAtMs,
        ),
    )
}

private suspend fun resolveNextInstanceLinks(
    entityDaos: SyncEntityDaos,
    links: List<Pair<String, String?>>,
) {
    for ((taskUid, nextUid) in links) {
        val task = entityDaos.taskDao.getTaskByUid(taskUid)
        if (task != null) {
            val resolvedNextId = nextUid?.let { entityDaos.taskDao.getTaskByUid(it)?.id }
            if (task.nextInstanceId != resolvedNextId) {
                entityDaos.taskDao.updateTaskNextInstanceId(task.id, resolvedNextId)
            }
        }
    }
}

private const val ROLE_OWNER = "OWNER"

private fun CategoryRecordDto.toCategoryEntity(
    envelope: SyncRecordEnvelopeDto,
    existing: CategoryEntity?,
    preserveLocalRank: Boolean = false,
): CategoryEntity =
    CategoryEntity(
        id = existing?.id ?: 0L,
        name = name,
        color = color,
        icon = icon,
        isDefault = existing?.isDefault ?: false,
        rank = if (preserveLocalRank && existing != null) existing.rank else rank,
        sectionsEnabled = sectionsEnabled,
        uid = envelope.uid,
        createdAt = existing?.createdAt ?: createdAt,
        updatedAt = envelope.updatedAt,
    )

private fun TaskSectionRecordDto.toSectionEntity(
    envelope: SyncRecordEnvelopeDto,
    categoryId: Long,
    existing: TaskSectionEntity?,
): TaskSectionEntity =
    TaskSectionEntity(
        id = existing?.id ?: 0L,
        categoryId = categoryId,
        name = name,
        rank = rank,
        uid = envelope.uid,
        createdAt = existing?.createdAt ?: createdAt,
        updatedAt = envelope.updatedAt,
    )

private fun TaskRecordDto.toTaskEntity(
    envelope: SyncRecordEnvelopeDto,
    categoryId: Long,
    sectionId: Long?,
    parentTaskId: Long?,
    existing: TaskEntity?,
): TaskEntity =
    TaskEntity(
        id = existing?.id ?: 0L,
        title = title,
        description = description,
        isCompleted = isCompleted,
        categoryId = categoryId,
        priority = parseEnum<Priority>(priority),
        reminderDate = parseLocalDateTime(reminderDate),
        periodicity = parseEnum<Periodicity>(periodicity),
        periodicityInterval = periodicityInterval,
        repeatDays =
            repeatDays
                ?.mapNotNull(DayOfWeek::fromValue)
                ?.toSet()
                ?.takeIf { it.isNotEmpty() },
        monthDayOption = parseEnum<MonthDayOption>(monthDayOption),
        periodicityEndDate = parseLocalDate(periodicityEndDate),
        parentTaskId = parentTaskId,
        rank = rank,
        completedAt = parseLocalDateTime(completedAt),
        nextInstanceId = existing?.nextInstanceId,
        spawnEpoch = spawnEpoch,
        sectionId = sectionId,
        uid = envelope.uid,
        createdAt = existing?.createdAt ?: createdAt,
        updatedAt = envelope.updatedAt,
    )

private const val SQLITE_IN_CLAUSE_CHUNK_SIZE = 500

private inline fun <reified T : Enum<T>> parseEnum(raw: String?): T? {
    if (raw == null) return null
    return runCatching { enumValueOf<T>(raw) }.getOrNull()
}

private fun parseLocalDateTime(raw: String?): LocalDateTime? {
    if (raw == null) return null
    return runCatching { LocalDateTime.parse(raw) }.getOrNull()
}

private fun parseLocalDate(raw: String?): LocalDate? {
    if (raw == null) return null
    return runCatching { LocalDate.parse(raw) }.getOrNull()
}

private fun topologicalOrderTasks(
    items: List<Pair<SyncRecordEnvelopeDto, TaskRecordDto>>,
): List<Pair<SyncRecordEnvelopeDto, TaskRecordDto>> {
    val byUid = items.associateBy { it.first.uid }
    val result = mutableListOf<Pair<SyncRecordEnvelopeDto, TaskRecordDto>>()
    val remaining = items.toMutableList()
    while (remaining.isNotEmpty()) {
        val ready =
            remaining.filter { (_, rec) ->
                val parent = rec.parentTaskUid
                parent == null || parent !in byUid || result.any { it.first.uid == parent }
            }
        if (ready.isEmpty()) {
            result += remaining
            remaining.clear()
        } else {
            result += ready
            remaining.removeAll(ready.toSet())
        }
    }
    return result
}

private fun canonicalSnapshotJson(
    wireType: String,
    payload: JsonObject,
): String? =
    when (SyncEntityType.fromWireName(wireType)) {
        SyncEntityType.CATEGORY -> {
            decodePayload(payload, CategoryRecordDto.serializer())?.let {
                SyncJson.SNAPSHOT.encodeToString(CategorySnapshot.serializer(), CategorySnapshot.fromRecord(it))
            }
        }

        SyncEntityType.TASK_SECTION -> {
            decodePayload(payload, TaskSectionRecordDto.serializer())?.let {
                SyncJson.SNAPSHOT.encodeToString(
                    TaskSectionSnapshot.serializer(),
                    TaskSectionSnapshot.fromRecord(it),
                )
            }
        }

        SyncEntityType.TASK -> {
            decodePayload(payload, TaskRecordDto.serializer())?.let {
                SyncJson.SNAPSHOT.encodeToString(TaskSnapshot.serializer(), TaskSnapshot.fromRecord(it))
            }
        }

        else -> {
            null
        }
    }

private fun <T> decodePayload(
    payload: JsonObject?,
    serializer: KSerializer<T>,
): T? =
    if (payload == null) {
        null
    } else {
        try {
            SyncJson.SNAPSHOT.decodeFromJsonElement(serializer, payload)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
