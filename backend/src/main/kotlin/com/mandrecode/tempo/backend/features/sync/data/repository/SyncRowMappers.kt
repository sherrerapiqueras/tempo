package com.mandrecode.tempo.backend.features.sync.data.repository

import com.mandrecode.tempo.backend.features.sync.data.table.SyncCategoriesTable
import com.mandrecode.tempo.backend.features.sync.data.table.SyncScopeRemovalsTable
import com.mandrecode.tempo.backend.features.sync.data.table.SyncTaskSectionsTable
import com.mandrecode.tempo.backend.features.sync.data.table.SyncTasksTable
import com.mandrecode.tempo.backend.features.sync.data.table.SyncTombstonesTable
import com.mandrecode.tempo.backend.features.sync.domain.model.ChangeStamp
import com.mandrecode.tempo.backend.features.sync.domain.model.FieldMeta
import com.mandrecode.tempo.backend.features.sync.domain.model.MonthDayOption
import com.mandrecode.tempo.backend.features.sync.domain.model.RowSyncState
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncCategory
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncEntityType
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncScopeRemoval
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTask
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTaskSection
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTombstone
import com.mandrecode.tempo.backend.features.sync.domain.model.TaskCompletion
import com.mandrecode.tempo.backend.features.sync.domain.model.TaskPeriodicity
import com.mandrecode.tempo.backend.features.sync.domain.model.TaskPlacement
import com.mandrecode.tempo.backend.features.sync.domain.model.TaskPriority
import com.mandrecode.tempo.backend.features.sync.domain.model.TaskRecurrence
import com.mandrecode.tempo.backend.features.sync.domain.model.TaskScheduling
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.v1.core.ResultRow

internal object SyncRowMappers {
    const val MAX_TASK_ANCESTOR_DEPTH = 100
    private val META_JSON = Json { ignoreUnknownKeys = true }
    private val FIELD_META_SERIALIZER = MapSerializer(String.serializer(), FieldMeta.serializer())
    private val INT_LIST_SERIALIZER = ListSerializer(Int.serializer())

    fun encodeFieldMeta(meta: Map<String, FieldMeta>): String = META_JSON.encodeToString(FIELD_META_SERIALIZER, meta)

    fun decodeFieldMeta(raw: String): Map<String, FieldMeta> = META_JSON.decodeFromString(FIELD_META_SERIALIZER, raw)

    fun encodeIntList(values: List<Int>): String = META_JSON.encodeToString(INT_LIST_SERIALIZER, values)

    fun decodeIntList(raw: String): List<Int> = META_JSON.decodeFromString(INT_LIST_SERIALIZER, raw)

    fun ResultRow.toCategory(): SyncCategory =
        SyncCategory(
            uid = this[SyncCategoriesTable.uid],
            name = this[SyncCategoriesTable.name],
            color = this[SyncCategoriesTable.color],
            icon = this[SyncCategoriesTable.icon],
            sectionsEnabled = this[SyncCategoriesTable.sectionsEnabled],
            rank = this[SyncCategoriesTable.rank],
            sync =
                RowSyncState(
                    version = this[SyncCategoriesTable.version],
                    createdAtMs = this[SyncCategoriesTable.createdAtMs],
                    updatedAtMs = this[SyncCategoriesTable.updatedAtMs],
                    fieldMeta = decodeFieldMeta(this[SyncCategoriesTable.fieldMeta]),
                    change = ChangeStamp(this[SyncCategoriesTable.changeTxid], this[SyncCategoriesTable.changeSeq]),
                ),
        )

    fun ResultRow.toSection(): SyncTaskSection =
        SyncTaskSection(
            uid = this[SyncTaskSectionsTable.uid],
            categoryUid = this[SyncTaskSectionsTable.categoryUid],
            name = this[SyncTaskSectionsTable.name],
            rank = this[SyncTaskSectionsTable.rank],
            sync =
                RowSyncState(
                    version = this[SyncTaskSectionsTable.version],
                    createdAtMs = this[SyncTaskSectionsTable.createdAtMs],
                    updatedAtMs = this[SyncTaskSectionsTable.updatedAtMs],
                    fieldMeta = decodeFieldMeta(this[SyncTaskSectionsTable.fieldMeta]),
                    change = ChangeStamp(this[SyncTaskSectionsTable.changeTxid], this[SyncTaskSectionsTable.changeSeq]),
                ),
        )

    fun ResultRow.toTask(): SyncTask =
        SyncTask(
            uid = this[SyncTasksTable.uid],
            title = this[SyncTasksTable.title],
            description = this[SyncTasksTable.description],
            completion =
                TaskCompletion(
                    isCompleted = this[SyncTasksTable.isCompleted],
                    completedAt = this[SyncTasksTable.completedAt],
                ),
            placement =
                TaskPlacement(
                    categoryUid = this[SyncTasksTable.categoryUid],
                    sectionUid = this[SyncTasksTable.sectionUid],
                ),
            parentTaskUid = this[SyncTasksTable.parentTaskUid],
            scheduling =
                TaskScheduling(
                    priority = this[SyncTasksTable.priority]?.let(TaskPriority::valueOf),
                    reminderDate = this[SyncTasksTable.reminderDate],
                    recurrence =
                        TaskRecurrence(
                            periodicity = this[SyncTasksTable.periodicity]?.let(TaskPeriodicity::valueOf),
                            periodicityInterval = this[SyncTasksTable.periodicityInterval],
                            repeatDays = this[SyncTasksTable.repeatDays]?.let(::decodeIntList),
                            monthDayOption = this[SyncTasksTable.monthDayOption]?.let(MonthDayOption::valueOf),
                            periodicityEndDate = this[SyncTasksTable.periodicityEndDate],
                        ),
                    nextInstanceUid = this[SyncTasksTable.nextInstanceUid],
                    spawnEpoch = this[SyncTasksTable.spawnEpoch],
                ),
            rank = this[SyncTasksTable.rank],
            sync =
                RowSyncState(
                    version = this[SyncTasksTable.version],
                    createdAtMs = this[SyncTasksTable.createdAtMs],
                    updatedAtMs = this[SyncTasksTable.updatedAtMs],
                    fieldMeta = decodeFieldMeta(this[SyncTasksTable.fieldMeta]),
                    change = ChangeStamp(this[SyncTasksTable.changeTxid], this[SyncTasksTable.changeSeq]),
                ),
        )

    fun ResultRow.toTombstone(): SyncTombstone =
        SyncTombstone(
            uid = this[SyncTombstonesTable.uid],
            entityType = SyncEntityType.valueOf(this[SyncTombstonesTable.entityType]),
            categoryUid = this[SyncTombstonesTable.categoryUid],
            version = this[SyncTombstonesTable.version],
            deletedAtMs = this[SyncTombstonesTable.deletedAtMs],
            purgedAfter = this[SyncTombstonesTable.purgedAfter],
            change = ChangeStamp(this[SyncTombstonesTable.changeTxid], this[SyncTombstonesTable.changeSeq]),
        )

    fun ResultRow.toScopeRemoval(): SyncScopeRemoval =
        SyncScopeRemoval(
            categoryUid = this[SyncScopeRemovalsTable.categoryUid],
            uid = this[SyncScopeRemovalsTable.uid],
            entityType = SyncEntityType.valueOf(this[SyncScopeRemovalsTable.entityType]),
            version = this[SyncScopeRemovalsTable.version],
            removedAtMs = this[SyncScopeRemovalsTable.removedAtMs],
            change = ChangeStamp(this[SyncScopeRemovalsTable.changeTxid], this[SyncScopeRemovalsTable.changeSeq]),
        )
}
