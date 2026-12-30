package com.mandrecode.tempo.contract

import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode

internal const val DIR_REQUEST = "request"
internal const val DIR_RESPONSE = "response"
internal const val PROBLEM_JSON = "application/problem+json"
internal const val HEADER_REQUEST_ID = "X-Request-Id"
private const val HEADER_CACHE_CONTROL = "Cache-Control"
private const val HEADER_RETRY_AFTER = "Retry-After"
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

    fun validateQueryParameters(
        operationNode: JsonNode,
        actual: Map<String, List<String>>,
        opLabel: String,
        violations: MutableList<ContractViolation>,
    ) {
        val declared =
            operationNode
                .get("parameters")
                ?.map { spec.dereference(it) }
                ?.filter { it.get("in")?.asString() == "query" }
                ?.associateBy { it.get("name").asString() }
                .orEmpty()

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
            if (schemaNode != null && values.isNotEmpty()) {
                validateQueryValue(name, values.first(), schemaNode, opLabel, violations)
            }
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
                val schemaName =
                    contentNode
                        .get(expectedMedia)
                        ?.get("schema")
                        ?.get(REF_KEY)
                        ?.asString()
                        ?.substringAfterLast("/")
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
        val schemaName =
            contentNode
                .get(expectedMedia)
                ?.get("schema")
                ?.get(REF_KEY)
                ?.asString()
                ?.substringAfterLast("/")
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

private fun validateQueryValue(
    name: String,
    rawValue: String,
    schemaNode: JsonNode,
    opLabel: String,
    violations: MutableList<ContractViolation>,
) {
    when (schemaNode.get("type")?.asString()) {
        "integer" -> validateIntegerQuery(name, rawValue, schemaNode, opLabel, violations)
        "boolean" -> validateBooleanQuery(name, rawValue, opLabel, violations)
        "string" -> validateStringQuery(name, rawValue, schemaNode, opLabel, violations)
    }
}

private fun validateIntegerQuery(
    name: String,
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
        violations += ContractViolation(opLabel, DIR_REQUEST, "parameters", "query:$name", error)
    }
}

private fun validateBooleanQuery(
    name: String,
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
                "query:$name",
                "expected boolean ('true' or 'false'), got '$rawValue'",
            )
    }
}

private fun validateStringQuery(
    name: String,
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
                "query:$name",
                "length ${rawValue.length} out of bounds [$minLen..$maxLen]",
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
