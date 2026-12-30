package com.mandrecode.tempo.contract

import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ObjectNode

internal const val MAX_PUSH_MUTATIONS = 100
internal const val MAX_UID_LEN = 128

internal val RECORD_SCHEMA_BY_ENTITY =
    mapOf(
        "CATEGORY" to "CategoryRecord",
        "TASK_SECTION" to "TaskSectionRecord",
        "TASK" to "TaskRecord",
        "SPACE" to "SpaceRecord",
        "HABIT" to "HabitRecord",
        "HABIT_CHAIN" to "HabitChainRecord",
        "HABIT_COMPLETION" to "HabitCompletionRecord",
        "HABIT_CHAIN_MEMBER" to "HabitChainMemberRecord",
        "FOCUS_SESSION" to "FocusSessionRecord",
        "TASK_ATTACHMENT" to "TaskAttachmentRecord",
        "USER_SETTINGS" to "UserSettingsRecord",
    )

internal val PATCH_SCHEMA_BY_ENTITY =
    mapOf(
        "CATEGORY" to "CategoryPatch",
        "TASK_SECTION" to "TaskSectionPatch",
        "TASK" to "TaskPatch",
        "SPACE" to "SpacePatch",
        "HABIT" to "HabitPatch",
        "HABIT_CHAIN" to "HabitChainPatch",
        "HABIT_COMPLETION" to "HabitCompletionPatch",
        "HABIT_CHAIN_MEMBER" to "HabitChainMemberPatch",
        "FOCUS_SESSION" to "FocusSessionPatch",
        "TASK_ATTACHMENT" to "TaskAttachmentPatch",
        "USER_SETTINGS" to "UserSettingsPatch",
    )

internal val ENTITY_TYPES = RECORD_SCHEMA_BY_ENTITY.keys
internal val PUSH_OUTCOMES = setOf("APPLIED", "MERGED", "TOMBSTONED", "REJECTED")
internal val ACCEPTED_OUTCOMES = setOf("APPLIED", "MERGED", "TOMBSTONED")

internal data class ValidationTarget(
    val operation: String,
    val direction: String,
    val schema: String,
    val basePath: String,
)

internal fun validateAllowedKeys(
    node: JsonNode,
    allowed: Set<String>,
    target: ValidationTarget,
): List<ContractViolation> =
    if (!node.isObject) {
        listOf(
            ContractViolation(
                target.operation,
                target.direction,
                target.schema,
                target.basePath,
                "must be a JSON object",
            ),
        )
    } else {
        node
            .propertyNames()
            .filterNot { it in allowed }
            .map { key ->
                val field = joinPath(target.basePath, key)
                ContractViolation(
                    target.operation,
                    target.direction,
                    target.schema,
                    field,
                    "unexpected property '$key'",
                )
            }
    }

internal fun validateRequiredKeys(
    node: JsonNode,
    required: Set<String>,
    target: ValidationTarget,
    violations: MutableList<ContractViolation>,
) {
    if (!node.isObject) return
    required
        .filterNot { node.has(it) }
        .forEach { key ->
            val field = joinPath(target.basePath, key)
            violations +=
                ContractViolation(
                    target.operation,
                    target.direction,
                    target.schema,
                    field,
                    "required property '$key' not found",
                )
        }
}

internal fun validateUidField(
    node: JsonNode,
    target: ValidationTarget,
    violations: MutableList<ContractViolation>,
) {
    val uid = node.get("uid") ?: return
    val text = if (uid.isString) uid.asString() else null
    if (text == null || text.isEmpty() || text.length > MAX_UID_LEN) {
        violations +=
            ContractViolation(
                target.operation,
                target.direction,
                target.schema,
                "${target.basePath}.uid",
                "must be a string of 1..$MAX_UID_LEN chars",
            )
    }
}

internal fun validateEntityTypeField(
    node: JsonNode,
    target: ValidationTarget,
    violations: MutableList<ContractViolation>,
) {
    val entityType = node.get("entityType") ?: return
    if (!entityType.isString || entityType.asString() !in ENTITY_TYPES) {
        violations +=
            ContractViolation(
                target.operation,
                target.direction,
                target.schema,
                "${target.basePath}.entityType",
                "must be a valid SyncEntityType, got ${entityType.asString()}",
            )
    }
}

internal fun validateInt64Field(
    node: JsonNode,
    fieldName: String,
    nullable: Boolean,
    target: ValidationTarget,
    violations: MutableList<ContractViolation>,
) {
    val value = node.get(fieldName) ?: return
    if (nullable && value.isNull) return
    if (!value.isIntegralNumber) {
        val hint = if (nullable) "must be an int64 integer or null" else "must be an int64 integer"
        violations +=
            ContractViolation(
                target.operation,
                target.direction,
                target.schema,
                "${target.basePath}.$fieldName",
                hint,
            )
    }
}

internal fun validateMinIntField(
    node: JsonNode,
    fieldName: String,
    min: Long,
    target: ValidationTarget,
    violations: MutableList<ContractViolation>,
) {
    val value = node.get(fieldName) ?: return
    if (!value.isIntegralNumber || value.asLong() < min) {
        violations +=
            ContractViolation(
                target.operation,
                target.direction,
                target.schema,
                "${target.basePath}.$fieldName",
                "must be an integer >= $min",
            )
    }
}

internal fun validateBooleanField(
    node: JsonNode,
    fieldName: String,
    target: ValidationTarget,
    violations: MutableList<ContractViolation>,
) {
    val value = node.get(fieldName) ?: return
    if (!value.isBoolean) {
        violations +=
            ContractViolation(
                target.operation,
                target.direction,
                target.schema,
                "${target.basePath}.$fieldName",
                "must be a boolean",
            )
    }
}

internal fun validateArraySize(
    spec: OpenApiSpec,
    root: JsonNode,
    fieldName: String,
    target: ValidationTarget,
    violations: MutableList<ContractViolation>,
) {
    val probe = root.deepCopy() as? ObjectNode ?: return
    probe.putArray(fieldName)
    validateWithFormats(spec.componentSchema(target.schema), probe)
        .filterNot { isUnderField(it.instanceLocation.toString(), fieldName) }
        .forEach { violations += toSchemaViolation(target.operation, target.direction, target.schema, "$", it) }
    val fieldNode = root.get(fieldName)
    if (fieldNode != null && !fieldNode.isArray) {
        violations +=
            ContractViolation(
                target.operation,
                target.direction,
                target.schema,
                "$.$fieldName",
                "must be an array",
            )
    }
}
