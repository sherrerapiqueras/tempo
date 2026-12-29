package com.mandrecode.tempo.backend.features.sync.dto

import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.FieldError
import com.mandrecode.tempo.backend.features.sync.domain.model.CategoryMembership
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncCategory
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncEntityType
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncItemRejection
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPulledItem
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPushOperation
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPushOutcome
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncScopeRemoval
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTask
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTaskSection
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTombstone
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

@Serializable
data class CategoryMembershipSummaryDto(
    val categoryUid: String,
    val role: String,
    val joinedAt: String,
)

@Serializable
data class CategoryRecordDto(
    val name: String,
    val color: String? = null,
    val icon: String? = null,
    val sectionsEnabled: Boolean,
    val rank: String,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class TaskSectionRecordDto(
    val categoryUid: String,
    val name: String,
    val rank: String,
    val createdAt: Long,
    val updatedAt: Long,
)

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
)

@Serializable
data class SyncRecordEnvelopeDto(
    val uid: String,
    val entityType: SyncEntityType,
    val version: Long,
    val deleted: Boolean,
    val deletedAt: Long? = null,
    val updatedAt: Long,
    val payload: JsonObject? = null,
)

@Serializable
data class SyncPullResponseDto(
    val cursor: String,
    val hasMore: Boolean,
    val serverTime: String,
    val tombstoneRetentionDays: Int = SyncConstants.TOMBSTONE_RETENTION_DAYS,
    val changes: List<SyncRecordEnvelopeDto>,
    val memberships: List<CategoryMembershipSummaryDto>,
)

/**
 * Unified wire representation for `SyncUpsertMutation` and `SyncDeleteMutation` matching
 * `api/openapi.yaml` (`operation: "UPSERT" | "DELETE"`). Kept as a single DTO so
 * `AppDependencies.defaultJson()` retains its default `classDiscriminator`.
 */
@Serializable
data class SyncPushMutationDto(
    val uid: String,
    val entityType: SyncEntityType,
    val operation: SyncPushOperation,
    val baseVersion: Long? = null,
    val clientUpdatedAt: Long,
    val patch: JsonObject? = null,
)

@Serializable
data class SyncPushRequestDto(
    val idempotencyKey: String,
    val cursor: String? = null,
    val mutations: List<SyncPushMutationDto>,
)

@Serializable
data class SyncItemErrorDto(
    val code: ErrorCode,
    val detail: String,
    val retryable: Boolean,
    val errors: List<FieldError>? = null,
)

@Serializable
data class SyncPushItemResultDto(
    val uid: String,
    val entityType: SyncEntityType,
    val status: SyncPushOutcome,
    val record: SyncRecordEnvelopeDto? = null,
    val error: SyncItemErrorDto? = null,
)

@Serializable
data class SyncPushResponseDto(
    val idempotencyKey: String,
    val serverTime: String,
    val cursor: String,
    val results: List<SyncPushItemResultDto>,
)

internal object SyncDtoMapper {
    private val PAYLOAD_JSON =
        Json {
            encodeDefaults = true
            explicitNulls = false
        }

    fun CategoryMembership.toDto(): CategoryMembershipSummaryDto =
        CategoryMembershipSummaryDto(
            categoryUid = categoryUid.toString(),
            role = role.name,
            joinedAt = joinedAt.toString(),
        )

    fun SyncPulledItem.toEnvelopeDto(): SyncRecordEnvelopeDto =
        when (this) {
            is SyncPulledItem.Category -> record.toEnvelopeDto()
            is SyncPulledItem.Section -> record.toEnvelopeDto()
            is SyncPulledItem.Task -> record.toEnvelopeDto()
            is SyncPulledItem.Tombstone -> record.toEnvelopeDto()
            is SyncPulledItem.ScopeRemoval -> record.toEnvelopeDto()
        }

    fun SyncCategory.toEnvelopeDto(): SyncRecordEnvelopeDto =
        SyncRecordEnvelopeDto(
            uid = uid.toString(),
            entityType = SyncEntityType.CATEGORY,
            version = sync.version,
            deleted = false,
            deletedAt = null,
            updatedAt = sync.updatedAtMs,
            payload =
                PAYLOAD_JSON
                    .encodeToJsonElement(
                        CategoryRecordDto(
                            name = name,
                            color = color,
                            icon = icon,
                            sectionsEnabled = sectionsEnabled,
                            rank = rank,
                            createdAt = sync.createdAtMs,
                            updatedAt = sync.updatedAtMs,
                        ),
                    ).jsonObject,
        )

    fun SyncTaskSection.toEnvelopeDto(): SyncRecordEnvelopeDto =
        SyncRecordEnvelopeDto(
            uid = uid.toString(),
            entityType = SyncEntityType.TASK_SECTION,
            version = sync.version,
            deleted = false,
            deletedAt = null,
            updatedAt = sync.updatedAtMs,
            payload =
                PAYLOAD_JSON
                    .encodeToJsonElement(
                        TaskSectionRecordDto(
                            categoryUid = categoryUid.toString(),
                            name = name,
                            rank = rank,
                            createdAt = sync.createdAtMs,
                            updatedAt = sync.updatedAtMs,
                        ),
                    ).jsonObject,
        )

    fun SyncTask.toEnvelopeDto(): SyncRecordEnvelopeDto =
        SyncRecordEnvelopeDto(
            uid = uid.toString(),
            entityType = SyncEntityType.TASK,
            version = sync.version,
            deleted = false,
            deletedAt = null,
            updatedAt = sync.updatedAtMs,
            payload =
                PAYLOAD_JSON
                    .encodeToJsonElement(
                        TaskRecordDto(
                            title = title,
                            description = description,
                            isCompleted = completion.isCompleted,
                            completedAt = completion.completedAt,
                            categoryUid = placement.categoryUid.toString(),
                            sectionUid = placement.sectionUid?.toString(),
                            parentTaskUid = parentTaskUid?.toString(),
                            priority = scheduling.priority?.name,
                            reminderDate = scheduling.reminderDate,
                            periodicity = scheduling.recurrence.periodicity?.name,
                            periodicityInterval = scheduling.recurrence.periodicityInterval,
                            repeatDays = scheduling.recurrence.repeatDays,
                            monthDayOption = scheduling.recurrence.monthDayOption?.name,
                            periodicityEndDate = scheduling.recurrence.periodicityEndDate,
                            rank = rank,
                            nextInstanceUid = scheduling.nextInstanceUid?.toString(),
                            spawnEpoch = scheduling.spawnEpoch,
                            createdAt = sync.createdAtMs,
                            updatedAt = sync.updatedAtMs,
                        ),
                    ).jsonObject,
        )

    fun SyncTombstone.toEnvelopeDto(): SyncRecordEnvelopeDto =
        SyncRecordEnvelopeDto(
            uid = uid.toString(),
            entityType = entityType,
            version = version,
            deleted = true,
            deletedAt = deletedAtMs,
            updatedAt = deletedAtMs,
            payload = null,
        )

    fun SyncScopeRemoval.toEnvelopeDto(): SyncRecordEnvelopeDto =
        SyncRecordEnvelopeDto(
            uid = uid.toString(),
            entityType = entityType,
            version = version,
            deleted = true,
            deletedAt = removedAtMs,
            updatedAt = removedAtMs,
            payload = null,
        )

    fun SyncItemRejection.toDto(): SyncItemErrorDto =
        SyncItemErrorDto(
            code = code,
            detail = detail,
            retryable = retryable,
            errors = errors?.takeIf { it.isNotEmpty() },
        )
}
