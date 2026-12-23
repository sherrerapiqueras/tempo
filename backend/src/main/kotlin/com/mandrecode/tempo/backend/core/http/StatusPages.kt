package com.mandrecode.tempo.backend.core.http

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.plugins.BadRequestException
import io.ktor.server.plugins.ContentTransformationException
import io.ktor.server.plugins.callid.callId
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.plugins.statuspages.StatusPagesConfig
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.util.AttributeKey
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory
import java.sql.SQLException
import java.util.Collections
import java.util.IdentityHashMap

private val logger = LoggerFactory.getLogger("com.mandrecode.tempo.backend.core.http.StatusPages")

private const val GENERIC_INTERNAL_ERROR_DETAIL = "An unexpected internal error occurred."
private const val GENERIC_BAD_REQUEST_DETAIL = "The request payload or parameters are malformed."
private const val GENERIC_NOT_FOUND_DETAIL = "The requested resource was not found."
private const val MAX_CAUSE_CHAIN_DEPTH = 10

/**
 * Marks a call whose response body has already been rendered explicitly (for example HTML error
 * pages on `/account/delete`) so [StatusPages] does not overwrite it with JSON [ProblemDetails].
 */
val SkipProblemStatusPagesKey: AttributeKey<Boolean> = AttributeKey("SkipProblemStatusPages")

fun Application.installErrorHandling(json: Json) {
    install(StatusPages) {
        registerExceptionHandlers(json)
        registerStatusHandlers(json)
    }
}

private fun StatusPagesConfig.registerExceptionHandlers(json: Json) {
    exception<RateLimitedException> { call, cause ->
        call.response.header(HttpHeaders.RetryAfter, cause.retryAfterSeconds.coerceAtLeast(1L).toString())
        call.respondProblem(
            json = json,
            status = cause.errorCode.httpStatus,
            errorCode = cause.errorCode,
            detail = cause.detail,
            retryable = cause.retryable,
            errors = cause.errors,
        )
    }

    exception<ApiException> { call, cause ->
        call.respondProblem(
            json = json,
            status = cause.errorCode.httpStatus,
            errorCode = cause.errorCode,
            detail = cause.detail,
            retryable = cause.retryable,
            errors = cause.errors,
        )
    }

    exception<BadRequestException> { call, cause ->
        logMalformedRequest(call, "Malformed request", cause)
        call.respondProblem(
            json = json,
            status = HttpStatusCode.BadRequest,
            errorCode = ErrorCode.INVALID_REQUEST,
            detail = GENERIC_BAD_REQUEST_DETAIL,
        )
    }

    exception<ContentTransformationException> { call, cause ->
        logMalformedRequest(call, "Content transformation failed", cause)
        call.respondProblem(
            json = json,
            status = HttpStatusCode.BadRequest,
            errorCode = ErrorCode.INVALID_REQUEST,
            detail = GENERIC_BAD_REQUEST_DETAIL,
        )
    }

    exception<Throwable> { call, cause ->
        if (cause is CancellationException) {
            throw cause
        }
        logUnhandledException(call, cause)
        call.respondProblem(
            json = json,
            status = HttpStatusCode.InternalServerError,
            errorCode = ErrorCode.INTERNAL_ERROR,
            detail = GENERIC_INTERNAL_ERROR_DETAIL,
        )
    }
}

private fun StatusPagesConfig.registerStatusHandlers(json: Json) {
    status(HttpStatusCode.Unauthorized) { call, status ->
        if (!call.shouldSkipProblemPages()) {
            call.respondProblem(
                json = json,
                status = status,
                errorCode = ErrorCode.UNAUTHORIZED,
                detail = "Authentication is required.",
            )
        }
    }

    status(HttpStatusCode.NotFound) { call, status ->
        if (!call.shouldSkipProblemPages()) {
            call.respondProblem(
                json = json,
                status = status,
                errorCode = ErrorCode.NOT_FOUND,
                detail = GENERIC_NOT_FOUND_DETAIL,
            )
        }
    }

    status(HttpStatusCode.MethodNotAllowed) { call, status ->
        if (!call.shouldSkipProblemPages()) {
            call.respondProblem(
                json = json,
                status = status,
                errorCode = ErrorCode.INVALID_REQUEST,
                title = status.description,
                detail = "HTTP method ${call.request.httpMethod.value} is not allowed for this endpoint.",
            )
        }
    }
}

private fun ApplicationCall.shouldSkipProblemPages(): Boolean = attributes.getOrNull(SkipProblemStatusPagesKey) == true

private fun logUnhandledException(
    call: ApplicationCall,
    cause: Throwable,
) {
    val sqlException = findSqlException(cause)
    if (sqlException != null) {
        // Never log raw SQLException messages/stack traces: PostgreSQL constraint detail messages
        // can echo sensitive column values or keys such as provider_subject.
        val causeChain = describeCauseChain(cause)
        logger.error(
            "Unhandled database exception on {} {} (correlationId={}, sqlState={}, errorCode={}, causeChain={})",
            call.request.httpMethod.value,
            call.request.path(),
            call.callId,
            sqlException.sqlState,
            sqlException.errorCode,
            causeChain,
        )
    } else {
        logger.error(
            "Unhandled exception on {} {} (correlationId={})",
            call.request.httpMethod.value,
            call.request.path(),
            call.callId,
            cause,
        )
    }
}

private fun findSqlException(root: Throwable): SQLException? {
    val visited = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
    var current: Throwable? = root
    var depth = 0
    while (current != null && depth < MAX_CAUSE_CHAIN_DEPTH && visited.add(current)) {
        if (current is SQLException) {
            return current
        }
        current = current.cause
        depth++
    }
    return null
}

private fun describeCauseChain(root: Throwable): String {
    val visited = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
    val names = mutableListOf<String>()
    var current: Throwable? = root
    var depth = 0
    while (current != null && depth < MAX_CAUSE_CHAIN_DEPTH && visited.add(current)) {
        names += current::class.simpleName ?: "Unknown"
        current = current.cause
        depth++
    }
    return names.joinToString(" -> ")
}

private fun logMalformedRequest(
    call: ApplicationCall,
    reason: String,
    cause: Throwable,
) {
    // Log only the exception type — never cause.message or stack traces, because parsers such as
    // JsonDecodingException can include raw request body snippets containing user content or tokens.
    logger.warn(
        "{} on {} {} (correlationId={}, causeType={})",
        reason,
        call.request.httpMethod.value,
        call.request.path(),
        call.callId,
        cause::class.simpleName ?: "Unknown",
    )
}

internal suspend fun ApplicationCall.respondProblem(
    json: Json,
    status: HttpStatusCode,
    errorCode: ErrorCode,
    detail: String,
    title: String = errorCode.title,
    retryable: Boolean = errorCode.retryable,
    errors: List<FieldError>? = null,
) {
    val problem =
        ProblemDetails(
            type = errorCode.typeUri,
            title = title,
            status = status.value,
            detail = detail,
            instance = request.path(),
            code = errorCode,
            retryable = retryable,
            correlationId = callId,
            errors = errors?.takeIf { it.isNotEmpty() },
        )
    respondText(
        text = json.encodeToString(ProblemDetails.serializer(), problem),
        contentType = ContentType.Application.ProblemJson,
        status = status,
    )
}
