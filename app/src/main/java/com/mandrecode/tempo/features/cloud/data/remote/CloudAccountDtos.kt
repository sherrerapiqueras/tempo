package com.mandrecode.tempo.features.cloud.data.remote

import kotlinx.serialization.Serializable

/** Request body for `POST /v1/auth/refresh`. */
@Serializable
data class RefreshTokenRequestDto(
    val refreshToken: String,
) {
    override fun toString(): String = "RefreshTokenRequestDto(refreshToken=[REDACTED])"
}

/** Response body returned by `POST /v1/accounts` and `POST /v1/auth/refresh`. */
@Serializable
data class AuthTokenResponseDto(
    val accountId: String,
    val deviceId: String,
    val accessToken: String,
    val refreshToken: String,
    val tokenType: String,
    val expiresAt: String,
) {
    override fun toString(): String =
        "AuthTokenResponseDto(accountId=$accountId, deviceId=$deviceId, tokenType=$tokenType, " +
            "expiresAt=$expiresAt, accessToken=[REDACTED], refreshToken=[REDACTED])"
}

/** Single device entry returned by `GET /v1/account/devices`. */
@Serializable
data class CloudDeviceDto(
    val id: String,
    val createdAt: String,
    val lastSeenAt: String,
    val isCurrent: Boolean,
)

/** Response body returned by `GET /v1/account/devices`. */
@Serializable
data class DevicesListResponseDto(
    val devices: List<CloudDeviceDto>,
)

/** Field-level validation error inside [ProblemDetailsDto]. */
@Serializable
data class FieldErrorDto(
    val field: String,
    val message: String,
)

/** RFC 9457 Problem Details payload returned on non-2xx responses. */
@Serializable
data class ProblemDetailsDto(
    val type: String? = null,
    val title: String? = null,
    val status: Int? = null,
    val detail: String? = null,
    val instance: String? = null,
    val code: String? = null,
    val retryable: Boolean? = null,
    val correlationId: String? = null,
    val errors: List<FieldErrorDto>? = null,
)
