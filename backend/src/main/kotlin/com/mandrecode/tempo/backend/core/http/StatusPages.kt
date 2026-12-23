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

private val logger = LoggerFactory.getLogger("com.mandrecode.tempo.backend.core.http.StatusPages")

private const val GENERIC_INTERNAL_ERROR_DETAIL = "An unexpected internal error occurred."
private const val GENERIC_BAD_REQUEST_DETAIL = "The request payload or parameters are malformed."
private const val GENERIC_NOT_FOUND_DETAIL = "The requested resource was not found."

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
        logger.error(
            "Unhandled exception on {} {} (correlationId={})",
            call.request.httpMethod.value,
            call.request.path(),
            call.callId,
            cause,
        )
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
