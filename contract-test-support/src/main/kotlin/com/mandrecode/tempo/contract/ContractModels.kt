package com.mandrecode.tempo.contract

/**
 * Snapshot of an outgoing HTTP request verified against `api/openapi.yaml`.
 */
data class HttpRequestSnapshot(
    val method: String,
    val path: String,
    val queryParams: Map<String, List<String>> = emptyMap(),
    val headers: Map<String, String> = emptyMap(),
    val contentType: String? = null,
    val body: String? = null,
)

/**
 * Snapshot of an HTTP response verified against `api/openapi.yaml`.
 */
data class HttpResponseSnapshot(
    val status: Int,
    val headers: Map<String, String> = emptyMap(),
    val contentType: String? = null,
    val body: String? = null,
)

/**
 * Single actionable contract violation identifying operation, direction, schema, field, and reason.
 */
data class ContractViolation(
    val operation: String,
    val direction: String,
    val schema: String,
    val field: String,
    val message: String,
)

/**
 * Result of validating an HTTP request, HTTP response, or JSON schema payload.
 */
data class ContractValidationResult(
    val violations: List<ContractViolation>,
) {
    val isValid: Boolean
        get() = violations.isEmpty()

    fun formatMessage(): String =
        if (violations.isEmpty()) {
            "OpenAPI contract validation succeeded."
        } else {
            val grouped = violations.groupBy { "${it.operation} [${it.direction}]" }
            buildString {
                grouped.forEach { (header, items) ->
                    appendLine("OpenAPI contract violation(s) in $header:")
                    items.forEach { item ->
                        appendLine("  - [schema: ${item.schema}] ${item.field}: ${item.message}")
                    }
                }
            }.trimEnd()
        }

    fun assertValid() {
        if (!isValid) {
            throw AssertionError(formatMessage())
        }
    }

    companion object {
        val VALID = ContractValidationResult(emptyList())
    }
}

/**
 * Inline `example` or `examples` entry extracted from `api/openapi.yaml` for self-validation.
 */
data class SpecExample(
    val name: String,
    val schemaRef: String,
    val jsonValue: String,
)
