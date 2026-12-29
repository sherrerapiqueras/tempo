package com.mandrecode.tempo.backend.features.sync.data.repository

import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.features.sync.data.repository.SyncRowMappers.encodeFieldMeta
import com.mandrecode.tempo.backend.features.sync.data.repository.SyncRowMappers.encodeIntList
import com.mandrecode.tempo.backend.features.sync.data.repository.SyncRowMappers.toSection
import com.mandrecode.tempo.backend.features.sync.data.repository.SyncRowMappers.toTask
import com.mandrecode.tempo.backend.features.sync.data.table.SyncCategoriesTable
import com.mandrecode.tempo.backend.features.sync.data.table.SyncScopeRemovalsTable
import com.mandrecode.tempo.backend.features.sync.data.table.SyncTaskSectionsTable
import com.mandrecode.tempo.backend.features.sync.data.table.SyncTasksTable
import com.mandrecode.tempo.backend.features.sync.data.table.SyncTombstonesTable
import com.mandrecode.tempo.backend.features.sync.domain.model.ChangeStamp
import com.mandrecode.tempo.backend.features.sync.domain.model.FieldMeta
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncCategory
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncEntityType
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTask
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTaskSection
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTombstone
import com.mandrecode.tempo.backend.features.sync.domain.repository.ScopeRemovalCommand
import com.mandrecode.tempo.backend.features.sync.domain.repository.SyncWriteRepository
import com.mandrecode.tempo.backend.features.sync.domain.service.SyncPatchValidator
import org.jetbrains.exposed.v1.core.VarCharColumnType
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.statements.StatementType
import org.jetbrains.exposed.v1.core.statements.UpdateBuilder
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.exposed.v1.jdbc.upsert
import java.util.UUID
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/**
 * Exposed PostgreSQL implementation of [SyncWriteRepository] handling entity upserts, delete-wins
 * tombstones, section unsectioning, recursive subtask cascades, and cross-category scope removals.
 */
class PostgresSyncWriteRepository : SyncWriteRepository {
    override fun allocateChangeStamp(scope: AccountTransactionScope): ChangeStamp =
        checkNotNull(
            scope.transaction.exec(
                stmt = "SELECT pg_catalog.pg_current_xact_id()::text, nextval('public.sync_change_seq')",
                args = emptyList<Pair<VarCharColumnType, Any?>>(),
                explicitStatementType = StatementType.SELECT,
            ) { rs ->
                if (rs.next()) ChangeStamp(txid = rs.getString(1), seq = rs.getLong(2)) else null
            },
        ) { "Failed to allocate sync change stamp" }

    override fun upsertCategory(
        scope: AccountTransactionScope,
        category: SyncCategory,
    ) {
        SyncCategoriesTable.update({ SyncCategoriesTable.uid eq category.uid }) { row ->
            row[name] = category.name
            row[color] = category.color
            row[icon] = category.icon
            row[sectionsEnabled] = category.sectionsEnabled
            row[rank] = category.rank
            row[updatedAtMs] = category.sync.updatedAtMs
            row[version] = category.sync.version
            row[fieldMeta] = encodeFieldMeta(category.sync.fieldMeta)
            row[changeTxid] = category.sync.change.txid
            row[changeSeq] = category.sync.change.seq
        }
    }

    override fun upsertSection(
        scope: AccountTransactionScope,
        section: SyncTaskSection,
        isNew: Boolean,
    ) {
        if (isNew) {
            SyncTaskSectionsTable.insert { row ->
                row[uid] = section.uid
                row[categoryUid] = section.categoryUid
                row[name] = section.name
                row[rank] = section.rank
                row[createdAtMs] = section.sync.createdAtMs
                row[updatedAtMs] = section.sync.updatedAtMs
                row[version] = section.sync.version
                row[fieldMeta] = encodeFieldMeta(section.sync.fieldMeta)
                row[changeTxid] = section.sync.change.txid
                row[changeSeq] = section.sync.change.seq
            }
        } else {
            SyncTaskSectionsTable.update({ SyncTaskSectionsTable.uid eq section.uid }) { row ->
                row[categoryUid] = section.categoryUid
                row[name] = section.name
                row[rank] = section.rank
                row[updatedAtMs] = section.sync.updatedAtMs
                row[version] = section.sync.version
                row[fieldMeta] = encodeFieldMeta(section.sync.fieldMeta)
                row[changeTxid] = section.sync.change.txid
                row[changeSeq] = section.sync.change.seq
            }
        }
    }

