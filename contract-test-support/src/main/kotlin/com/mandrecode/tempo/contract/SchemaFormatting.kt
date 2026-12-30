package com.mandrecode.tempo.contract

import com.networknt.schema.Schema
import tools.jackson.databind.JsonNode
import com.networknt.schema.Error as SchemaError

internal fun validateWithFormats(
    schema: Schema,
    node: JsonNode,
): List<SchemaError> =
    schema.validate(node) { ctx ->
        ctx.executionConfig { cfg ->
            cfg.formatAssertionsEnabled(true)
        }
    }

internal fun normalizeLocation(rawLocation: String): String {
    val trimmed = rawLocation.removePrefix("$")
    if (trimmed.isEmpty()) return ""
    val segments =
        if (trimmed.startsWith("/")) {
            trimmed.removePrefix("/").split("/")
        } else {
            trimmed.removePrefix(".").split(".")
        }
    return buildString {
        for (segment in segments) {
            if (segment.isEmpty()) continue
            if (segment.all(Char::isDigit)) {
                append('[').append(segment).append(']')
            } else {
                append('.').append(segment)
            }
        }
    }
}

internal fun isUnderField(
    rawLocation: String,
    fieldName: String,
): Boolean {
    val loc = normalizeLocation(rawLocation)
    return loc == ".$fieldName" || loc.startsWith(".$fieldName.") || loc.startsWith(".$fieldName[")
}

internal fun toSchemaViolation(
    operation: String,
    direction: String,
    schema: String,
    basePath: String,
    error: SchemaError,
): ContractViolation {
    val rawLoc = normalizeLocation(error.instanceLocation.toString())
    val field =
        when {
            error.keyword == "required" && error.property != null -> {
                joinPath(basePath + rawLoc, error.property)
            }

            error.keyword == "additionalProperties" && error.property != null -> {
                joinPath(basePath + rawLoc, error.property)
            }

            else -> {
                if (rawLoc.isEmpty()) basePath else "$basePath$rawLoc"
            }
        }
    return ContractViolation(operation, direction, schema, field, error.message)
}

internal fun joinPath(
    base: String,
    segment: String,
): String = if (segment.startsWith("[")) "$base$segment" else "$base.$segment"
