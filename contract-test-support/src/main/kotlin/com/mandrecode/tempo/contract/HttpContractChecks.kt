package com.mandrecode.tempo.contract

import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode

internal const val DIR_REQUEST = "request"
internal const val DIR_RESPONSE = "response"
internal const val PROBLEM_JSON = "application/problem+json"
internal const val HEADER_REQUEST_ID = "X-Request-Id"
private const val HEADER_CACHE_CONTROL = "Cache-Control"
private const val HEADER_RETRY_AFTER = "Retry-After"
private const val HEADER_CONTENT_TYPE_OPTIONS = "X-Content-Type-Options"
private const val PROBLEM_TYPE_PREFIX = "https://tempo.mandrecode.com/errors/"
private const val MAX_REQUEST_ID_LEN = 128
private const val REF_KEY = "\$ref"

internal class HttpContractChecks(
    private val spec: OpenApiSpec,
    private val validateNode: (
        node: JsonNode,
        schemaName: String,
        basePath: String,
        operation: String,
        direction: String,
    ) -> List<ContractViolation>,
) {
    fun validateAuthHeader(
        operationNode: JsonNode,
        headers: Map<String, String>,
        opLabel: String,
        violations: MutableList<ContractViolation>,
    ) {
        val security = operationNode.get("security") ?: spec.root.get("security")
        val requiresBearer = security != null && security.isArray && security.any { it.has("BearerAuth") }
        if (!requiresBearer) return
        val auth = headerIgnoreCase(headers, "Authorization")
        if (auth == null || !auth.startsWith("Bearer ") || auth.removePrefix("Bearer ").isBlank()) {
            violations +=
                ContractViolation(
                    opLabel,
                    DIR_REQUEST,
                    "BearerAuth",
                    "header:Authorization",
                    "expected 'Bearer <token>' header, got '${auth ?: "missing"}'",
                )
        }
    }

    fun validateRequestBody(
        operationNode: JsonNode,
        request: HttpRequestSnapshot,
        opLabel: String,
        violations: MutableList<ContractViolation>,
    ) {
        val rawBodySpec = operationNode.get("requestBody")
        if (rawBodySpec == null) {
            if (!request.body.isNullOrBlank()) {
                violations +=
                    ContractViolation(
                        opLabel,
                        DIR_REQUEST,
                        "requestBody",
                        "$",
                        "operation declares no requestBody, but received ${request.body.length} char(s)",
                    )
            }
        } else {
            validateDeclaredRequestBody(spec.dereference(rawBodySpec), request, opLabel, violations)
        }
    }

    fun validateResponseHeaders(
        responseSpec: JsonNode,
        headers: Map<String, String>,
        opLabel: String,
        violations: MutableList<ContractViolation>,
    ) {
        val declaredHeaders = responseSpec.get("headers") ?: return
        declaredHeaders.propertyNames().forEach { headerName ->
            validateSingleHeader(headerName, headerIgnoreCase(headers, headerName), opLabel, violations)
        }
    }

    fun validateResponseBody(
        responseSpec: JsonNode,
        response: HttpResponseSnapshot,
        opLabel: String,
        violations: MutableList<ContractViolation>,
    ) {
        val contentNode = responseSpec.get("content")
        if (contentNode == null) {
            if (!response.body.isNullOrBlank()) {
                violations +=
                    ContractViolation(
                        opLabel,
                        DIR_RESPONSE,
                        "responseBody",
                        "$",
                        "response declares no body, but received ${response.body.length} char(s)",
                    )
            }
        } else {
            validateDeclaredResponseBody(contentNode, response, opLabel, violations)
        }
    }

    fun validateProblemInvariants(
        node: JsonNode,
        expectedStatus: Int,
        requestIdHeader: String?,
        opLabel: String,
        violations: MutableList<ContractViolation>,
    ) {
        val status = node.get("status")?.takeIf { it.isIntegralNumber }?.asInt()
        if (status != null && status != expectedStatus) {
            violations +=
                ContractViolation(
                    opLabel,
                    DIR_RESPONSE,
                    "ProblemDetails",
                    "$.status",
                    "must match HTTP status $expectedStatus, got $status",
                )
        }
        val instance = node.get("instance")?.takeIf { it.isString }?.asString()
        if (instance != null && "?" in instance) {
            violations +=
                ContractViolation(
                    opLabel,
                    DIR_RESPONSE,
                    "ProblemDetails",
                    "$.instance",
                    "must not contain a query string, got '$instance'",
                )
        }
        val correlationId = node.get("correlationId")?.takeIf { it.isString }?.asString()
        if (requestIdHeader != null && correlationId != requestIdHeader) {
            violations +=
                ContractViolation(
                    opLabel,
                    DIR_RESPONSE,
                    "ProblemDetails",
                    "$.correlationId",
                    "must match header $HEADER_REQUEST_ID ('$requestIdHeader'), got '${correlationId ?: "null"}'",
                )
        }
        val code = node.get("code")?.takeIf { it.isString }?.asString()
        val type = node.get("type")?.takeIf { it.isString }?.asString()
        if (code != null && type != null) {
            val expectedType = "$PROBLEM_TYPE_PREFIX${code.lowercase().replace('_', '-')}"
            if (type != expectedType) {
                violations +=
                    ContractViolation(
                        opLabel,
                        DIR_RESPONSE,
                        "ProblemDetails",
                        "$.type",
                        "must match '$expectedType' for code '$code', got '$type'",
                    )
            }
        }
    }

    fun parseJsonOrViolation(
        rawJson: String,
        operation: String,
        direction: String,
        schemaName: String,
        violations: MutableList<ContractViolation>,
    ): JsonNode? =
        try {
            spec.jsonMapper.readTree(rawJson)
        } catch (ex: JacksonException) {
            violations +=
                ContractViolation(
                    operation,
                    direction,
                    schemaName,
                    "$",
                    "invalid JSON: ${ex.message ?: ex::class.simpleName}",
                )
            null
        }

    private fun validateDeclaredRequestBody(
        bodySpec: JsonNode,
        request: HttpRequestSnapshot,
        opLabel: String,
        violations: MutableList<ContractViolation>,
    ) {
        val required = bodySpec.get("required")?.asBoolean() == true
        val contentNode = bodySpec.get("content")
        val expectedMedia = contentNode?.propertyNames()?.firstOrNull()
        if (contentNode != null && expectedMedia != null) {
            if (request.body.isNullOrBlank()) {
                if (required) {
                    violations +=
                        ContractViolation(opLabel, DIR_REQUEST, "requestBody", "$", "required requestBody is empty")
                }
            } else {
                checkMediaType(request.contentType, expectedMedia, opLabel, DIR_REQUEST, "requestBody", violations)
                val schemaSpec = contentNode.get(expectedMedia)?.get("schema")
                val schemaName = schemaSpec?.get(REF_KEY)?.asString()?.substringAfterLast("/")
                if (schemaSpec != null && schemaName == null) {
                    violations +=
                        ContractViolation(
                            opLabel,
                            DIR_REQUEST,
                            "requestBody",
                            "$",
                            "inline schema without \$ref is unsupported; extract to components/schemas",
                        )
                    return
                }
                val node =
                    if (schemaName != null) {
                        parseJsonOrViolation(request.body, opLabel, DIR_REQUEST, schemaName, violations)
                    } else {
                        null
                    }
                if (schemaName != null && node != null) {
                    violations += validateNode(node, schemaName, "$", opLabel, DIR_REQUEST)
                }
            }
        }
    }

    private fun validateDeclaredResponseBody(
        contentNode: JsonNode,
        response: HttpResponseSnapshot,
        opLabel: String,
        violations: MutableList<ContractViolation>,
    ) {
        val expectedMedia = contentNode.propertyNames().firstOrNull() ?: return
        checkMediaType(response.contentType, expectedMedia, opLabel, DIR_RESPONSE, "responseBody", violations)
        val body = response.body
        if (body.isNullOrBlank()) {
            violations += ContractViolation(opLabel, DIR_RESPONSE, "responseBody", "$", "response body is empty")
            return
        }
        val schemaSpec = contentNode.get(expectedMedia)?.get("schema")
        val schemaName = schemaSpec?.get(REF_KEY)?.asString()?.substringAfterLast("/")
        if (schemaSpec != null && schemaName == null) {
            violations +=
                ContractViolation(
                    opLabel,
                    DIR_RESPONSE,
                    "responseBody",
                    "$",
                    "inline schema without \$ref is unsupported; extract to components/schemas",
                )
        } else {
            val node =
                if (schemaName != null) {
                    parseJsonOrViolation(body, opLabel, DIR_RESPONSE, schemaName, violations)
                } else {
                    null
                }
            if (schemaName != null && node != null) {
                violations += validateNode(node, schemaName, "$", opLabel, DIR_RESPONSE)
                if (schemaName == "ProblemDetails") {
                    val requestId = headerIgnoreCase(response.headers, HEADER_REQUEST_ID)
                    validateProblemInvariants(node, response.status, requestId, opLabel, violations)
                }
            }
        }
    }
}

