package com.mandrecode.tempo.backend.features.sync.domain.model

import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.FieldError
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID
import kotlin.time.Instant

/**
 * Shared constants governing the 2.0 sync protocol (`api/openapi.yaml`, `docs/design/sync-boundary.md`,
 * `docs/design/conflict-resolution.md`).
 */
object SyncConstants {
    val INBOX_CATEGORY_UID: UUID = UUID.fromString("00000000-0000-4000-8000-000000000001")
    const val TOMBSTONE_RETENTION_DAYS = 180
    const val TOMBSTONE_RETENTION_MS = 180L * 24L * 60L * 60L * 1000L
    const val IDEMPOTENCY_TTL_DAYS = 7L
    const val CLOCK_SKEW_TOLERANCE_MS = 300_000L
    const val MAX_PUSH_BODY_BYTES = 1_048_576
    const val MAX_PUSH_MUTATIONS = 100
    const val MIN_PULL_LIMIT = 1
    const val MAX_PULL_LIMIT = 500
    const val DEFAULT_PULL_LIMIT = 100
    const val MAX_CURSOR_LENGTH = 512
    const val CURSOR_VERSION = 1

    const val MAX_CATEGORY_NAME_LENGTH = 200
    const val MAX_SECTION_NAME_LENGTH = 200
    const val MAX_COLOR_LENGTH = 64
    const val MAX_ICON_LENGTH = 64
    const val MAX_RANK_LENGTH = 128
    const val MAX_TASK_TITLE_LENGTH = 500
    const val MAX_TASK_DESCRIPTION_LENGTH = 10_000
    const val MAX_REPEAT_DAYS = 7
    const val MIN_ISO_DAY = 1
    const val MAX_ISO_DAY = 7
    const val MIN_PERIODICITY_INTERVAL = 1

    const val METRIC_STRATEGY_THREE_WAY_MERGE = "three_way_merge"
    const val METRIC_STRATEGY_LWW_CLAMPED = "lww_clamped"
    const val METRIC_STRATEGY_DELETE_WINS = "delete_wins"
}

enum class CategoryRole {
    OWNER,
    EDITOR,
    VIEWER,
    ;

    val canWriteChildren: Boolean
        get() = this == OWNER || this == EDITOR

    val canWriteCategory: Boolean
        get() = this == OWNER

    companion object {
        fun parse(raw: String): CategoryRole? = entries.firstOrNull { it.name == raw }
    }
}

@Serializable
enum class SyncEntityType(
    val isSupportedInV2: Boolean,
    val pageOrder: Int,
) {
    CATEGORY(isSupportedInV2 = true, pageOrder = 1),
    TASK_SECTION(isSupportedInV2 = true, pageOrder = 2),
    TASK(isSupportedInV2 = true, pageOrder = 3),
    SPACE(isSupportedInV2 = false, pageOrder = 10),
    HABIT(isSupportedInV2 = false, pageOrder = 11),
    HABIT_CHAIN(isSupportedInV2 = false, pageOrder = 12),
    HABIT_COMPLETION(isSupportedInV2 = false, pageOrder = 13),
    HABIT_CHAIN_MEMBER(isSupportedInV2 = false, pageOrder = 14),
    FOCUS_SESSION(isSupportedInV2 = false, pageOrder = 15),
    TASK_ATTACHMENT(isSupportedInV2 = false, pageOrder = 16),
    USER_SETTINGS(isSupportedInV2 = false, pageOrder = 17),
    ;

    companion object {
        const val TOMBSTONE_PAGE_ORDER = 4
        const val SCOPE_REMOVAL_PAGE_ORDER = 5
    }
}

@Serializable
enum class SyncPushOperation {
    UPSERT,
    DELETE,
}

@Serializable
enum class SyncPushOutcome {
    APPLIED,
    MERGED,
    TOMBSTONED,
    REJECTED,
}

@Serializable
enum class TaskPriority {
    HIGH,
    MEDIUM,
    LOW,
}

@Serializable
enum class TaskPeriodicity {
    HOURLY,
    DAILY,
    WEEKLY,
    MONTHLY,
    YEARLY,
}

@Serializable
enum class MonthDayOption {
    SAME_DAY,
    FIRST_DAY,
    LAST_DAY,
}

/**
 * Compact per-field or per-atomic-group merge metadata persisted inside `field_meta JSONB`.
 */
@Serializable
data class FieldMeta(
    @SerialName("v")
    val version: Long,
    @SerialName("t")
    val effectiveUpdatedAtMs: Long,
    @SerialName("a")
    val actorId: String,
)

/**
 * Server-assigned transaction stamp and row revision metadata.
 */
data class ChangeStamp(
    val txid: String,
    val seq: Long,
)

/**
 * Shared revision metadata attached to every live synced entity.
 */
data class RowSyncState(
    val version: Long,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val fieldMeta: Map<String, FieldMeta>,
    val change: ChangeStamp,
)

data class CategoryMembership(
    val categoryUid: UUID,
    val accountId: UUID,
    val role: CategoryRole,
    val joinedAt: Instant,
    val joinedTxid: String,
    val joinedSeq: Long,
)

