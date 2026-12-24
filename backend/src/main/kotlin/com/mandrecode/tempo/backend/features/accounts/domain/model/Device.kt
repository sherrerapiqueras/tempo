package com.mandrecode.tempo.backend.features.accounts.domain.model

import java.util.UUID
import kotlin.time.Instant

/**
 * Registered client device belonging to a single [accountId].
 *
 * Devices are identified strictly by an app-generated random [id] (no hardware identifiers) and
 * store only keyed hashes of refresh tokens ([refreshTokenHash], [previousRefreshTokenHash]),
 * never plaintext tokens.
 */
data class Device(
    val id: UUID,
    val accountId: UUID,
    val refreshTokenHash: String,
    val lastSeenAt: Instant,
    val createdAt: Instant,
    val updatedAt: Instant,
    val previousRefreshTokenHash: String? = null,
    val previousRefreshTokenExpiresAt: Instant? = null,
) {
    init {
        require(refreshTokenHash.isNotBlank()) {
            "Device refreshTokenHash must not be blank"
        }
        require(previousRefreshTokenHash == null || previousRefreshTokenHash.isNotBlank()) {
            "Device previousRefreshTokenHash must not be blank when present"
        }
    }

    override fun toString(): String {
        val previousHashMarker = if (previousRefreshTokenHash != null) "[REDACTED]" else "null"
        return "Device(id=$id, accountId=$accountId, refreshTokenHash=[REDACTED], " +
            "previousRefreshTokenHash=$previousHashMarker, " +
            "previousRefreshTokenExpiresAt=$previousRefreshTokenExpiresAt, " +
            "lastSeenAt=$lastSeenAt, createdAt=$createdAt, updatedAt=$updatedAt)"
    }
}
