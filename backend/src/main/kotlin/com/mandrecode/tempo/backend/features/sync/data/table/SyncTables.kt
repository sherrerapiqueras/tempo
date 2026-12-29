package com.mandrecode.tempo.backend.features.sync.data.table

import com.mandrecode.tempo.backend.core.db.jsonbText
import com.mandrecode.tempo.backend.core.db.timestamptz
import com.mandrecode.tempo.backend.core.db.xid8
import com.mandrecode.tempo.backend.features.accounts.data.table.AccountsTable
import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.java.javaUUID

/**
 * Exposed SQL table definitions matching Flyway migration `V5__create_sync_tables.sql`.
 */
object CategoryMembershipsTable : Table("category_memberships") {
    val categoryUid = javaUUID("category_uid")
    val accountId = javaUUID("account_id").references(AccountsTable.id, onDelete = ReferenceOption.CASCADE)
    val role = text("role")
    val joinedAt = timestamptz("joined_at")
    val joinedTxid = xid8("joined_txid")
    val joinedSeq = long("joined_seq")

    override val primaryKey = PrimaryKey(accountId, categoryUid)
}

object SyncCategoriesTable : Table("sync_categories") {
    val uid = javaUUID("uid")
    val name = text("name")
    val color = text("color").nullable()
    val icon = text("icon").nullable()
    val sectionsEnabled = bool("sections_enabled")
    val rank = text("rank")
    val createdAtMs = long("created_at_ms")
    val updatedAtMs = long("updated_at_ms")
    val version = long("version")
    val fieldMeta = jsonbText("field_meta")
    val changeTxid = xid8("change_txid")
    val changeSeq = long("change_seq")

    override val primaryKey = PrimaryKey(uid)
}

object SyncTaskSectionsTable : Table("sync_task_sections") {
    val uid = javaUUID("uid")
    val categoryUid = javaUUID("category_uid")
    val name = text("name")
    val rank = text("rank")
    val createdAtMs = long("created_at_ms")
    val updatedAtMs = long("updated_at_ms")
    val version = long("version")
    val fieldMeta = jsonbText("field_meta")
    val changeTxid = xid8("change_txid")
    val changeSeq = long("change_seq")

    override val primaryKey = PrimaryKey(uid)
}

object SyncTasksTable : Table("sync_tasks") {
    val uid = javaUUID("uid")
    val categoryUid = javaUUID("category_uid")
    val sectionUid = javaUUID("section_uid").nullable()
    val parentTaskUid = javaUUID("parent_task_uid").nullable()
    val title = text("title")
    val description = text("description")
    val isCompleted = bool("is_completed")
    val completedAt = text("completed_at").nullable()
    val priority = text("priority").nullable()
    val reminderDate = text("reminder_date").nullable()
    val periodicity = text("periodicity").nullable()
    val periodicityInterval = integer("periodicity_interval")
    val repeatDays = jsonbText("repeat_days").nullable()
    val monthDayOption = text("month_day_option").nullable()
    val periodicityEndDate = text("periodicity_end_date").nullable()
    val rank = text("rank")
    val nextInstanceUid = javaUUID("next_instance_uid").nullable()
    val spawnEpoch = integer("spawn_epoch")
    val createdAtMs = long("created_at_ms")
    val updatedAtMs = long("updated_at_ms")
    val version = long("version")
    val fieldMeta = jsonbText("field_meta")
    val changeTxid = xid8("change_txid")
    val changeSeq = long("change_seq")

    override val primaryKey = PrimaryKey(uid)
}

object SyncTombstonesTable : Table("sync_tombstones") {
    val uid = javaUUID("uid")
    val entityType = text("entity_type")
    val categoryUid = javaUUID("category_uid")
    val version = long("version")
    val deletedAtMs = long("deleted_at_ms")
    val purgedAfter = timestamptz("purged_after")
    val changeTxid = xid8("change_txid")
    val changeSeq = long("change_seq")

    override val primaryKey = PrimaryKey(uid, entityType)
}

object SyncScopeRemovalsTable : Table("sync_scope_removals") {
    val categoryUid = javaUUID("category_uid")
    val uid = javaUUID("uid")
    val entityType = text("entity_type")
    val version = long("version")
    val removedAtMs = long("removed_at_ms")
    val changeTxid = xid8("change_txid")
    val changeSeq = long("change_seq")

    override val primaryKey = PrimaryKey(categoryUid, uid, entityType)
}

object SyncPushIdempotencyTable : Table("sync_push_idempotency") {
    val accountId = javaUUID("account_id").references(AccountsTable.id, onDelete = ReferenceOption.CASCADE)
    val idempotencyKey = javaUUID("idempotency_key")
    val requestHash = text("request_hash")
    val responseJson = jsonbText("response_json")
    val createdAt = timestamptz("created_at")
    val expiresAt = timestamptz("expires_at")

    override val primaryKey = PrimaryKey(accountId, idempotencyKey)
}

object SyncPurgeWatermarkTable : Table("sync_purge_watermark") {
    val id = short("id")
    val minValidTxid = xid8("min_valid_txid")
    val minValidAt = timestamptz("min_valid_at")
    val tombstoneRetentionDays = integer("tombstone_retention_days")

    override val primaryKey = PrimaryKey(id)
}
