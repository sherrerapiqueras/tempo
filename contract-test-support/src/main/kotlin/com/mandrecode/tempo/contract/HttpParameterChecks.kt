package com.mandrecode.tempo.contract

import tools.jackson.databind.JsonNode
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

private val UUID_REGEX =
    Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

internal fun validatePathParameters(
    spec: OpenApiSpec,
    pathTemplate: String,
    pathItemNode: JsonNode?,
    operationNode: JsonNode,
    actualPath: String,
    opLabel: String,
    violations: MutableList<ContractViolation>,
) {
    if ("?" in actualPath || !actualPath.startsWith("/")) {
        val message =
            if ("?" in actualPath) {
                "request path '$actualPath' must not contain a query string"
            } else {
                "request path '$actualPath' must start with '/'"
            }
        violations += ContractViolation(opLabel, DIR_REQUEST, "path", "path", message)
        return
    }
    val templateSegments = pathTemplate.removePrefix("/").split("/")
    val actualSegments = actualPath.removePrefix("/").split("/")
    val matchesShape =
        templateSegments.size == actualSegments.size &&
            templateSegments.zip(actualSegments).all { (tpl, act) ->
                (tpl.startsWith("{") && tpl.endsWith("}") && act.isNotEmpty()) || tpl == act
            }
    if (!matchesShape) {
        violations +=
            ContractViolation(
                opLabel,
                DIR_REQUEST,
                "path",
                "path",
                "request path '$actualPath' does not match template '$pathTemplate'",
            )
        return
    }
    val declared = mergeParameters(spec, pathItemNode, operationNode, "path")
    templateSegments.zip(actualSegments).forEach { (tpl, rawSegment) ->
        if (tpl.startsWith("{") && tpl.endsWith("}")) {
            val paramName = tpl.substring(1, tpl.length - 1)
            validateSinglePathParam(paramName, rawSegment, declared[paramName], opLabel, violations)
        }
    }
}

private fun validateSinglePathParam(
    paramName: String,
    rawSegment: String,
    paramSpec: JsonNode?,
    opLabel: String,
    violations: MutableList<ContractViolation>,
) {
    val decoded =
        try {
            URLDecoder.decode(rawSegment.replace("+", "%2B"), StandardCharsets.UTF_8)
        } catch (ex: IllegalArgumentException) {
            violations +=
                ContractViolation(
                    opLabel,
                    DIR_REQUEST,
                    "parameters",
                    "path:$paramName",
                    "invalid URL encoding in path segment '$rawSegment': ${ex.message ?: "malformed"}",
                )
            null
        } ?: return
    if (decoded.isEmpty()) {
        violations +=
            ContractViolation(
                opLabel,
                DIR_REQUEST,
                "parameters",
                "path:$paramName",
                "path parameter '$paramName' must not be empty",
            )
    } else {
        val schemaNode = paramSpec?.get("schema")
        if (schemaNode != null) {
            validateParameterValue("path:$paramName", decoded, schemaNode, opLabel, violations)
        }
    }
}

internal fun validateQueryParameters(
    spec: OpenApiSpec,
    pathItemNode: JsonNode?,
    operationNode: JsonNode,
    actual: Map<String, List<String>>,
    opLabel: String,
    violations: MutableList<ContractViolation>,
) {
    val declared = mergeParameters(spec, pathItemNode, operationNode, "query")
    actual.keys
        .filterNot { it in declared }
        .forEach { name ->
            violations +=
                ContractViolation(
                    opLabel,
                    DIR_REQUEST,
                    "parameters",
                    "query:$name",
                    "undeclared query parameter '$name'",
                )
        }

    declared.forEach { (name, paramSpec) ->
        val values = actual[name].orEmpty()
        if (paramSpec.get("required")?.asBoolean() == true && values.isEmpty()) {
            violations +=
                ContractViolation(
                    opLabel,
                    DIR_REQUEST,
                    "parameters",
                    "query:$name",
                    "required query parameter '$name' is missing",
                )
        }
        val schemaNode = paramSpec.get("schema")
        val isArray = schemaNode?.get("type")?.asString() == "array"
        if (!isArray && values.size > 1) {
            violations +=
                ContractViolation(
                    opLabel,
                    DIR_REQUEST,
                    "parameters",
                    "query:$name",
                    "expected single value, got ${values.size} values",
                )
        }
        if (schemaNode != null) {
            val itemSchema = if (isArray) schemaNode.get("items") ?: schemaNode else schemaNode
            values.forEach { rawValue ->
                validateParameterValue("query:$name", rawValue, itemSchema, opLabel, violations)
            }
        }
    }
}

