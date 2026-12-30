package com.mandrecode.tempo.contract

import tools.jackson.databind.JsonNode
import java.nio.file.Path

/**
 * OpenAPI 3.1 contract validator shared by `:backend` (JUnit 5) and `:app` (JUnit 4) test suites.
 *
 * Pure Kotlin API throwing standard [AssertionError] on violations so neither runtime test
 * framework leaks into `implementation` scope.
 */
class OpenApiContractValidator internal constructor(
    private val spec: OpenApiSpec,
) {
    private val syncNarrower = SyncSchemaNarrower(spec, ::validateNodeAgainstSchema)
    private val httpChecks = HttpContractChecks(spec, ::validateNodeAgainstSchema)

    fun assertValidRequest(
        pathTemplate: String,
        request: HttpRequestSnapshot,
    ) {
        validateRequest(pathTemplate, request).assertValid()
    }

    fun validateRequest(
        pathTemplate: String,
        request: HttpRequestSnapshot,
    ): ContractValidationResult {
        val method = request.method.uppercase()
        val opLabel = "$method $pathTemplate"
        val pathItemNode = spec.root.get("paths")?.get(pathTemplate)
        val operationNode = pathItemNode?.get(method.lowercase())
        return if (operationNode == null) {
            singleViolation(opLabel, DIR_REQUEST, "paths", pathTemplate, "operation not declared in spec")
        } else {
            val violations = mutableListOf<ContractViolation>()
            httpChecks.validateAuthHeader(operationNode, request.headers, opLabel, violations)
            validatePathParameters(spec, pathTemplate, pathItemNode, operationNode, request.path, opLabel, violations)
            validateQueryParameters(spec, pathItemNode, operationNode, request.queryParams, opLabel, violations)
            httpChecks.validateRequestBody(operationNode, request, opLabel, violations)
            ContractValidationResult(violations)
        }
    }

    fun assertValidResponse(
        pathTemplate: String,
        method: String,
        response: HttpResponseSnapshot,
    ) {
        validateResponse(pathTemplate, method, response).assertValid()
    }

    fun validateResponse(
        pathTemplate: String,
        method: String,
        response: HttpResponseSnapshot,
    ): ContractValidationResult {
        val normalizedMethod = method.uppercase()
        val opLabel = "$normalizedMethod $pathTemplate (status ${response.status})"
        val operationNode = findOperation(spec, pathTemplate, normalizedMethod)
        val rawResponseSpec = operationNode?.get("responses")?.get(response.status.toString())
        return when {
            operationNode == null -> {
                singleViolation(opLabel, DIR_RESPONSE, "paths", pathTemplate, "operation not declared in spec")
            }

            rawResponseSpec == null -> {
                singleViolation(
                    opLabel,
                    DIR_RESPONSE,
                    "responses",
                    "status",
                    "HTTP status ${response.status} is not declared for $normalizedMethod $pathTemplate",
                )
            }

            else -> {
                val responseSpec = spec.dereference(rawResponseSpec)
                val violations = mutableListOf<ContractViolation>()
                httpChecks.validateResponseHeaders(responseSpec, response.headers, opLabel, violations)
                httpChecks.validateResponseBody(responseSpec, response, opLabel, violations)
                ContractValidationResult(violations)
            }
        }
    }

    fun assertValidProblemDetails(
        operationLabel: String,
        response: HttpResponseSnapshot,
    ) {
        validateProblemDetails(operationLabel, response).assertValid()
    }

    fun validateProblemDetails(
        operationLabel: String,
        response: HttpResponseSnapshot,
    ): ContractValidationResult {
        val violations = mutableListOf<ContractViolation>()
        if (normalizeMediaType(response.contentType) != PROBLEM_JSON) {
            violations +=
                ContractViolation(
                    operationLabel,
                    DIR_RESPONSE,
                    "ProblemDetails",
                    "header:Content-Type",
                    "expected '$PROBLEM_JSON', got '${response.contentType ?: "missing"}'",
                )
        }
        val requestId = headerIgnoreCase(response.headers, HEADER_REQUEST_ID)
        if (requestId.isNullOrBlank()) {
            violations +=
                ContractViolation(
                    operationLabel,
                    DIR_RESPONSE,
                    "ProblemDetails",
                    "header:$HEADER_REQUEST_ID",
                    "required header '$HEADER_REQUEST_ID' is missing or blank",
                )
        }
        val body = response.body
        if (body.isNullOrBlank()) {
            violations +=
                ContractViolation(operationLabel, DIR_RESPONSE, "ProblemDetails", "$", "response body is empty")
        } else {
            val node = httpChecks.parseJsonOrViolation(body, operationLabel, DIR_RESPONSE, "ProblemDetails", violations)
            if (node != null) {
                violations += validateNodeAgainstSchema(node, "ProblemDetails", "$", operationLabel, DIR_RESPONSE)
                httpChecks.validateProblemInvariants(node, response.status, requestId, operationLabel, violations)
            }
        }
        return ContractValidationResult(violations)
    }

    fun validateSchema(
        schemaName: String,
        jsonBody: String,
        contextLabel: String = schemaName,
    ): ContractValidationResult {
        val violations = mutableListOf<ContractViolation>()
        val node =
            httpChecks.parseJsonOrViolation(jsonBody, contextLabel, "schema", schemaName, violations)
                ?: return ContractValidationResult(violations)
        violations += validateNodeAgainstSchema(node, schemaName, "$", contextLabel, "schema")
        return ContractValidationResult(violations)
    }

    fun enumValues(schemaName: String): List<String> {
        val schemaNode =
            spec.resolveNode("#/components/schemas/$schemaName")
                ?: error("Schema '$schemaName' not found in ${spec.specPath}")
        val enumNode =
            schemaNode.get("enum")
                ?: error("Schema '$schemaName' has no enum values in ${spec.specPath}")
        return buildList {
            for (i in 0 until enumNode.size()) {
                add(enumNode.get(i).asString())
            }
        }
    }

    fun allInlineExamples(): List<SpecExample> =
        buildList {
            collectPathExamples(spec, this)
            collectComponentResponseExamples(spec, this)
        }

    private fun validateNodeAgainstSchema(
        node: JsonNode,
        schemaName: String,
        basePath: String,
        operation: String,
        direction: String,
    ): List<ContractViolation> =
        when (schemaName) {
            "SyncPushRequest" -> {
                syncNarrower.validateSyncPushRequest(node, operation)
            }

            "SyncPullResponse" -> {
                syncNarrower.validateSyncPullResponse(node, operation)
            }

            "SyncPushResponse" -> {
                syncNarrower.validateSyncPushResponse(node, operation)
            }

            "SyncRecordEnvelope" -> {
                syncNarrower.validateRecordEnvelope(node, basePath, operation, direction)
            }

            else -> {
                val schema = spec.componentSchema(schemaName)
                validateWithFormats(schema, node).map { error ->
                    toSchemaViolation(operation, direction, schemaName, basePath, error)
                }
            }
        }

    companion object {
        @Volatile
        private var cachedDefault: OpenApiContractValidator? = null

        fun loadDefault(): OpenApiContractValidator =
            cachedDefault ?: synchronized(this) {
                cachedDefault ?: OpenApiContractValidator(OpenApiSpec.load()).also { cachedDefault = it }
            }

        fun fromPath(specPath: Path): OpenApiContractValidator = OpenApiContractValidator(OpenApiSpec.load(specPath))
    }
}

private fun findOperation(
    spec: OpenApiSpec,
    pathTemplate: String,
    method: String,
): JsonNode? =
    spec.root
        .get("paths")
        ?.get(pathTemplate)
        ?.get(method.lowercase())

private fun singleViolation(
    operation: String,
    direction: String,
    schema: String,
    field: String,
    message: String,
): ContractValidationResult =
    ContractValidationResult(
        listOf(ContractViolation(operation, direction, schema, field, message)),
    )
