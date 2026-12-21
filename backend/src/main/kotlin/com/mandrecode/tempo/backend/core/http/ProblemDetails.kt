package com.mandrecode.tempo.backend.core.http

import kotlinx.serialization.Serializable

/**
 * Field-level validation error attached to RFC 9457 [ProblemDetails] responses.
 */
@Serializable
data class FieldError(
    val field: String,
    val message: String,
)

/**
 * RFC 9457 Problem Details payload (`application/problem+json`) with Tempo extension fields.
 */
@Serializable
data class ProblemDetails(
    val type: String,
    val title: String,
    val status: Int,
    val detail: String,
    val instance: String,
    val code: ErrorCode,
    val retryable: Boolean,
    val correlationId: String? = null,
    val errors: List<FieldError>? = null,
)