    override fun upsertTask(
        scope: AccountTransactionScope,
        task: SyncTask,
        isNew: Boolean,
    ) {
        if (isNew) {
            SyncTasksTable.insert { row ->
                row[uid] = task.uid
                row[createdAtMs] = task.sync.createdAtMs
                applySyncTaskColumns(row, task)
            }
        } else {
            SyncTasksTable.update({ SyncTasksTable.uid eq task.uid }) { row ->
                applySyncTaskColumns(row, task)
            }
        }
    }

    override fun recordTaskMoveScopeRemoval(
        scope: AccountTransactionScope,
        command: ScopeRemovalCommand,
    ) {
        upsertTaskScopeRemoval(command)
        val descendants = findTaskSubtree(scope, command.uid).filter { it.uid != command.uid }
        descendants.forEach { descendant ->
            val stamp = allocateChangeStamp(scope)
            val nextVersion = descendant.sync.version + 1L
            val nextMeta = descendant.sync.fieldMeta.toMutableMap()
            nextMeta[SyncPatchValidator.GROUP_PLACEMENT] =
                FieldMeta(nextVersion, command.removedAtMs, SYSTEM_CASCADE_ACTOR)
            SyncTasksTable.update({ SyncTasksTable.uid eq descendant.uid }) { row ->
                row[categoryUid] = command.destinationCategoryUid
                row[sectionUid] = null
                row[updatedAtMs] = maxOf(descendant.sync.updatedAtMs, command.removedAtMs)
                row[version] = nextVersion
                row[fieldMeta] = encodeFieldMeta(nextMeta)
                row[changeTxid] = stamp.txid
                row[changeSeq] = stamp.seq
            }
            upsertTaskScopeRemoval(
                ScopeRemovalCommand(
                    sourceCategoryUid = command.sourceCategoryUid,
                    destinationCategoryUid = command.destinationCategoryUid,
                    uid = descendant.uid,
                    version = nextVersion,
                    removedAtMs = command.removedAtMs,
                    change = stamp,
                ),
            )
        }
    }

    override fun recordOrphanTaskTombstone(
        scope: AccountTransactionScope,
        uid: UUID,
        categoryUid: UUID,
        deletedAtMs: Long,
        now: Instant,
    ): SyncTombstone {
        val tombstone =
            SyncTombstone(
                uid = uid,
                entityType = SyncEntityType.TASK,
                categoryUid = categoryUid,
                version = 1L,
                deletedAtMs = deletedAtMs,
                purgedAfter = now + SyncConstants.TOMBSTONE_RETENTION_DAYS.days,
                change = allocateChangeStamp(scope),
            )
        insertSyncTombstone(tombstone)
        return tombstone
    }

    override fun deleteSectionAndUnsectionTasks(
        scope: AccountTransactionScope,
        section: SyncTaskSection,
        deletedAtMs: Long,
        now: Instant,
    ): SyncTombstone {
        val tombstone =
            SyncTombstone(
                uid = section.uid,
                entityType = SyncEntityType.TASK_SECTION,
                categoryUid = section.categoryUid,
                version = section.sync.version + 1L,
                deletedAtMs = deletedAtMs,
                purgedAfter = now + SyncConstants.TOMBSTONE_RETENTION_DAYS.days,
                change = allocateChangeStamp(scope),
            )
        SyncTaskSectionsTable.deleteWhere { SyncTaskSectionsTable.uid eq section.uid }
        insertSyncTombstone(tombstone)

        SyncTasksTable
            .selectAll()
            .where {
                (SyncTasksTable.categoryUid eq section.categoryUid) and
                    (SyncTasksTable.sectionUid eq section.uid)
            }.map { it.toTask() }
            .forEach { task ->
                val nextVersion = task.sync.version + 1L
                val nextMeta = task.sync.fieldMeta.toMutableMap()
                nextMeta[SyncPatchValidator.GROUP_PLACEMENT] =
                    FieldMeta(nextVersion, deletedAtMs, SYSTEM_CASCADE_ACTOR)
                val taskStamp = allocateChangeStamp(scope)
                SyncTasksTable.update({ SyncTasksTable.uid eq task.uid }) { row ->
                    row[sectionUid] = null
                    row[updatedAtMs] = maxOf(task.sync.updatedAtMs, deletedAtMs)
                    row[version] = nextVersion
                    row[fieldMeta] = encodeFieldMeta(nextMeta)
                    row[changeTxid] = taskStamp.txid
                    row[changeSeq] = taskStamp.seq
                }
            }
        return tombstone
    }

