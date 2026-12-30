package com.mandrecode.tempo.contract

import tools.jackson.databind.JsonNode

/**
 * Domain-aware polymorphic narrowing for sync schemas so failures point directly at the offending
 * nested field instead of dumping noisy `oneOf`/`anyOf` branch mismatches.
 */
internal class SyncSchemaNarrower(
    private val spec: OpenApiSpec,
    private val validateNode: (
        node: JsonNode,
        schemaName: String,
        basePath: String,
        operation: String,
        direction: String,
    ) -> List<ContractViolation>,
) {
    fun validateSyncPushRequest(
        root: JsonNode,
        operation: String,
    ): List<ContractViolation> {
        if (!root.isObject) {
            return listOf(ContractViolation(operation, DIR_REQUEST, "SyncPushRequest", "$", "must be a JSON object"))
        }
        val target = ValidationTarget(operation, DIR_REQUEST, "SyncPushRequest", "$")
        val violations = mutableListOf<ContractViolation>()
        violations += validateAllowedKeys(root, PUSH_REQUEST_KEYS, target)
        if (!root.has("mutations")) {
            violations +=
                ContractViolation(
                    operation,
                    DIR_REQUEST,
                    target.schema,
                    "$.mutations",
                    "required property 'mutations' not found",
                )
        }
        validateTopLevelPushFields(root, target, violations)

        val mutations = root.get("mutations")
        if (mutations != null && mutations.isArray) {
            mutations.forEachIndexed { index, mutation ->
                violations += validateMutation(mutation, index, operation)
            }
        }
        return violations
    }

    fun validateSyncPullResponse(
        root: JsonNode,
        operation: String,
    ): List<ContractViolation> {
        if (!root.isObject) {
            return listOf(ContractViolation(operation, DIR_RESPONSE, "SyncPullResponse", "$", "must be a JSON object"))
        }
        val target = ValidationTarget(operation, DIR_RESPONSE, "SyncPullResponse", "$")
        val violations = mutableListOf<ContractViolation>()
        violations += validateAllowedKeys(root, PULL_RESPONSE_KEYS, target)
        if (!root.has("changes")) {
            violations +=
                ContractViolation(
                    operation,
                    DIR_RESPONSE,
                    target.schema,
                    "$.changes",
                    "required property 'changes' not found",
                )
        }
        validateArraySize(spec, root, "changes", target, violations)
        val changes = root.get("changes")
        if (changes != null && changes.isArray) {
            changes.forEachIndexed { index, envelope ->
                violations += validateRecordEnvelope(envelope, "$.changes[$index]", operation, DIR_RESPONSE)
            }
        }
        return violations
    }

    fun validateSyncPushResponse(
        root: JsonNode,
        operation: String,
    ): List<ContractViolation> {
        if (!root.isObject) {
            return listOf(ContractViolation(operation, DIR_RESPONSE, "SyncPushResponse", "$", "must be a JSON object"))
        }
        val target = ValidationTarget(operation, DIR_RESPONSE, "SyncPushResponse", "$")
        val violations = mutableListOf<ContractViolation>()
        violations += validateAllowedKeys(root, PUSH_RESPONSE_KEYS, target)
        if (!root.has("results")) {
            violations +=
                ContractViolation(
                    operation,
                    DIR_RESPONSE,
                    target.schema,
                    "$.results",
                    "required property 'results' not found",
                )
        }
        validateArraySize(spec, root, "results", target, violations)
        val results = root.get("results")
        if (results != null && results.isArray) {
            results.forEachIndexed { index, item ->
                violations += validatePushItemResult(item, "$.results[$index]", operation)
            }
        }
        return violations
    }

    fun validateRecordEnvelope(
        envelope: JsonNode,
        basePath: String,
        operation: String,
        direction: String,
    ): List<ContractViolation> {
        val target = ValidationTarget(operation, direction, "SyncRecordEnvelope", basePath)
        if (!envelope.isObject) {
            return listOf(ContractViolation(operation, direction, target.schema, basePath, "must be a JSON object"))
        }
        val violations = mutableListOf<ContractViolation>()
        violations += validateAllowedKeys(envelope, ENVELOPE_KEYS, target)
        validateRequiredKeys(envelope, ENVELOPE_REQUIRED, target, violations)
        validateUidField(envelope, target, violations)
        validateEntityTypeField(envelope, target, violations)
        validateMinIntField(envelope, "version", 1L, target, violations)
        validateBooleanField(envelope, "deleted", target, violations)
        validateInt64Field(envelope, "updatedAt", nullable = false, target, violations)
        validateInt64Field(envelope, "deletedAt", nullable = true, target, violations)

        val deleted = envelope.get("deleted")?.takeIf { it.isBoolean }?.asBoolean()
        val payload = envelope.get("payload")?.takeIf { !it.isNull && !it.isMissingNode }
        if (deleted == true) {
            validateTombstoneEnvelope(envelope, payload, target, violations)
        } else if (deleted == false) {
            validateLiveEnvelopePayload(envelope, payload, target, violations)
        }
        return violations
    }

    private fun validateTombstoneEnvelope(
        envelope: JsonNode,
        payload: JsonNode?,
        target: ValidationTarget,
        violations: MutableList<ContractViolation>,
    ) {
        val deletedAt = envelope.get("deletedAt")?.takeIf { !it.isNull && !it.isMissingNode }
        if (deletedAt == null) {
            violations +=
                ContractViolation(
                    target.operation,
                    target.direction,
                    target.schema,
                    "${target.basePath}.deletedAt",
                    "must be non-null when deleted=true",
                )
        }
        if (payload != null) {
            violations +=
                ContractViolation(
                    target.operation,
                    target.direction,
                    target.schema,
                    "${target.basePath}.payload",
                    "must be null or omitted when deleted=true",
                )
        }
    }

    private fun validateLiveEnvelopePayload(
        envelope: JsonNode,
        payload: JsonNode?,
        target: ValidationTarget,
        violations: MutableList<ContractViolation>,
    ) {
        val deletedAt = envelope.get("deletedAt")?.takeIf { !it.isNull && !it.isMissingNode }
        if (deletedAt != null) {
            violations +=
                ContractViolation(
                    target.operation,
                    target.direction,
                    target.schema,
                    "${target.basePath}.deletedAt",
                    "must be null or omitted when deleted=false",
                )
        }
        if (payload == null) {
            violations +=
                ContractViolation(
                    target.operation,
                    target.direction,
                    target.schema,
                    "${target.basePath}.payload",
                    "must be non-null when deleted=false",
                )
            return
        }
        val entityType = envelope.get("entityType")?.takeIf { it.isString }?.asString()
        val recordSchema = entityType?.let(RECORD_SCHEMA_BY_ENTITY::get) ?: return
        violations +=
            validateNode(
                payload,
                recordSchema,
                "${target.basePath}.payload",
                target.operation,
                target.direction,
            )
        val envUpdatedAt = envelope.get("updatedAt")?.takeIf { it.isIntegralNumber }?.asLong()
        val payloadUpdatedAt = payload.get("updatedAt")?.takeIf { it.isIntegralNumber }?.asLong()
        if (envUpdatedAt != null && payloadUpdatedAt != null && envUpdatedAt != payloadUpdatedAt) {
            violations +=
                ContractViolation(
                    target.operation,
                    target.direction,
                    target.schema,
                    "${target.basePath}.updatedAt",
                    "must match payload.updatedAt ($payloadUpdatedAt), got $envUpdatedAt",
                )
        }
    }

    private fun validateMutation(
        mutation: JsonNode,
        index: Int,
        operation: String,
    ): List<ContractViolation> {
        val basePath = "$.mutations[$index]"
        if (!mutation.isObject) {
            return listOf(
                ContractViolation(operation, DIR_REQUEST, "SyncPushMutation", basePath, "must be a JSON object"),
            )
        }
        val opNode = mutation.get("operation")
        val opValue = opNode?.takeIf { it.isString }?.asString()
        return when (opValue) {
            "UPSERT" -> {
                validateUpsertMutation(mutation, basePath, operation)
            }

            "DELETE" -> {
                validateNode(mutation, "SyncDeleteMutation", basePath, operation, DIR_REQUEST)
            }

            else -> {
                listOf(
                    ContractViolation(
                        operation,
                        DIR_REQUEST,
                        "SyncPushMutation",
                        "$basePath.operation",
                        "must be 'UPSERT' or 'DELETE', got ${opNode?.toString() ?: "missing"}",
                    ),
                )
            }
        }
    }

    private fun validateUpsertMutation(
        mutation: JsonNode,
        basePath: String,
        operation: String,
    ): List<ContractViolation> {
        val target = ValidationTarget(operation, DIR_REQUEST, "SyncUpsertMutation", basePath)
        val violations = mutableListOf<ContractViolation>()
        violations += validateAllowedKeys(mutation, UPSERT_KEYS, target)
        validateRequiredKeys(mutation, UPSERT_KEYS, target, violations)
        validateUidField(mutation, target, violations)
        validateEntityTypeField(mutation, target, violations)
        validateInt64Field(mutation, "clientUpdatedAt", nullable = false, target, violations)
        validateMinIntField(mutation, "baseVersion", 0L, target, violations)
        val patch = mutation.get("patch")
        if (patch != null && !patch.isObject) {
            violations +=
                ContractViolation(
                    operation,
                    DIR_REQUEST,
                    target.schema,
                    "$basePath.patch",
                    "must be a JSON object",
                )
        } else {
            val entityType = mutation.get("entityType")?.takeIf { it.isString }?.asString()
            val patchSchema = entityType?.let(PATCH_SCHEMA_BY_ENTITY::get)
            if (patch != null && patchSchema != null) {
                violations += validateNode(patch, patchSchema, "$basePath.patch", operation, DIR_REQUEST)
            }
        }
        return violations
    }

    private fun validatePushItemResult(
        item: JsonNode,
        basePath: String,
        operation: String,
    ): List<ContractViolation> {
        val target = ValidationTarget(operation, DIR_RESPONSE, "SyncPushItemResult", basePath)
        if (!item.isObject) {
            return listOf(ContractViolation(operation, DIR_RESPONSE, target.schema, basePath, "must be a JSON object"))
        }
        val violations = mutableListOf<ContractViolation>()
        violations += validateAllowedKeys(item, ITEM_RESULT_KEYS, target)
        validateRequiredKeys(item, ITEM_RESULT_REQUIRED, target, violations)
        validateUidField(item, target, violations)
        validateEntityTypeField(item, target, violations)
        val statusNode = item.get("status")
        val status = statusNode?.takeIf { it.isString }?.asString()
        if (statusNode != null && (status == null || status !in PUSH_OUTCOMES)) {
            violations +=
                ContractViolation(
                    operation,
                    DIR_RESPONSE,
                    target.schema,
                    "$basePath.status",
                    "must be one of $PUSH_OUTCOMES, got $statusNode",
                )
        }
        validateItemOutcomePayload(item, status, target, violations)
        return violations
    }

    private fun validateItemOutcomePayload(
        item: JsonNode,
        status: String?,
        target: ValidationTarget,
        violations: MutableList<ContractViolation>,
    ) {
        val record = item.get("record")?.takeIf { !it.isNull && !it.isMissingNode }
        val error = item.get("error")?.takeIf { !it.isNull && !it.isMissingNode }
        if (record != null) {
            violations += validateRecordEnvelope(record, "${target.basePath}.record", target.operation, DIR_RESPONSE)
        }
        if (error != null) {
            violations +=
                validateNode(
                    error,
                    "SyncItemError",
                    "${target.basePath}.error",
                    target.operation,
                    DIR_RESPONSE,
                )
        }
        if (status == "REJECTED" && error == null) {
            violations +=
                ContractViolation(
                    target.operation,
                    DIR_RESPONSE,
                    target.schema,
                    "${target.basePath}.error",
                    "must be non-null when status=REJECTED",
                )
        }
        if (status == "REJECTED" && record != null) {
            violations +=
                ContractViolation(
                    target.operation,
                    DIR_RESPONSE,
                    target.schema,
                    "${target.basePath}.record",
                    "must be null or omitted when status=REJECTED",
                )
        }
        if (status in ACCEPTED_OUTCOMES && record == null) {
            violations +=
                ContractViolation(
                    target.operation,
                    DIR_RESPONSE,
                    target.schema,
                    "${target.basePath}.record",
                    "must be non-null when status=$status",
                )
        }
        if (status in ACCEPTED_OUTCOMES && error != null) {
            violations +=
                ContractViolation(
                    target.operation,
                    DIR_RESPONSE,
                    target.schema,
                    "${target.basePath}.error",
                    "must be null or omitted when status=$status",
                )
        }
    }

    private fun validateTopLevelPushFields(
        root: JsonNode,
        target: ValidationTarget,
        violations: MutableList<ContractViolation>,
    ) {
        val probe =
            spec.jsonMapper.createObjectNode().apply {
                root.get("idempotencyKey")?.let { set("idempotencyKey", it) }
                root.get("cursor")?.let { set("cursor", it) }
                putArray("mutations")
            }
        validateWithFormats(spec.componentSchema("SyncPushRequest"), probe)
            .filterNot { isUnderField(it.instanceLocation.toString(), "mutations") || it.property == "mutations" }
            .forEach { violations += toSchemaViolation(target.operation, DIR_REQUEST, target.schema, "$", it) }

        val mutations = root.get("mutations")
        if (mutations != null) {
            when {
                !mutations.isArray -> {
                    violations +=
                        ContractViolation(
                            target.operation,
                            DIR_REQUEST,
                            target.schema,
                            "$.mutations",
                            "must be an array",
                        )
                }

                mutations.size() !in 1..MAX_PUSH_MUTATIONS -> {
                    violations +=
                        ContractViolation(
                            target.operation,
                            DIR_REQUEST,
                            target.schema,
                            "$.mutations",
                            "must contain between 1 and $MAX_PUSH_MUTATIONS items, got ${mutations.size()}",
                        )
                }
            }
        }
    }

    companion object {
        private val PUSH_REQUEST_KEYS = setOf("idempotencyKey", "cursor", "mutations")
        private val PULL_RESPONSE_KEYS =
            setOf("cursor", "hasMore", "serverTime", "tombstoneRetentionDays", "changes", "memberships")
        private val PUSH_RESPONSE_KEYS = setOf("idempotencyKey", "serverTime", "cursor", "results")
        private val UPSERT_KEYS = setOf("uid", "entityType", "operation", "baseVersion", "clientUpdatedAt", "patch")
        private val ENVELOPE_KEYS =
            setOf("uid", "entityType", "version", "deleted", "deletedAt", "updatedAt", "payload")
        private val ENVELOPE_REQUIRED = setOf("uid", "entityType", "version", "deleted", "updatedAt")
        private val ITEM_RESULT_KEYS = setOf("uid", "entityType", "status", "record", "error")
        private val ITEM_RESULT_REQUIRED = setOf("uid", "entityType", "status")
    }
}
