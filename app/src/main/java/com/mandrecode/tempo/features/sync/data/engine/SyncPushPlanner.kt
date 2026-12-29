package com.mandrecode.tempo.features.sync.data.engine

import com.mandrecode.tempo.core.data.entity.CategoryEntity
import com.mandrecode.tempo.core.data.entity.PendingChangeEntity
import com.mandrecode.tempo.core.data.entity.SyncedCategoryMembershipEntity
import com.mandrecode.tempo.core.data.entity.SyncedRecordEntity
import com.mandrecode.tempo.core.data.entity.TaskEntity
import com.mandrecode.tempo.core.data.entity.TaskSectionEntity
import com.mandrecode.tempo.core.data.entity.TombstoneEntity
import com.mandrecode.tempo.core.domain.model.DEFAULT_INBOX_UID
import com.mandrecode.tempo.features.sync.data.diff.CategorySnapshot
import com.mandrecode.tempo.features.sync.data.diff.SparsePatchBuilder
import com.mandrecode.tempo.features.sync.data.diff.SyncJson
import com.mandrecode.tempo.features.sync.data.diff.TaskSectionSnapshot
import com.mandrecode.tempo.features.sync.data.diff.TaskSnapshot
import com.mandrecode.tempo.features.sync.data.mapper.SyncEntityTypeMapper
import com.mandrecode.tempo.features.sync.data.remote.SyncPushMutationDto
import com.mandrecode.tempo.features.sync.data.remote.SyncPushOperationDto
import com.mandrecode.tempo.features.sync.domain.model.SyncCategoryRole
import com.mandrecode.tempo.features.sync.domain.model.SyncEntityType
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject

/** Journal reference carried alongside a mutation inside `sync_in_flight_batch.entriesJson`. */
@Serializable
data class PushedJournalEntry(
    val uid: String,
    val roomEntityType: String,
    val seq: Long?,
    val operation: SyncPushOperationDto,
    val clientUpdatedAt: Long,
)

/** A planned mutation paired with its journal metadata. */
data class PlannedMutation(
    val mutation: SyncPushMutationDto,
    val entry: PushedJournalEntry,
    val orderBucket: Int,
    val depth: Int = 0,
    val tieSeq: Long = Long.MAX_VALUE,
)

/** A journal row excluded from push by the 2.0 sync boundary or zero-diff check. */
data class SkippedJournalEntry(
    val uid: String,
    val entityType: String,
    val seq: Long,
)

/** Full snapshot of local state consumed by [SyncPushPlanner]. */
data class PushPlanningState(
    val pendingChanges: List<PendingChangeEntity>,
    val memberships: List<SyncedCategoryMembershipEntity>,
    val syncedRecords: List<SyncedRecordEntity>,
    val tombstones: List<TombstoneEntity>,
    val categories: List<CategoryEntity>,
    val sections: List<TaskSectionEntity>,
    val tasks: List<TaskEntity>,
)

data class PushPlan(
    val mutations: List<PlannedMutation>,
    val skippedEntries: List<SkippedJournalEntry>,
)

/**
 * Pure-Kotlin planner enforcing `docs/design/sync-boundary.md` and
 * `docs/design/conflict-resolution.md` when draining `pending_changes` (#294).
 */
class SyncPushPlanner {
    fun plan(state: PushPlanningState): PushPlan {
        val context = PlanningContext.from(state)
        val skipped = mutableListOf<SkippedJournalEntry>()
        val plannedByKey = linkedMapOf<Pair<String, String>, PlannedMutation>()

        for (change in state.pendingChanges) {
            planSingleChange(change, context, plannedByKey, skipped)
        }

        val ordered =
            plannedByKey.values.sortedWith(
                compareBy<PlannedMutation>({ it.orderBucket }, { it.depth }, { it.tieSeq }),
            )
        return PushPlan(mutations = ordered, skippedEntries = skipped)
    }

