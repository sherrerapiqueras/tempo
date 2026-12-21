package com.mandrecode.tempo.backend.features.accounts.domain.model

import java.util.UUID
import kotlin.time.Instant

/**
 * Registered client device belonging to a single [accountId].
 *
 * Devices are identified strictly by an app-generated random [id] (no hardware identifiers) and
 * store only a hashed refresh token ([refreshTokenHash]), never a plaintext token.
 */
data class Device(
    val id: UUID,
    val accountId: UUID,
    val refreshTokenHash: String,
    val lastSeenAt: Instant,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    init {
        require(refreshTokenHash.isNotBlank()) {
            "Device refreshTokenHash must not be blank"
        }
    }
}
