package com.mandrecode.tempo.backend.features.sync.domain.service

import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.FieldError
import com.mandrecode.tempo.backend.features.sync.domain.model.MonthDayOption
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncItemRejection
import com.mandrecode.tempo.backend.features.sync.domain.model.TaskPeriodicity
import com.mandrecode.tempo.backend.features.sync.domain.model.TaskPriority
import kotlinx.serialization.json.JsonObject
import java.util.UUID

/**
 * Validated sparse patch for `CATEGORY`. Explicit `null` vs omitted keys are preserved via [present].
 */
data class ParsedCategoryPatch(
    val present: Set<String>,
    val name: String? = null,
    val color: String? = null,
    val icon: String? = null,
    val sectionsEnabled: Boolean? = null,
    val rank: String? = null,
    val createdAtMs: Long? = null,
)

data class ParsedSectionPatch(
    val present: Set<String>,
    val categoryUid: UUID? = null,
    val name: String? = null,
    val rank: String? = null,
    val createdAtMs: Long? = null,
)

data class ParsedTaskCompletionPatch(
    val isCompleted: Boolean,
    val completedAt: String?,
)

data class ParsedTaskRecurrencePatch(
    val periodicity: TaskPeriodicity?,
    val periodicityInterval: Int,
    val repeatDays: List<Int>?,
    val monthDayOption: MonthDayOption?,
    val periodicityEndDate: String?,
)

data class ParsedTaskPlacementPatch(
    val categoryUid: UUID,
    val sectionUid: UUID?,
)

data class ParsedTaskPatch(
    val present: Set<String>,
    val text: ParsedTaskTextPatch = ParsedTaskTextPatch(),
    val links: ParsedTaskLinksPatch = ParsedTaskLinksPatch(),
    val completion: ParsedTaskCompletionPatch? = null,
    val recurrence: ParsedTaskRecurrencePatch? = null,
    val placement: ParsedTaskPlacementPatch? = null,
)

data class ParsedTaskTextPatch(
    val title: String? = null,
    val description: String? = null,
    val rank: String? = null,
    val createdAtMs: Long? = null,
)

data class ParsedTaskLinksPatch(
    val parentTaskUid: UUID? = null,
    val priority: TaskPriority? = null,
    val reminderDate: String? = null,
    val nextInstanceUid: UUID? = null,
    val spawnEpoch: Int? = null,
)

sealed interface PatchValidationResult<out T> {
    data class Valid<T>(
        val patch: T,
    ) : PatchValidationResult<T>

    data class Invalid(
        val rejection: SyncItemRejection,
    ) : PatchValidationResult<Nothing>
}

/**
 * Strict validator for sparse `JsonObject` merge patches matching `api/openapi.yaml` 3.1 rules.
 */
object SyncPatchValidator {
    const val GROUP_COMPLETION = "completion"
    const val GROUP_RECURRENCE = "recurrence"
    const val GROUP_PLACEMENT = "placement"

    private val CATEGORY_KEYS = setOf("name", "color", "icon", "sectionsEnabled", "rank", "createdAt")
    private val SECTION_KEYS = setOf("categoryUid", "name", "rank", "createdAt")
    private val COMPLETION_KEYS = setOf("isCompleted", "completedAt")
    private val RECURRENCE_KEYS =
        setOf("periodicity", "periodicityInterval", "repeatDays", "monthDayOption", "periodicityEndDate")
    private val PLACEMENT_KEYS = setOf("categoryUid", "sectionUid")
    private val TASK_CREATE_REQUIRED =
        listOf("title", "description", "isCompleted", "categoryUid", "periodicityInterval", "rank", "spawnEpoch")
    private val TASK_KEYS =
        setOf(
            "title",
            "description",
            "parentTaskUid",
            "priority",
            "reminderDate",
            "rank",
            "nextInstanceUid",
            "spawnEpoch",
            "createdAt",
        ) + COMPLETION_KEYS + RECURRENCE_KEYS + PLACEMENT_KEYS