    private fun planSingleChange(
        change: PendingChangeEntity,
        ctx: PlanningContext,
        plannedByKey: MutableMap<Pair<String, String>, PlannedMutation>,
        skipped: MutableList<SkippedJournalEntry>,
    ) {
        val entityType = SyncEntityTypeMapper.fromRoomTable(change.entityType)
        when {
            entityType == null || change.uid == DEFAULT_INBOX_UID -> {
                skipped += change.toSkipped()
            }

            change.operation == PendingChangeEntity.OPERATION_DELETE -> {
                planDelete(change, entityType, ctx, plannedByKey, skipped)
            }

            change.operation == PendingChangeEntity.OPERATION_UPSERT -> {
                planUpsert(change, entityType, ctx, plannedByKey, skipped)
            }

            else -> {
                skipped += change.toSkipped()
            }
        }
    }

    private fun planDelete(
        change: PendingChangeEntity,
        entityType: SyncEntityType,
        ctx: PlanningContext,
        plannedByKey: MutableMap<Pair<String, String>, PlannedMutation>,
        skipped: MutableList<SkippedJournalEntry>,
    ) {
        val key = change.uid to change.entityType
        val synced = ctx.syncedByKey[key]
        if (synced == null) {
            // Tombstone provenance: never leak deletions for rows unknown to the server.
            skipped += change.toSkipped()
            return
        }
        val syncedCatUid = syncedCategoryUid(entityType, synced)
        val role = syncedCatUid?.let(ctx.rolesByCategoryUid::get)
        val canWrite =
            if (entityType == SyncEntityType.CATEGORY) role?.canWriteCategory else role?.canWriteChildren
        if (role != null && canWrite != true) {
            skipped += change.toSkipped()
            return
        }
        val deletedAt = ctx.tombstoneByKey[key]?.deletedAt ?: change.changedAt
        plannedByKey[key] =
            deleteMutation(
                uid = change.uid,
                roomTable = change.entityType,
                entityType = entityType,
                seq = change.seq,
                serverVersion = synced.serverVersion,
                clientUpdatedAt = deletedAt,
            )
    }

    private fun planUpsert(
        change: PendingChangeEntity,
        entityType: SyncEntityType,
        ctx: PlanningContext,
        plannedByKey: MutableMap<Pair<String, String>, PlannedMutation>,
        skipped: MutableList<SkippedJournalEntry>,
    ) {
        when (entityType) {
            SyncEntityType.CATEGORY -> planCategoryUpsert(change, ctx, plannedByKey, skipped)
            SyncEntityType.TASK_SECTION -> planSectionUpsert(change, ctx, plannedByKey, skipped)
            SyncEntityType.TASK -> planTaskUpsert(change, ctx, plannedByKey, skipped)
            else -> skipped += change.toSkipped()
        }
    }

    private fun planCategoryUpsert(
        change: PendingChangeEntity,
        ctx: PlanningContext,
        plannedByKey: MutableMap<Pair<String, String>, PlannedMutation>,
        skipped: MutableList<SkippedJournalEntry>,
    ) {
        val category = ctx.categoryByUid[change.uid]
        if (category == null) {
            planDelete(change, SyncEntityType.CATEGORY, ctx, plannedByKey, skipped)
            return
        }
        val role = ctx.rolesByCategoryUid[change.uid]
        val synced = ctx.syncedByKey[change.uid to change.entityType]
        if (synced == null || role?.canWriteCategory != true) {
            // Backend rejects category creation via push; only OWNER updates existing shared categories.
            skipped += change.toSkipped()
            return
        }
        val previous = decodeSnapshot(synced.lastSyncedSnapshotJson, CategorySnapshot.serializer())
        val patch = SparsePatchBuilder.diffCategory(previous, CategorySnapshot.fromEntity(category))
        emitUpsertOrSkip(
            change,
            SyncEntityType.CATEGORY,
            synced.serverVersion,
            category.updatedAt,
            patch,
            BUCKET_CATEGORY,
            0,
            plannedByKey,
            skipped,
        )
    }