private fun validateSingleHeader(
    headerName: String,
    value: String?,
    opLabel: String,
    violations: MutableList<ContractViolation>,
) {
    val error =
        when (headerName) {
            HEADER_REQUEST_ID -> {
                validateRequestIdHeader(value)
            }

            HEADER_CACHE_CONTROL -> {
                if (value?.lowercase() != "no-store") "expected 'no-store', got '${value ?: "missing"}'" else null
            }

            HEADER_RETRY_AFTER -> {
                validateRetryAfterHeader(value)
            }

            HEADER_CONTENT_TYPE_OPTIONS -> {
                if (value?.trim()?.lowercase() != "nosniff") "expected 'nosniff', got '${value ?: "missing"}'" else null
            }

            else -> {
                if (value.isNullOrBlank()) "required header '$headerName' is missing or blank" else null
            }
        }
    if (error != null) {
        violations += ContractViolation(opLabel, DIR_RESPONSE, "headers", "header:$headerName", error)
    }
}

private fun validateRequestIdHeader(value: String?): String? =
    if (value.isNullOrBlank() || value.length > MAX_REQUEST_ID_LEN) {
        "expected non-blank header (<= $MAX_REQUEST_ID_LEN chars), got '${value ?: "missing"}'"
    } else {
        null
    }

private fun validateRetryAfterHeader(value: String?): String? {
    val seconds = value?.trim()?.toLongOrNull()
    return if (seconds == null || seconds < 1L) {
        "expected integer >= 1, got '${value ?: "missing"}'"
    } else {
        null
    }
}

private fun checkMediaType(
    actualRaw: String?,
    expected: String,
    opLabel: String,
    direction: String,
    schema: String,
    violations: MutableList<ContractViolation>,
) {
    if (normalizeMediaType(actualRaw) != expected) {
        violations +=
            ContractViolation(
                opLabel,
                direction,
                schema,
                "header:Content-Type",
                "expected '$expected', got '${actualRaw ?: "missing"}'",
            )
    }
}

internal fun normalizeMediaType(contentType: String?): String? =
    contentType
        ?.substringBefore(";")
        ?.trim()
        ?.lowercase()
        ?.takeIf { it.isNotEmpty() }

internal fun headerIgnoreCase(
    headers: Map<String, String>,
    name: String,
): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
