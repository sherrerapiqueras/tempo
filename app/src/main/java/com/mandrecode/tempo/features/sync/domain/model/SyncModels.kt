package com.mandrecode.tempo.features.sync.domain.model

import kotlin.time.Instant

/**
 * Sync entity types matching `api/openapi.yaml` (`SyncEntityType`).
 * Only milestone 2.0 shared-list entities are enabled in this milestone.
 */
enum class SyncEntityType(
    val isSupportedInV2: Boolean,
) {
    CATEGORY(isSupportedInV2 = true),
    TASK_SECTION(isSupportedInV2 = true),
    TASK(isSupportedInV2 = true),
    SPACE(isSupportedInV2 = false),
    HABIT(isSupportedInV2 = false),
    HABIT_CHAIN(isSupportedInV2 = false),
    HABIT_COMPLETION(isSupportedInV2 = false),
    HABIT_CHAIN_MEMBER(isSupportedInV2 = false),
    FOCUS_SESSION(isSupportedInV2 = false),
    TASK_ATTACHMENT(isSupportedInV2 = false),
    USER_SETTINGS(isSupportedInV2 = false),
    ;

    companion object {
        fun fromWireName(raw: String): SyncEntityType? = entries.firstOrNull { it.name == raw }
    }
}

/** Membership roles reported by `SyncPullResponse.memberships`. */
enum class SyncCategoryRole {
    OWNER,
    EDITOR,
    VIEWER,
    ;

    val canWriteCategory: Boolean
        get() = this == OWNER

    val canWriteChildren: Boolean
        get() = this == OWNER || this == EDITOR

    companion object {
        fun fromWireName(raw: String): SyncCategoryRole? = entries.firstOrNull { it.name == raw }
    }
}

/** High-level observable status for Settings UI (#295). */
enum class SyncStatus {
    IDLE,
    SYNCING,
    FAILED,
}

/** Privacy-safe failure category exposed in [SyncStatusSnapshot]. */
enum class SyncFailureKind {
    NETWORK,
    RATE_LIMITED,
    SERVER,
    AUTH,
    CONFLICT,
    PERMANENT_REJECTION,
    UNKNOWN,
}

/** Sanitized failure details without task titles, cursors, tokens, or account identifiers. */
data class SyncFailureInfo(
    val kind: SyncFailureKind,
    val errorCode: String? = null,
    val retryAfterSeconds: Long? = null,
)

/** Observable snapshot of sync engine health and pending queue state (#294, #295). */
data class SyncStatusSnapshot(
    val status: SyncStatus = SyncStatus.IDLE,
    val lastSuccessfulSyncAt: Instant? = null,
    val lastAttemptAt: Instant? = null,
    val pendingChangeCount: Int = 0,
    val consecutiveFailures: Int = 0,
    val lastFailure: SyncFailureInfo? = null,
)

/** Origin of a sync execution request. */
enum class SyncTrigger {
    PERIODIC,
    LOCAL_CHANGE,
    FOREGROUND,
    MANUAL,
}
