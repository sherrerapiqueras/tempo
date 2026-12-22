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