    override fun deleteTaskWithCascade(
        scope: AccountTransactionScope,
        task: SyncTask,
        deletedAtMs: Long,
        now: Instant,
    ): SyncTombstone {
        val subtree = findTaskSubtree(scope, task.uid)
        val deletedUids = subtree.map { it.uid }
        val purgedAfter = now + SyncConstants.TOMBSTONE_RETENTION_DAYS.days

        SyncTasksTable.deleteWhere { SyncTasksTable.uid inList deletedUids }
        clearDanglingNextInstanceLinks(scope, deletedUids, deletedAtMs)

        var rootTombstone: SyncTombstone? = null
        subtree.forEach { item ->
            val tombstone =
                SyncTombstone(
                    uid = item.uid,
                    entityType = SyncEntityType.TASK,
                    categoryUid = item.placement.categoryUid,
                    version = item.sync.version + 1L,
                    deletedAtMs = deletedAtMs,
                    purgedAfter = purgedAfter,
                    change = allocateChangeStamp(scope),
                )
            insertSyncTombstone(tombstone)
            if (item.uid == task.uid) {
                rootTombstone = tombstone
            }
        }
        return checkNotNull(rootTombstone)
    }

    override fun deleteCategoryWithCascade(
        scope: AccountTransactionScope,
        category: SyncCategory,
        deletedAtMs: Long,
        now: Instant,
    ): SyncTombstone {
        val purgedAfter = now + SyncConstants.TOMBSTONE_RETENTION_DAYS.days
        val tasks =
            SyncTasksTable
                .selectAll()
                .where { SyncTasksTable.categoryUid eq category.uid }
                .map { it.toTask() }
        val sections =
            SyncTaskSectionsTable
                .selectAll()
                .where { SyncTaskSectionsTable.categoryUid eq category.uid }
                .map { it.toSection() }

        if (tasks.isNotEmpty()) {
            val taskUids = tasks.map { it.uid }
            SyncTasksTable.deleteWhere { SyncTasksTable.uid inList taskUids }
            clearDanglingNextInstanceLinks(scope, taskUids, deletedAtMs)
            tasks.forEach { task ->
                insertSyncTombstone(
                    SyncTombstone(
                        uid = task.uid,
                        entityType = SyncEntityType.TASK,
                        categoryUid = category.uid,
                        version = task.sync.version + 1L,
                        deletedAtMs = deletedAtMs,
                        purgedAfter = purgedAfter,
                        change = allocateChangeStamp(scope),
                    ),
                )
            }
        }
        if (sections.isNotEmpty()) {
            SyncTaskSectionsTable.deleteWhere { SyncTaskSectionsTable.categoryUid eq category.uid }
            sections.forEach { section ->
                insertSyncTombstone(
                    SyncTombstone(
                        uid = section.uid,
                        entityType = SyncEntityType.TASK_SECTION,
                        categoryUid = category.uid,
                        version = section.sync.version + 1L,
                        deletedAtMs = deletedAtMs,
                        purgedAfter = purgedAfter,
                        change = allocateChangeStamp(scope),
                    ),
                )
            }
        }
        SyncCategoriesTable.deleteWhere { SyncCategoriesTable.uid eq category.uid }
        val categoryTombstone =
            SyncTombstone(
                uid = category.uid,
                entityType = SyncEntityType.CATEGORY,
                categoryUid = category.uid,
                version = category.sync.version + 1L,
                deletedAtMs = deletedAtMs,
                purgedAfter = purgedAfter,
                change = allocateChangeStamp(scope),
            )
        insertSyncTombstone(categoryTombstone)
        // category_memberships rows are intentionally retained so other members pull the tombstone.
        return categoryTombstone
    }

    private fun clearDanglingNextInstanceLinks(
        scope: AccountTransactionScope,
        deletedUids: List<UUID>,
        deletedAtMs: Long,
    ) {
        if (deletedUids.isEmpty()) return
        SyncTasksTable
            .selectAll()
            .where { SyncTasksTable.nextInstanceUid inList deletedUids }
            .map { it.toTask() }
            .forEach { ref ->
                val stamp = allocateChangeStamp(scope)
                val nextVersion = ref.sync.version + 1L
                val nextMeta = ref.sync.fieldMeta.toMutableMap()
                nextMeta["nextInstanceUid"] = FieldMeta(nextVersion, deletedAtMs, SYSTEM_CASCADE_ACTOR)
                SyncTasksTable.update({ SyncTasksTable.uid eq ref.uid }) { row ->
                    row[nextInstanceUid] = null
                    row[updatedAtMs] = maxOf(ref.sync.updatedAtMs, deletedAtMs)
                    row[version] = nextVersion
                    row[fieldMeta] = encodeFieldMeta(nextMeta)
                    row[changeTxid] = stamp.txid
                    row[changeSeq] = stamp.seq
                }
            }
    }