    private fun planSectionUpsert(
        change: PendingChangeEntity,
        ctx: PlanningContext,
        plannedByKey: MutableMap<Pair<String, String>, PlannedMutation>,
        skipped: MutableList<SkippedJournalEntry>,
    ) {
        val section = ctx.sectionByUid[change.uid]
        if (section == null) {
            planDelete(change, SyncEntityType.TASK_SECTION, ctx, plannedByKey, skipped)
            return
        }
        val categoryUid = ctx.categoryById[section.categoryId]?.uid
        val role = categoryUid?.let(ctx.rolesByCategoryUid::get)
        val synced = ctx.syncedByKey[change.uid to change.entityType]
        when {
            categoryUid == null || categoryUid == DEFAULT_INBOX_UID || role == null -> {
                emitScopeRemovalOrSkip(
                    change,
                    SyncEntityType.TASK_SECTION,
                    synced,
                    section.updatedAt,
                    plannedByKey,
                    skipped,
                )
            }

            !role.canWriteChildren -> {
                skipped += change.toSkipped()
            }

            else -> {
                val previous =
                    synced?.let { decodeSnapshot(it.lastSyncedSnapshotJson, TaskSectionSnapshot.serializer()) }
                val patch =
                    SparsePatchBuilder.diffSection(previous, TaskSectionSnapshot.fromEntity(section, categoryUid))
                emitUpsertOrSkip(
                    change,
                    SyncEntityType.TASK_SECTION,
                    synced?.serverVersion ?: 0L,
                    section.updatedAt,
                    patch,
                    BUCKET_SECTION,
                    0,
                    plannedByKey,
                    skipped,
                )
            }
        }
    }

    private fun planTaskUpsert(
        change: PendingChangeEntity,
        ctx: PlanningContext,
        plannedByKey: MutableMap<Pair<String, String>, PlannedMutation>,
        skipped: MutableList<SkippedJournalEntry>,
    ) {
        val task = ctx.taskByUid[change.uid]
        if (task == null) {
            planDelete(change, SyncEntityType.TASK, ctx, plannedByKey, skipped)
            return
        }
        val categoryUid = ctx.categoryById[task.categoryId]?.uid
        val role = categoryUid?.let(ctx.rolesByCategoryUid::get)
        val synced = ctx.syncedByKey[change.uid to change.entityType]
        val outOfSyncScope =
            categoryUid == null ||
                categoryUid == DEFAULT_INBOX_UID ||
                role == null ||
                ctx.hasUnsharedAncestor(task)
        when {
            outOfSyncScope -> {
                if (synced != null) {
                    emitScopeRemovalOrSkip(
                        change,
                        SyncEntityType.TASK,
                        synced,
                        task.updatedAt,
                        plannedByKey,
                        skipped,
                    )
                    emitSyncedDescendantDeletes(task.id, task.updatedAt, ctx, plannedByKey)
                } else {
                    skipped += change.toSkipped()
                }
            }

            !role.canWriteChildren -> {
                skipped += change.toSkipped()
            }

            else -> {
                val previous = synced?.let { decodeSnapshot(it.lastSyncedSnapshotJson, TaskSnapshot.serializer()) }
                val snapshot =
                    TaskSnapshot.fromEntity(
                        entity = task,
                        categoryUid = categoryUid,
                        sectionUid = task.sectionId?.let { ctx.sectionById[it]?.uid },
                        parentTaskUid = task.parentTaskId?.let { ctx.taskById[it]?.uid },
                        nextInstanceUid = task.nextInstanceId?.let { ctx.taskById[it]?.uid },
                    )
                emitUpsertOrSkip(
                    change,
                    SyncEntityType.TASK,
                    synced?.serverVersion ?: 0L,
                    task.updatedAt,
                    SparsePatchBuilder.diffTask(previous, snapshot),
                    BUCKET_TASK,
                    ctx.taskDepth(task),
                    plannedByKey,
                    skipped,
                )
            }
        }
    }

