package com.mandrecode.tempo.backend.core.http

import io.ktor.http.HttpStatusCode
import kotlinx.serialization.Serializable

/**
 * Stable machine-readable HTTP error codes shared across `:backend` and the OpenAPI contract (#31).
 *
 * Clients MUST branch on [ErrorCode] values and never parse human-readable `detail` strings.
 */
@Serializable
enum class ErrorCode(
    val httpStatus: HttpStatusCode,
    val slug: String,
    val title: String,
    val retryable: Boolean,
) {
    INVALID_REQUEST(
        httpStatus = HttpStatusCode.BadRequest,
        slug = "invalid-request",
        title = "Invalid Request",
        retryable = false,
    ),
    VALIDATION_FAILED(
        httpStatus = HttpStatusCode.UnprocessableEntity,
        slug = "validation-failed",
        title = "Validation Failed",
        retryable = false,
    ),
    UNAUTHORIZED(
        httpStatus = HttpStatusCode.Unauthorized,
        slug = "unauthorized",
        title = "Unauthorized",
        retryable = false,
    ),
    FORBIDDEN(
        httpStatus = HttpStatusCode.Forbidden,
        slug = "forbidden",
        title = "Forbidden",
        retryable = false,
    ),
    NOT_FOUND(
        httpStatus = HttpStatusCode.NotFound,
        slug = "not-found",
        title = "Not Found",
        retryable = false,
    ),
    CONFLICT(
        httpStatus = HttpStatusCode.Conflict,
        slug = "conflict",
        title = "Conflict",
        retryable = false,
    ),
    ACCOUNT_MERGE_REQUIRED(
        httpStatus = HttpStatusCode.Conflict,
        slug = "account-merge-required",
        title = "Account Merge Required",
        retryable = false,
    ),
    SYNC_CURSOR_EXPIRED(
        httpStatus = HttpStatusCode.Gone,
        slug = "sync-cursor-expired",
        title = "Sync Cursor Expired",
        retryable = false,
    ),
    INBOX_NOT_SHAREABLE(
        httpStatus = HttpStatusCode.UnprocessableEntity,
        slug = "inbox-not-shareable",
        title = "Inbox Not Shareable",
        retryable = false,
    ),
    RATE_LIMITED(
        httpStatus = HttpStatusCode.TooManyRequests,
        slug = "rate-limited",
        title = "Rate Limited",
        retryable = true,
    ),
    INTERNAL_ERROR(
        httpStatus = HttpStatusCode.InternalServerError,
        slug = "internal-error",
        title = "Internal Server Error",
        retryable = true,
    ),
    SERVICE_UNAVAILABLE(
        httpStatus = HttpStatusCode.ServiceUnavailable,
        slug = "service-unavailable",
        title = "Service Unavailable",
        retryable = true,
    ),
    ;

    val typeUri: String
        get() = "$ERROR_TYPE_BASE_URI/$slug"

    companion object {
        const val ERROR_TYPE_BASE_URI = "https://tempo.mandrecode.com/errors"
    }
}
