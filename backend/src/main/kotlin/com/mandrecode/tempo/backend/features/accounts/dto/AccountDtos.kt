package com.mandrecode.tempo.backend.features.accounts.dto

import com.mandrecode.tempo.backend.features.accounts.auth.TokenService
import kotlinx.serialization.Serializable

/**
 * Request payload for `POST /v1/auth/refresh`.
 */
@Serializable
data class RefreshTokenRequest(
    val refreshToken: String,
) {
    override fun toString(): String = "RefreshTokenRequest(refreshToken=[REDACTED])"
}

/**
 * Response payload for `POST /v1/accounts` (`201 Created`) and `POST /v1/auth/refresh` (`200 OK`).
 */
@Serializable
data class AuthTokensResponse(
    val accountId: String,
    val deviceId: String,
    val accessToken: String,
    val refreshToken: String,
    val tokenType: String = TokenService.TOKEN_TYPE_BEARER,
    val expiresAt: String,
) {
    override fun toString(): String =
        "AuthTokensResponse(accountId=$accountId, deviceId=$deviceId, accessToken=[REDACTED], " +
            "refreshToken=[REDACTED], tokenType=$tokenType, expiresAt=$expiresAt)"
}

/**
 * Sanitized representation of a registered device returned by `GET /v1/account/devices`.
 *
 * Never contains refresh tokens or token hashes.
 */
@Serializable
data class DeviceSummaryDto(
    val id: String,
    val createdAt: String,
    val lastSeenAt: String,
    val isCurrent: Boolean,
)

/**
 * Response payload for `GET /v1/account/devices`.
 */
@Serializable
data class DeviceListResponse(
    val devices: List<DeviceSummaryDto>,
)

/**
 * Response payload for `GET /v1/account`.
 *
 * Omits secrets, token hashes, emails, and profile metadata.
 */
@Serializable
data class AccountSummaryResponse(
    val accountId: String,
    val createdAt: String,
    val linkedProviders: List<String>,
    val deviceCount: Int,
)

/**
 * Request payload for `POST /v1/account/link`.
 */
@Serializable
data class AccountLinkRequest(
    val provider: String,
    val idToken: String,
    val confirmMerge: Boolean = false,
    val nonce: String? = null,
) {
    override fun toString(): String =
        "AccountLinkRequest(" +
            "provider=$provider, " +
            "idToken=[REDACTED], " +
            "confirmMerge=$confirmMerge, " +
            "nonce=${if (nonce != null) "[REDACTED]" else "null"})"
}

/**
 * Outcome returned by `POST /v1/account/link`.
 */
@Serializable
enum class AccountLinkOutcome {
    LINKED,
    ALREADY_LINKED,
    SWITCHED,
    MERGED,
}

/**
 * Response payload for `POST /v1/account/link`.
 *
 * Fresh tokens are included only when [outcome] is [AccountLinkOutcome.SWITCHED] or
 * [AccountLinkOutcome.MERGED]; they are omitted otherwise via `explicitNulls = false`.
 */
@Serializable
data class AccountLinkResponse(
    val outcome: AccountLinkOutcome,
    val accountId: String,
    val linkedProviders: List<String>,
    val deviceId: String? = null,
    val accessToken: String? = null,
    val refreshToken: String? = null,
    val tokenType: String? = null,
    val expiresAt: String? = null,
) {
    override fun toString(): String =
        "AccountLinkResponse(outcome=$outcome, accountId=$accountId, linkedProviders=$linkedProviders, " +
            "deviceId=$deviceId, accessToken=${if (accessToken != null) "[REDACTED]" else "null"}, " +
            "refreshToken=${if (refreshToken != null) "[REDACTED]" else "null"}, " +
            "tokenType=$tokenType, expiresAt=$expiresAt)"
}

/**
 * Request payload for `POST /v1/auth/sign-in`.
 */
@Serializable
data class SignInRequest(
    val provider: String,
    val idToken: String,
    val nonce: String? = null,
) {
    override fun toString(): String =
        "SignInRequest(" +
            "provider=$provider, " +
            "idToken=[REDACTED], " +
            "nonce=${if (nonce != null) "[REDACTED]" else "null"})"
}