data class SyncCategory(
    val uid: UUID,
    val name: String,
    val color: String?,
    val icon: String?,
    val sectionsEnabled: Boolean,
    val rank: String,
    val sync: RowSyncState,
)

data class SyncTaskSection(
    val uid: UUID,
    val categoryUid: UUID,
    val name: String,
    val rank: String,
    val sync: RowSyncState,
)

data class TaskCompletion(
    val isCompleted: Boolean,
    val completedAt: String?,
)

data class TaskRecurrence(
    val periodicity: TaskPeriodicity?,
    val periodicityInterval: Int,
    val repeatDays: List<Int>?,
    val monthDayOption: MonthDayOption?,
    val periodicityEndDate: String?,
)

data class TaskPlacement(
    val categoryUid: UUID,
    val sectionUid: UUID?,
)

data class TaskScheduling(
    val priority: TaskPriority?,
    val reminderDate: String?,
    val recurrence: TaskRecurrence,
    val nextInstanceUid: UUID?,
    val spawnEpoch: Int,
)

data class SyncTask(
    val uid: UUID,
    val title: String,
    val description: String,
    val completion: TaskCompletion,
    val placement: TaskPlacement,
    val parentTaskUid: UUID?,
    val scheduling: TaskScheduling,
    val rank: String,
    val sync: RowSyncState,
)

data class SyncTombstone(
    val uid: UUID,
    val entityType: SyncEntityType,
    val categoryUid: UUID,
    val version: Long,
    val deletedAtMs: Long,
    val purgedAfter: Instant,
    val change: ChangeStamp,
)

data class SyncScopeRemoval(
    val categoryUid: UUID,
    val uid: UUID,
    val entityType: SyncEntityType,
    val version: Long,
    val removedAtMs: Long,
    val change: ChangeStamp,
)

data class SyncPurgeWatermark(
    val minValidTxid: String,
    val minValidAt: Instant,
    val tombstoneRetentionDays: Int,
)

/**
 * Signed opaque cursor payload supporting both idle checkpoints and multi-page snapshot streaming.
 */
@Serializable
data class SyncCursorPayload(
    @SerialName("v")
    val version: Int = SyncConstants.CURSOR_VERSION,
    @SerialName("t")
    val baseTxid: String,
    @SerialName("s")
    val baseSeq: Long,
    @SerialName("w")
    val ceilingTxid: String? = null,
    @SerialName("pt")
    val pageTxid: String? = null,
    @SerialName("ps")
    val pageSeq: Long? = null,
    @SerialName("pe")
    val pageEntityOrder: Int? = null,
    @SerialName("pu")
    val pageUid: String? = null,
    @SerialName("f")
    val fullResync: Boolean = false,
    @SerialName("i")
    val issuedAtMs: Long,
)

data class SyncItemRejection(
    val code: ErrorCode,
    val detail: String,
    val retryable: Boolean = false,
    val errors: List<FieldError>? = null,
)

/**
 * Represents a single item emitted from the unified delta pull stream.
 */
sealed interface SyncPulledItem {
    val txid: String
    val seq: Long
    val entityOrder: Int
    val uid: UUID

    data class Category(
        val record: SyncCategory,
    ) : SyncPulledItem {
        override val txid: String get() = record.sync.change.txid
        override val seq: Long get() = record.sync.change.seq
        override val entityOrder: Int get() = SyncEntityType.CATEGORY.pageOrder
        override val uid: UUID get() = record.uid
    }

    data class Section(
        val record: SyncTaskSection,
    ) : SyncPulledItem {
        override val txid: String get() = record.sync.change.txid
        override val seq: Long get() = record.sync.change.seq
        override val entityOrder: Int get() = SyncEntityType.TASK_SECTION.pageOrder
        override val uid: UUID get() = record.uid
    }

    data class Task(
        val record: SyncTask,
    ) : SyncPulledItem {
        override val txid: String get() = record.sync.change.txid
        override val seq: Long get() = record.sync.change.seq
        override val entityOrder: Int get() = SyncEntityType.TASK.pageOrder
        override val uid: UUID get() = record.uid
    }

    data class Tombstone(
        val record: SyncTombstone,
    ) : SyncPulledItem {
        override val txid: String get() = record.change.txid
        override val seq: Long get() = record.change.seq
        override val entityOrder: Int get() = SyncEntityType.TOMBSTONE_PAGE_ORDER
        override val uid: UUID get() = record.uid
    }

    data class ScopeRemoval(
        val record: SyncScopeRemoval,
    ) : SyncPulledItem {
        override val txid: String get() = record.change.txid
        override val seq: Long get() = record.change.seq
        override val entityOrder: Int get() = SyncEntityType.SCOPE_REMOVAL_PAGE_ORDER
        override val uid: UUID get() = record.uid
    }
}

data class SyncPullQuery(
    val cursor: SyncCursorPayload?,
    val limit: Int,
    val fullResync: Boolean,
    val serverNowMs: Long,
)

data class SyncPullPage(
    val items: List<SyncPulledItem>,
    val memberships: List<CategoryMembership>,
    val hasMore: Boolean,
    val nextCursor: SyncCursorPayload,
)

data class SyncMergeResult<T>(
    val outcome: SyncPushOutcome,
    val value: T,
    val mutated: Boolean,
    val conflictStrategies: List<String>,
)