private fun mergeParameters(
    spec: OpenApiSpec,
    pathItemNode: JsonNode?,
    operationNode: JsonNode,
    location: String,
): Map<String, JsonNode> {
    val merged = linkedMapOf<String, JsonNode>()
    listOfNotNull(pathItemNode?.get("parameters"), operationNode.get("parameters")).forEach { params ->
        params
            .map { spec.dereference(it) }
            .filter { it.get("in")?.asString() == location }
            .forEach { param -> merged[param.get("name").asString()] = param }
    }
    return merged
}

private fun validateParameterValue(
    field: String,
    rawValue: String,
    schemaNode: JsonNode,
    opLabel: String,
    violations: MutableList<ContractViolation>,
) {
    when (schemaNode.get("type")?.asString()) {
        "integer" -> validateIntegerValue(field, rawValue, schemaNode, opLabel, violations)
        "boolean" -> validateBooleanValue(field, rawValue, opLabel, violations)
        "string" -> validateStringValue(field, rawValue, schemaNode, opLabel, violations)
    }
}

private fun validateIntegerValue(
    field: String,
    rawValue: String,
    schemaNode: JsonNode,
    opLabel: String,
    violations: MutableList<ContractViolation>,
) {
    val parsed = rawValue.toLongOrNull()
    val min = schemaNode.get("minimum")?.asLong()
    val max = schemaNode.get("maximum")?.asLong()
    val error =
        when {
            parsed == null -> "expected integer, got '$rawValue'"
            isOutOfRange(parsed, min, max) -> "integer $parsed out of bounds [$min..$max]"
            else -> null
        }
    if (error != null) {
        violations += ContractViolation(opLabel, DIR_REQUEST, "parameters", field, error)
    }
}

private fun validateBooleanValue(
    field: String,
    rawValue: String,
    opLabel: String,
    violations: MutableList<ContractViolation>,
) {
    if (rawValue != "true" && rawValue != "false") {
        violations +=
            ContractViolation(
                opLabel,
                DIR_REQUEST,
                "parameters",
                field,
                "expected boolean ('true' or 'false'), got '$rawValue'",
            )
    }
}

private fun validateStringValue(
    field: String,
    rawValue: String,
    schemaNode: JsonNode,
    opLabel: String,
    violations: MutableList<ContractViolation>,
) {
    val minLen = schemaNode.get("minLength")?.asInt()?.toLong()
    val maxLen = schemaNode.get("maxLength")?.asInt()?.toLong()
    if (isOutOfRange(rawValue.length.toLong(), minLen, maxLen)) {
        violations +=
            ContractViolation(
                opLabel,
                DIR_REQUEST,
                "parameters",
                field,
                "length ${rawValue.length} out of bounds [$minLen..$maxLen]",
            )
    }
    if (schemaNode.get("format")?.asString() == "uuid" && !UUID_REGEX.matches(rawValue)) {
        violations +=
            ContractViolation(
                opLabel,
                DIR_REQUEST,
                "parameters",
                field,
                "expected valid UUID, got '$rawValue'",
            )
    }
    val pattern = schemaNode.get("pattern")?.asString()
    if (pattern != null && !Regex(pattern).containsMatchIn(rawValue)) {
        violations +=
            ContractViolation(
                opLabel,
                DIR_REQUEST,
                "parameters",
                field,
                "value '$rawValue' does not match pattern '$pattern'",
            )
    }
}

private fun isOutOfRange(
    value: Long,
    min: Long?,
    max: Long?,
): Boolean {
    val belowMin = min != null && value < min
    val aboveMax = max != null && value > max
    return belowMin || aboveMax
}