    fun parseUuid(raw: String): UUID? = parseSyncUuid(raw)

    fun validateCategoryPatch(
        categoryUid: UUID,
        json: JsonObject,
    ): PatchValidationResult<ParsedCategoryPatch> {
        if (categoryUid == SyncConstants.INBOX_CATEGORY_UID) {
            return inboxRejected()
        }
        val errors = mutableListOf<FieldError>()
        checkAllowedKeys(json, CATEGORY_KEYS, errors)
        val patch =
            ParsedCategoryPatch(
                present = json.keys,
                name = readOptionalNonBlankString(json, "name", SyncConstants.MAX_CATEGORY_NAME_LENGTH, errors),
                color = readNullableString(json, "color", SyncConstants.MAX_COLOR_LENGTH, errors),
                icon = readNullableString(json, "icon", SyncConstants.MAX_ICON_LENGTH, errors),
                sectionsEnabled = readOptionalBoolean(json, "sectionsEnabled", errors),
                rank = readOptionalRank(json, errors),
                createdAtMs = readOptionalLong(json, "createdAt", errors),
            )
        return if (errors.isNotEmpty()) validationRejected(errors) else PatchValidationResult.Valid(patch)
    }

    fun validateSectionPatch(
        json: JsonObject,
        isCreate: Boolean,
    ): PatchValidationResult<ParsedSectionPatch> {
        val errors = mutableListOf<FieldError>()
        checkAllowedKeys(json, SECTION_KEYS, errors)
        val categoryUid = readOptionalUuid(json, "categoryUid", errors)
        if (categoryUid == SyncConstants.INBOX_CATEGORY_UID) {
            return inboxRejected()
        }
        val patch =
            ParsedSectionPatch(
                present = json.keys,
                categoryUid = categoryUid,
                name = readOptionalNonBlankString(json, "name", SyncConstants.MAX_SECTION_NAME_LENGTH, errors),
                rank = readOptionalRank(json, errors),
                createdAtMs = readOptionalLong(json, "createdAt", errors),
            )
        if (isCreate) {
            requireKeysForCreate(json, listOf("categoryUid", "name", "rank"), errors)
        }
        return if (errors.isNotEmpty()) validationRejected(errors) else PatchValidationResult.Valid(patch)
    }

    fun validateTaskPatch(
        taskUid: UUID,
        json: JsonObject,
        isCreate: Boolean,
    ): PatchValidationResult<ParsedTaskPatch> {
        val errors = mutableListOf<FieldError>()
        checkAllowedKeys(json, TASK_KEYS, errors)
        val placement = parsePlacementGroup(json, isCreate, errors)
        if (placement?.categoryUid == SyncConstants.INBOX_CATEGORY_UID) {
            return inboxRejected()
        }
        val patch =
            ParsedTaskPatch(
                present = json.keys,
                text = parseTaskText(json, errors),
                links = parseTaskLinks(taskUid, json, errors),
                completion = parseCompletionGroup(json, isCreate, errors),
                recurrence = parseRecurrenceGroup(json, isCreate, errors),
                placement = placement,
            )
        if (isCreate) {
            requireKeysForCreate(json, TASK_CREATE_REQUIRED, errors)
        }
        return if (errors.isNotEmpty()) validationRejected(errors) else PatchValidationResult.Valid(patch)
    }

    private fun parseTaskText(
        json: JsonObject,
        errors: MutableList<FieldError>,
    ): ParsedTaskTextPatch =
        ParsedTaskTextPatch(
            title = readOptionalNonBlankString(json, "title", SyncConstants.MAX_TASK_TITLE_LENGTH, errors),
            description =
                readOptionalStringAllowEmpty(
                    json = json,
                    key = "description",
                    maxLength = SyncConstants.MAX_TASK_DESCRIPTION_LENGTH,
                    errors = errors,
                ),
            rank = readOptionalRank(json, errors),
            createdAtMs = readOptionalLong(json, "createdAt", errors),
        )

