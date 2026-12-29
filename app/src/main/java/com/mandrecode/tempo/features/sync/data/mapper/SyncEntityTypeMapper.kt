package com.mandrecode.tempo.features.sync.data.mapper

import com.mandrecode.tempo.features.sync.domain.model.SyncEntityType

/**
 * Maps between Room table names stored in `pending_changes` / `tombstones` / `synced_records`
 * and OpenAPI `SyncEntityType` enum names (#294). Non-2.0 tables return `null` from
 * [fromRoomTable].
 */
object SyncEntityTypeMapper {
    const val TABLE_CATEGORIES = "categories"
    const val TABLE_TASK_SECTIONS = "task_sections"
    const val TABLE_TASKS = "tasks"

    fun fromRoomTable(tableName: String): SyncEntityType? =
        when (tableName) {
            TABLE_CATEGORIES -> SyncEntityType.CATEGORY
            TABLE_TASK_SECTIONS -> SyncEntityType.TASK_SECTION
            TABLE_TASKS -> SyncEntityType.TASK
            else -> null
        }

    fun toRoomTable(entityType: SyncEntityType): String? =
        when (entityType) {
            SyncEntityType.CATEGORY -> TABLE_CATEGORIES
            SyncEntityType.TASK_SECTION -> TABLE_TASK_SECTIONS
            SyncEntityType.TASK -> TABLE_TASKS
            else -> null
        }

    fun toRoomTable(wireName: String): String? = SyncEntityType.fromWireName(wireName)?.let(::toRoomTable)
}
