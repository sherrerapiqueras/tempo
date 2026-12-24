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
        "AuthTokenResponseDto(accountId=[REDACTED], deviceId=[REDACTED], tokenType=$tokenType, " +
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

/** Response body returned by `GET /v1/account` (#292). */
@Serializable
data class AccountSummaryResponseDto(
    val accountId: String,
    val createdAt: String,
    val linkedProviders: List<String> = emptyList(),
    val deviceCount: Int,
) {
    override fun toString(): String =
        "AccountSummaryResponseDto(accountId=[REDACTED], createdAt=$createdAt, " +
            "linkedProviders=$linkedProviders, deviceCount=$deviceCount)"
}

/** Request body for `POST /v1/account/link` (#292). */
@Serializable
data class LinkIdentityRequestDto(
    val provider: String,
    val idToken: String,
    val confirmMerge: Boolean = false,
    val nonce: String? = null,
) {
    override fun toString(): String =
        "LinkIdentityRequestDto(provider=$provider, idToken=[REDACTED], " +
            "confirmMerge=$confirmMerge, nonce=${nonce?.let { "[REDACTED]" }})"
}

/** Response body returned by `POST /v1/account/link` on HTTP 200 (#292). */
@Serializable
data class LinkIdentityResponseDto(
    val outcome: String,
    val accountId: String,
    val linkedProviders: List<String> = emptyList(),
    val deviceId: String? = null,
    val accessToken: String? = null,
    val refreshToken: String? = null,
    val tokenType: String? = null,
    val expiresAt: String? = null,
) {
    override fun toString(): String =
        "LinkIdentityResponseDto(outcome=$outcome, accountId=[REDACTED], " +
            "linkedProviders=$linkedProviders, deviceId=${deviceId?.let { "[REDACTED]" }}, " +
            "accessToken=${accessToken?.let { "[REDACTED]" }}, " +
            "refreshToken=${refreshToken?.let { "[REDACTED]" }}, " +
            "tokenType=$tokenType, expiresAt=$expiresAt)"
}

/** Request body for `POST /v1/auth/sign-in` (#292). */
@Serializable
data class SignInRequestDto(
    val provider: String,
    val idToken: String,
    val nonce: String? = null,
) {
    override fun toString(): String =
        "SignInRequestDto(provider=$provider, idToken=[REDACTED], " +
            "nonce=${nonce?.let { "[REDACTED]" }})"
}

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