    private fun emitSyncedDescendantDeletes(
        rootTaskId: Long,
        fallbackUpdatedAt: Long,
        ctx: PlanningContext,
        plannedByKey: MutableMap<Pair<String, String>, PlannedMutation>,
    ) {
        val queue = ArrayDeque(ctx.childrenByParentId[rootTaskId].orEmpty())
        val visited = mutableSetOf(rootTaskId)
        while (queue.isNotEmpty()) {
            val child = queue.removeFirst()
            if (visited.add(child.id)) {
                val childKey = child.uid to SyncEntityTypeMapper.TABLE_TASKS
                val childSynced = ctx.syncedByKey[childKey]
                val alreadyDeleting = plannedByKey[childKey]?.mutation?.operation == SyncPushOperationDto.DELETE
                if (childSynced != null && !alreadyDeleting) {
                    plannedByKey[childKey] =
                        deleteMutation(
                            uid = child.uid,
                            roomTable = SyncEntityTypeMapper.TABLE_TASKS,
                            entityType = SyncEntityType.TASK,
                            seq = ctx.pendingByKey[childKey]?.seq,
                            serverVersion = childSynced.serverVersion,
                            clientUpdatedAt = maxOf(child.updatedAt, fallbackUpdatedAt),
                        )
                }
                ctx.childrenByParentId[child.id]?.forEach(queue::addLast)
            }
        }
    }

    private fun emitScopeRemovalOrSkip(
        change: PendingChangeEntity,
        entityType: SyncEntityType,
        synced: SyncedRecordEntity?,
        clientUpdatedAt: Long,
        plannedByKey: MutableMap<Pair<String, String>, PlannedMutation>,
        skipped: MutableList<SkippedJournalEntry>,
    ) {
        if (synced == null) {
            skipped += change.toSkipped()
            return
        }
        plannedByKey[change.uid to change.entityType] =
            deleteMutation(
                uid = change.uid,
                roomTable = change.entityType,
                entityType = entityType,
                seq = change.seq,
                serverVersion = synced.serverVersion,
                clientUpdatedAt = clientUpdatedAt,
            )
    }

    private fun emitUpsertOrSkip(
        change: PendingChangeEntity,
        entityType: SyncEntityType,
        baseVersion: Long,
        clientUpdatedAt: Long,
        patch: JsonObject?,
        bucket: Int,
        depth: Int,
        plannedByKey: MutableMap<Pair<String, String>, PlannedMutation>,
        skipped: MutableList<SkippedJournalEntry>,
    ) {
        if (patch == null) {
            skipped += change.toSkipped()
            return
        }
        plannedByKey[change.uid to change.entityType] =
            PlannedMutation(
                mutation =
                    SyncPushMutationDto(
                        uid = change.uid,
                        entityType = entityType.name,
                        operation = SyncPushOperationDto.UPSERT,
                        baseVersion = baseVersion,
                        clientUpdatedAt = clientUpdatedAt,
                        patch = patch,
                    ),
                entry =
                    PushedJournalEntry(
                        uid = change.uid,
                        roomEntityType = change.entityType,
                        seq = change.seq,
                        operation = SyncPushOperationDto.UPSERT,
                        clientUpdatedAt = clientUpdatedAt,
                    ),
                orderBucket = bucket,
                depth = depth,
                tieSeq = change.seq,
            )
    }

    private companion object {
        const val BUCKET_CATEGORY = 0
        const val BUCKET_SECTION = 1
        const val BUCKET_TASK = 2
        const val BUCKET_DELETE = 3
    }
}

private fun deleteMutation(
    uid: String,
    roomTable: String,
    entityType: SyncEntityType,
    seq: Long?,
    serverVersion: Long,
    clientUpdatedAt: Long,
): PlannedMutation =
    PlannedMutation(
        mutation =
            SyncPushMutationDto(
                uid = uid,
                entityType = entityType.name,
                operation = SyncPushOperationDto.DELETE,
                baseVersion = serverVersion,
                clientUpdatedAt = clientUpdatedAt,
            ),
        entry =
            PushedJournalEntry(
                uid = uid,
                roomEntityType = roomTable,
                seq = seq,
                operation = SyncPushOperationDto.DELETE,
                clientUpdatedAt = clientUpdatedAt,
            ),
        orderBucket = 3,
        tieSeq = seq ?: Long.MAX_VALUE,
    )