    private fun parseTaskLinks(
        taskUid: UUID,
        json: JsonObject,
        errors: MutableList<FieldError>,
    ): ParsedTaskLinksPatch {
        val parentTaskUid = readNullableUuid(json, "parentTaskUid", errors)
        if (parentTaskUid == taskUid) {
            errors += FieldError("parentTaskUid", "Task cannot be its own parent.")
        }
        return ParsedTaskLinksPatch(
            parentTaskUid = parentTaskUid,
            priority = readNullableEnum(json, "priority", TaskPriority.entries, errors),
            reminderDate = readNullableLocalDateTime(json, "reminderDate", errors),
            nextInstanceUid = readNullableUuid(json, "nextInstanceUid", errors),
            spawnEpoch = readOptionalInt(json, "spawnEpoch", minValue = 0, errors = errors),
        )
    }

    private fun parseCompletionGroup(
        json: JsonObject,
        isCreate: Boolean,
        errors: MutableList<FieldError>,
    ): ParsedTaskCompletionPatch? =
        if (COMPLETION_KEYS.none { it in json }) {
            null
        } else {
            if (!isCreate) checkAtomicGroup(json, COMPLETION_KEYS, GROUP_COMPLETION, errors)
            val isCompleted = readOptionalBoolean(json, "isCompleted", errors)
            val completedAt = readNullableLocalDateTime(json, "completedAt", errors)
            isCompleted?.let { ParsedTaskCompletionPatch(isCompleted = it, completedAt = completedAt) }
        }

    private fun parseRecurrenceGroup(
        json: JsonObject,
        isCreate: Boolean,
        errors: MutableList<FieldError>,
    ): ParsedTaskRecurrencePatch? =
        if (RECURRENCE_KEYS.none { it in json }) {
            null
        } else {
            if (!isCreate) checkAtomicGroup(json, RECURRENCE_KEYS, GROUP_RECURRENCE, errors)
            val periodicity = readNullableEnum(json, "periodicity", TaskPeriodicity.entries, errors)
            val interval =
                readOptionalInt(json, "periodicityInterval", SyncConstants.MIN_PERIODICITY_INTERVAL, errors)
                    ?: if (isCreate) SyncConstants.MIN_PERIODICITY_INTERVAL else null
            val repeatDays = readNullableRepeatDays(json, errors)
            val monthDayOption = readNullableEnum(json, "monthDayOption", MonthDayOption.entries, errors)
            val endDate = readNullableLocalDate(json, "periodicityEndDate", errors)
            interval?.let {
                ParsedTaskRecurrencePatch(
                    periodicity = periodicity,
                    periodicityInterval = it,
                    repeatDays = repeatDays,
                    monthDayOption = monthDayOption,
                    periodicityEndDate = endDate,
                )
            }
        }

    private fun parsePlacementGroup(
        json: JsonObject,
        isCreate: Boolean,
        errors: MutableList<FieldError>,
    ): ParsedTaskPlacementPatch? =
        if (PLACEMENT_KEYS.none { it in json }) {
            null
        } else {
            if (!isCreate) checkAtomicGroup(json, PLACEMENT_KEYS, GROUP_PLACEMENT, errors)
            val categoryUid = readOptionalUuid(json, "categoryUid", errors)
            val sectionUid = readNullableUuid(json, "sectionUid", errors)
            categoryUid?.let { ParsedTaskPlacementPatch(categoryUid = it, sectionUid = sectionUid) }
        }

    private fun inboxRejected(): PatchValidationResult.Invalid =
        PatchValidationResult.Invalid(
            SyncItemRejection(
                code = ErrorCode.INBOX_NOT_SHAREABLE,
                detail = "The default Inbox category cannot be shared or synced.",
            ),
        )

    private fun validationRejected(errors: List<FieldError>): PatchValidationResult.Invalid =
        PatchValidationResult.Invalid(
            SyncItemRejection(
                code = ErrorCode.VALIDATION_FAILED,
                detail = "One or more patch fields failed validation.",
                errors = errors,
            ),
        )
}
