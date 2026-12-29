package com.mandrecode.tempo.backend.core.http

/**
 * Base exception for intentional, client-facing HTTP errors mapped to RFC 9457 [ProblemDetails].
 */
open class ApiException(
    val errorCode: ErrorCode,
    val detail: String,
    val retryable: Boolean = errorCode.retryable,
    val errors: List<FieldError>? = null,
    cause: Throwable? = null,
) : RuntimeException(detail, cause)

class InvalidRequestException(
    detail: String = "The request could not be processed.",
    cause: Throwable? = null,
) : ApiException(
        errorCode = ErrorCode.INVALID_REQUEST,
        detail = detail,
        cause = cause,
    )

class ValidationException(
    errors: List<FieldError>,
    detail: String = "One or more request fields are invalid.",
) : ApiException(
        errorCode = ErrorCode.VALIDATION_FAILED,
        detail = detail,
        errors = errors,
    )

class NotFoundException(
    detail: String = "The requested resource was not found.",
) : ApiException(
        errorCode = ErrorCode.NOT_FOUND,
        detail = detail,
    )

class UnauthorizedException(
    detail: String = "Authentication is required.",
) : ApiException(
        errorCode = ErrorCode.UNAUTHORIZED,
        detail = detail,
    )

class ForbiddenException(
    detail: String = "You do not have permission to perform this action.",
) : ApiException(
        errorCode = ErrorCode.FORBIDDEN,
        detail = detail,
    )

class ConflictException(
    detail: String = "The request conflicts with existing resource state.",
) : ApiException(
        errorCode = ErrorCode.CONFLICT,
        detail = detail,
    )

class SyncCursorExpiredException(
    detail: String = "The supplied sync cursor has expired. Run a full resync.",
) : ApiException(
        errorCode = ErrorCode.SYNC_CURSOR_EXPIRED,
        detail = detail,
    )

class AccountMergeRequiredException(
    detail: String = "This identity is already linked to another account with cloud data. Confirm merge to continue.",
) : ApiException(
        errorCode = ErrorCode.ACCOUNT_MERGE_REQUIRED,
        detail = detail,
    )

class RateLimitedException(
    val retryAfterSeconds: Long,
    detail: String = "Too many requests. Please try again later.",
) : ApiException(
        errorCode = ErrorCode.RATE_LIMITED,
        detail = detail,
        retryable = true,
    )

class ServiceUnavailableException(
    detail: String = "The service is temporarily unavailable.",
    cause: Throwable? = null,
) : ApiException(
        errorCode = ErrorCode.SERVICE_UNAVAILABLE,
        detail = detail,
        cause = cause,
    )