private fun syncedCategoryUid(
    entityType: SyncEntityType,
    synced: SyncedRecordEntity,
): String? =
    when (entityType) {
        SyncEntityType.CATEGORY -> {
            synced.uid
        }

        SyncEntityType.TASK_SECTION -> {
            decodeSnapshot(synced.lastSyncedSnapshotJson, TaskSectionSnapshot.serializer())?.categoryUid
        }

        SyncEntityType.TASK -> {
            decodeSnapshot(synced.lastSyncedSnapshotJson, TaskSnapshot.serializer())?.categoryUid
        }

        else -> {
            null
        }
    }

private fun <T> decodeSnapshot(
    rawJson: String,
    serializer: KSerializer<T>,
): T? =
    try {
        SyncJson.SNAPSHOT.decodeFromString(serializer, rawJson)
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

private fun PendingChangeEntity.toSkipped(): SkippedJournalEntry = SkippedJournalEntry(uid, entityType, seq)

private class PlanningContext(
    val pendingByKey: Map<Pair<String, String>, PendingChangeEntity>,
    val rolesByCategoryUid: Map<String, SyncCategoryRole>,
    val syncedByKey: Map<Pair<String, String>, SyncedRecordEntity>,
    val tombstoneByKey: Map<Pair<String, String>, TombstoneEntity>,
    val categoryById: Map<Long, CategoryEntity>,
    val categoryByUid: Map<String, CategoryEntity>,
    val sectionById: Map<Long, TaskSectionEntity>,
    val sectionByUid: Map<String, TaskSectionEntity>,
    val taskById: Map<Long, TaskEntity>,
    val taskByUid: Map<String, TaskEntity>,
    val childrenByParentId: Map<Long, List<TaskEntity>>,
) {
    fun hasUnsharedAncestor(task: TaskEntity): Boolean {
        var currentParentId = task.parentTaskId
        val seen = mutableSetOf(task.id)
        var unshared = false
        while (!unshared && currentParentId != null && seen.add(currentParentId)) {
            val parent = taskById[currentParentId]
            val parentCatUid = parent?.let { categoryById[it.categoryId]?.uid }
            if (parentCatUid == null || parentCatUid == DEFAULT_INBOX_UID || parentCatUid !in rolesByCategoryUid) {
                unshared = true
            } else {
                currentParentId = parent.parentTaskId
            }
        }
        return unshared
    }

    fun taskDepth(task: TaskEntity): Int {
        var depth = 0
        var currentParentId = task.parentTaskId
        val seen = mutableSetOf(task.id)
        while (currentParentId != null && seen.add(currentParentId)) {
            depth++
            currentParentId = taskById[currentParentId]?.parentTaskId
        }
        return depth
    }

    companion object {
        fun from(state: PushPlanningState): PlanningContext =
            PlanningContext(
                pendingByKey = state.pendingChanges.associateBy { it.uid to it.entityType },
                rolesByCategoryUid =
                    state.memberships
                        .mapNotNull { m ->
                            SyncCategoryRole.fromWireName(m.role)?.let { m.categoryUid to it }
                        }.toMap(),
                syncedByKey = state.syncedRecords.associateBy { it.uid to it.entityType },
                tombstoneByKey = state.tombstones.associateBy { it.uid to it.entityType },
                categoryById = state.categories.associateBy { it.id },
                categoryByUid = state.categories.associateBy { it.uid },
                sectionById = state.sections.associateBy { it.id },
                sectionByUid = state.sections.associateBy { it.uid },
                taskById = state.tasks.associateBy { it.id },
                taskByUid = state.tasks.associateBy { it.uid },
                childrenByParentId =
                    state.tasks
                        .filter { it.parentTaskId != null }
                        .groupBy { it.parentTaskId!! },
            )
    }
}
