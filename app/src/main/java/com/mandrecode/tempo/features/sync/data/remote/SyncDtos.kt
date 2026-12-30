package com.mandrecode.tempo.features.sync.data.remote

import com.mandrecode.tempo.features.cloud.data.remote.FieldErrorDto
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** Summary of an active shared category membership (`api/openapi.yaml`). */
@Serializable
data class CategoryMembershipSummaryDto(
    val categoryUid: String,
    val role: String,
    val joinedAt: String,
) {
    override fun toString(): String =
        "CategoryMembershipSummaryDto(categoryUid=[REDACTED], " +
            "role=$role, joinedAt=$joinedAt)"
}

@Serializable
data class CategoryRecordDto(
    val name: String,
    val color: String? = null,
    val icon: String? = null,
    val sectionsEnabled: Boolean,
    val rank: String,
    val createdAt: Long,
    val updatedAt: Long,
) {
    override fun toString(): String = "CategoryRecordDto(name=[REDACTED], sectionsEnabled=$sectionsEnabled)"
}

@Serializable
data class TaskSectionRecordDto(
    val categoryUid: String,
    val name: String,
    val rank: String,
    val createdAt: Long,
    val updatedAt: Long,
) {
    override fun toString(): String = "TaskSectionRecordDto(categoryUid=[REDACTED], name=[REDACTED])"
}

@Serializable
data class TaskRecordDto(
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
    val periodicityInterval: Int,
    val repeatDays: List<Int>? = null,
    val monthDayOption: String? = null,
    val periodicityEndDate: String? = null,
    val rank: String,
    val nextInstanceUid: String? = null,
    val spawnEpoch: Int,
    val createdAt: Long,
    val updatedAt: Long,
) {
    override fun toString(): String =
        "TaskRecordDto(title=[REDACTED], description=[REDACTED], " +
            "isCompleted=$isCompleted, spawnEpoch=$spawnEpoch)"
}

/**
 * Envelope returned by pull and push endpoints. `entityType` stays a [String] so additive 2.1/3.0
 * enum values from newer backends never fail deserialization on 2.0 clients.
 */
@Serializable
data class SyncRecordEnvelopeDto(
    val uid: String,
    val entityType: String,
    val version: Long,
    val deleted: Boolean,
    val deletedAt: Long? = null,
    val updatedAt: Long,
    val payload: JsonObject? = null,
) {
    override fun toString(): String =
        "SyncRecordEnvelopeDto(uid=[REDACTED], entityType=$entityType, " +
            "version=$version, deleted=$deleted)"
}

@Serializable
data class SyncPullResponseDto(
    val cursor: String,
    val hasMore: Boolean,
    val serverTime: String,
    val tombstoneRetentionDays: Int = 180,
    val changes: List<SyncRecordEnvelopeDto>,
    val memberships: List<CategoryMembershipSummaryDto>,
) {
    override fun toString(): String =
        "SyncPullResponseDto(cursor=[REDACTED], hasMore=$hasMore, serverTime=$serverTime, " +
            "changesCount=${changes.size}, membershipsCount=${memberships.size})"
}

@Serializable
enum class SyncPushOperationDto {
    UPSERT,
    DELETE,
}

@Serializable
enum class SyncPushOutcomeDto {
    APPLIED,
    MERGED,
    TOMBSTONED,
    REJECTED,
}

@Serializable
data class SyncPushMutationDto(
    val uid: String,
    val entityType: String,
    val operation: SyncPushOperationDto,
    val baseVersion: Long? = null,
    val clientUpdatedAt: Long,
    val patch: JsonObject? = null,
) {
    override fun toString(): String =
        "SyncPushMutationDto(uid=[REDACTED], entityType=$entityType, " +
            "operation=$operation, baseVersion=$baseVersion)"
}

@Serializable
data class SyncPushRequestDto(
    val idempotencyKey: String,
    val cursor: String? = null,
    val mutations: List<SyncPushMutationDto>,
) {
    override fun toString(): String =
        "SyncPushRequestDto(idempotencyKey=[REDACTED], cursor=[REDACTED], " +
            "mutationsCount=${mutations.size})"
}

@Serializable
data class SyncItemErrorDto(
    val code: String,
    val detail: String,
    val retryable: Boolean,
    val errors: List<FieldErrorDto>? = null,
) {
    override fun toString(): String =
        "SyncItemErrorDto(code=$code, retryable=$retryable, " +
            "errorCount=${errors?.size ?: 0})"
}

@Serializable
data class SyncPushItemResultDto(
    val uid: String,
    val entityType: String,
    val status: SyncPushOutcomeDto,
    val record: SyncRecordEnvelopeDto? = null,
    val error: SyncItemErrorDto? = null,
) {
    override fun toString(): String =
        "SyncPushItemResultDto(uid=[REDACTED], entityType=$entityType, " +
            "status=$status, error=$error)"
}

@Serializable
data class SyncPushResponseDto(
    val idempotencyKey: String,
    val serverTime: String,
    val cursor: String,
    val results: List<SyncPushItemResultDto>,
) {
    override fun toString(): String =
        "SyncPushResponseDto(idempotencyKey=[REDACTED], serverTime=$serverTime, " +
            "cursor=[REDACTED], resultsCount=${results.size})"
}
