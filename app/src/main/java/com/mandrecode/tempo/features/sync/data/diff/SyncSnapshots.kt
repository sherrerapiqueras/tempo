package com.mandrecode.tempo.features.sync.data.diff

import com.mandrecode.tempo.core.data.entity.CategoryEntity
import com.mandrecode.tempo.core.data.entity.TaskEntity
import com.mandrecode.tempo.core.data.entity.TaskSectionEntity
import com.mandrecode.tempo.features.sync.data.remote.CategoryRecordDto
import com.mandrecode.tempo.features.sync.data.remote.TaskRecordDto
import com.mandrecode.tempo.features.sync.data.remote.TaskSectionRecordDto
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Canonical snapshots stored in `synced_records.lastSyncedSnapshotJson` (#294).
 *
 * Omits local Room `id`s and local-only `isDefault` so diffs and conflict checks depend strictly
 * on synced state.
 */
@Serializable
data class CategorySnapshot(
    val name: String,
    val color: String? = null,
    val icon: String? = null,
    val sectionsEnabled: Boolean = false,
    val rank: String,
    val createdAt: Long,
) {
    companion object {
        fun fromEntity(entity: CategoryEntity): CategorySnapshot =
            CategorySnapshot(
                name = entity.name,
                color = entity.color,
                icon = entity.icon,
                sectionsEnabled = entity.sectionsEnabled,
                rank = entity.rank,
                createdAt = entity.createdAt,
            )

        fun fromRecord(record: CategoryRecordDto): CategorySnapshot =
            CategorySnapshot(
                name = record.name,
                color = record.color,
                icon = record.icon,
                sectionsEnabled = record.sectionsEnabled,
                rank = record.rank,
                createdAt = record.createdAt,
            )
    }
}

@Serializable
data class TaskSectionSnapshot(
    val categoryUid: String,
    val name: String,
    val rank: String,
    val createdAt: Long,
) {
    companion object {
        fun fromEntity(
            entity: TaskSectionEntity,
            categoryUid: String,
        ): TaskSectionSnapshot =
            TaskSectionSnapshot(
                categoryUid = categoryUid,
                name = entity.name,
                rank = entity.rank,
                createdAt = entity.createdAt,
            )

        fun fromRecord(record: TaskSectionRecordDto): TaskSectionSnapshot =
            TaskSectionSnapshot(
                categoryUid = record.categoryUid,
                name = record.name,
                rank = record.rank,
                createdAt = record.createdAt,
            )
    }
}

@Serializable
data class TaskSnapshot(
    val title: String,
    val description: String,
    val isCompleted: Boolean,
    val completedAt: String? = null,
    val categoryUid: String,
    val sectionUid: String? = null,
    val parentTaskUid: String? = null,
    val priority: String? = null,
    val reminderDate: String? = null,
    val periodicity: String? = null,
    val periodicityInterval: Int = 1,
    val repeatDays: List<Int>? = null,
    val monthDayOption: String? = null,
    val periodicityEndDate: String? = null,
    val rank: String,
    val nextInstanceUid: String? = null,
    val spawnEpoch: Int = 0,
    val createdAt: Long,
) {
    companion object {
        fun fromEntity(
            entity: TaskEntity,
            categoryUid: String,
            sectionUid: String?,
            parentTaskUid: String?,
            nextInstanceUid: String?,
        ): TaskSnapshot =
            TaskSnapshot(
                title = entity.title,
                description = entity.description,
                isCompleted = entity.isCompleted,
                completedAt = entity.completedAt?.toString(),
                categoryUid = categoryUid,
                sectionUid = sectionUid,
                parentTaskUid = parentTaskUid,
                priority = entity.priority?.name,
                reminderDate = entity.reminderDate?.toString(),
                periodicity = entity.periodicity?.name,
                periodicityInterval = entity.periodicityInterval,
                repeatDays =
                    entity.repeatDays
                        ?.map { it.value }
                        ?.sorted()
                        ?.takeIf { it.isNotEmpty() },
                monthDayOption = entity.monthDayOption?.name,
                periodicityEndDate = entity.periodicityEndDate?.toString(),
                rank = entity.rank,
                nextInstanceUid = nextInstanceUid,
                spawnEpoch = entity.spawnEpoch,
                createdAt = entity.createdAt,
            )

        fun fromRecord(record: TaskRecordDto): TaskSnapshot =
            TaskSnapshot(
                title = record.title,
                description = record.description,
                isCompleted = record.isCompleted,
                completedAt = record.completedAt,
                categoryUid = record.categoryUid,
                sectionUid = record.sectionUid,
                parentTaskUid = record.parentTaskUid,
                priority = record.priority,
                reminderDate = record.reminderDate,
                periodicity = record.periodicity,
                periodicityInterval = record.periodicityInterval,
                repeatDays = record.repeatDays?.sorted()?.takeIf { it.isNotEmpty() },
                monthDayOption = record.monthDayOption,
                periodicityEndDate = record.periodicityEndDate,
                rank = record.rank,
                nextInstanceUid = record.nextInstanceUid,
                spawnEpoch = record.spawnEpoch,
                createdAt = record.createdAt,
            )
    }
}

/** Shared JSON codecs for canonical snapshot storage and sparse push serialization. */
object SyncJson {
    /** Keeps explicit `null` values in canonical snapshots stored inside `synced_records`. */
    val SNAPSHOT: Json =
        Json {
            encodeDefaults = true
            explicitNulls = true
            ignoreUnknownKeys = true
        }

    /**
     * Omits `null` top-level optional fields on `SyncPushRequestDto` / `SyncPushMutationDto`
     * (so `DELETE` never sends `"patch":null`), while preserving explicit `JsonNull` entries inside
     * `patch: JsonObject` so sparse patches can clear nullable fields on the server.
     */
    val PUSH_WIRE: Json =
        Json {
            encodeDefaults = true
            explicitNulls = false
            ignoreUnknownKeys = true
        }
}
