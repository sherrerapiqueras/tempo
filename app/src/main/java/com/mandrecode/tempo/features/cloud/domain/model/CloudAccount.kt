package com.mandrecode.tempo.features.cloud.domain.model

import kotlin.time.Instant

/**
 * Identity summary for the user's opt-in anonymous cloud account (#290).
 *
 * [toString] deliberately redacts identifiers so they cannot leak into logs or crash reports.
 */
data class CloudAccount(
    val accountId: String,
    val deviceId: String,
    val localDisplayLabel: String? = null,
) {
    override fun toString(): String =
        "CloudAccount(accountId=[REDACTED], deviceId=[REDACTED], " +
            "localDisplayLabel=[REDACTED])"
}

/**
 * A device registered under the authenticated cloud account (#290).
 */
data class CloudDevice(
    val id: String,
    val createdAt: Instant,
    val lastSeenAt: Instant,
    val isCurrent: Boolean,
)

/**
 * Hardware-protected credentials for the current device's cloud session (#290).
 *
 * [toString] deliberately redacts both tokens so they cannot leak into logs or crash reports.
 */
data class CloudCredential(
    val accountId: String,
    val deviceId: String,
    val accessToken: String,
    val refreshToken: String,
    val tokenType: String = BEARER_TOKEN_TYPE,
    val expiresAt: Instant,
) {
    override fun toString(): String =
        "CloudCredential(accountId=[REDACTED], deviceId=[REDACTED], tokenType=$tokenType, " +
            "expiresAt=$expiresAt, accessToken=[REDACTED], refreshToken=[REDACTED])"

    fun toAccount(localDisplayLabel: String? = null): CloudAccount =
        CloudAccount(
            accountId = accountId,
            deviceId = deviceId,
            localDisplayLabel = localDisplayLabel,
        )

    companion object {
        const val BEARER_TOKEN_TYPE = "Bearer"
    }
}