    private fun findTaskSubtree(
        scope: AccountTransactionScope,
        rootTaskUid: UUID,
    ): List<SyncTask> {
        val sql =
            """
            WITH RECURSIVE subtree AS (
                SELECT uid, 1 AS depth
                FROM public.sync_tasks
                WHERE uid = ?::uuid
                UNION ALL
                SELECT t.uid, s.depth + 1
                FROM public.sync_tasks t
                JOIN subtree s ON t.parent_task_uid = s.uid
                WHERE s.depth < ${SyncRowMappers.MAX_TASK_ANCESTOR_DEPTH}
            )
            SELECT uid FROM subtree
            """.trimIndent()
        val uids =
            scope.transaction
                .exec(
                    stmt = sql,
                    args = listOf(VarCharColumnType() to rootTaskUid.toString()),
                    explicitStatementType = StatementType.SELECT,
                ) { rs ->
                    buildList {
                        while (rs.next()) {
                            add(UUID.fromString(rs.getString(1)))
                        }
                    }
                }.orEmpty()
        return if (uids.isEmpty()) {
            emptyList()
        } else {
            SyncTasksTable.selectAll().where { SyncTasksTable.uid inList uids }.map { it.toTask() }
        }
    }

    companion object {
        private const val SYSTEM_CASCADE_ACTOR = "system-cascade"
    }
}

private fun upsertTaskScopeRemoval(command: ScopeRemovalCommand) {
    SyncScopeRemovalsTable.upsert(
        SyncScopeRemovalsTable.categoryUid,
        SyncScopeRemovalsTable.uid,
        SyncScopeRemovalsTable.entityType,
    ) { row ->
        row[categoryUid] = command.sourceCategoryUid
        row[uid] = command.uid
        row[entityType] = SyncEntityType.TASK.name
        row[version] = command.version
        row[removedAtMs] = command.removedAtMs
        row[changeTxid] = command.change.txid
        row[changeSeq] = command.change.seq
    }
    SyncScopeRemovalsTable.deleteWhere {
        (SyncScopeRemovalsTable.categoryUid eq command.destinationCategoryUid) and
            (SyncScopeRemovalsTable.uid eq command.uid) and
            (SyncScopeRemovalsTable.entityType eq SyncEntityType.TASK.name)
    }
}

private fun applySyncTaskColumns(
    row: UpdateBuilder<*>,
    task: SyncTask,
) {
    row[SyncTasksTable.categoryUid] = task.placement.categoryUid
    row[SyncTasksTable.sectionUid] = task.placement.sectionUid
    row[SyncTasksTable.parentTaskUid] = task.parentTaskUid
    row[SyncTasksTable.title] = task.title
    row[SyncTasksTable.description] = task.description
    row[SyncTasksTable.isCompleted] = task.completion.isCompleted
    row[SyncTasksTable.completedAt] = task.completion.completedAt
    row[SyncTasksTable.priority] = task.scheduling.priority?.name
    row[SyncTasksTable.reminderDate] = task.scheduling.reminderDate
    row[SyncTasksTable.periodicity] =
        task.scheduling.recurrence.periodicity
            ?.name
    row[SyncTasksTable.periodicityInterval] = task.scheduling.recurrence.periodicityInterval
    row[SyncTasksTable.repeatDays] =
        task.scheduling.recurrence.repeatDays
            ?.let(::encodeIntList)
    row[SyncTasksTable.monthDayOption] =
        task.scheduling.recurrence.monthDayOption
            ?.name
    row[SyncTasksTable.periodicityEndDate] = task.scheduling.recurrence.periodicityEndDate
    row[SyncTasksTable.rank] = task.rank
    row[SyncTasksTable.nextInstanceUid] = task.scheduling.nextInstanceUid
    row[SyncTasksTable.spawnEpoch] = task.scheduling.spawnEpoch
    row[SyncTasksTable.updatedAtMs] = task.sync.updatedAtMs
    row[SyncTasksTable.version] = task.sync.version
    row[SyncTasksTable.fieldMeta] = encodeFieldMeta(task.sync.fieldMeta)
    row[SyncTasksTable.changeTxid] = task.sync.change.txid
    row[SyncTasksTable.changeSeq] = task.sync.change.seq
}

private fun insertSyncTombstone(tombstone: SyncTombstone) {
    SyncTombstonesTable.upsert(
        SyncTombstonesTable.uid,
        SyncTombstonesTable.entityType,
    ) { row ->
        row[uid] = tombstone.uid
        row[entityType] = tombstone.entityType.name
        row[categoryUid] = tombstone.categoryUid
        row[version] = tombstone.version
        row[deletedAtMs] = tombstone.deletedAtMs
        row[purgedAfter] = tombstone.purgedAfter
        row[changeTxid] = tombstone.change.txid
        row[changeSeq] = tombstone.change.seq
    }
}
