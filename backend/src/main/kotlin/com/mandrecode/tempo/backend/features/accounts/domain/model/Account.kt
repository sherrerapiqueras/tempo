package com.mandrecode.tempo.backend.features.accounts.domain.model

import java.util.UUID
import kotlin.time.Instant

/**
 * Anonymous cloud account record. Carries zero personal identifiers or hardware fingerprints
 * (`docs/design/privacy-and-data-protection.md`).
 */
data class Account(
    val id: UUID,
    val createdAt: Instant,
    val updatedAt: Instant,
)
