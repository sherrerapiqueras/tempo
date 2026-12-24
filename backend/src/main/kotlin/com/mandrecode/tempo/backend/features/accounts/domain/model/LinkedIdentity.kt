package com.mandrecode.tempo.backend.features.accounts.domain.model

import java.util.UUID
import kotlin.time.Instant

/**
 * Zero-PII record binding an opaque external provider subject to a Tempo cloud [Account].
 *
 * Never stores email addresses, names, or profile metadata.
 */
data class LinkedIdentity(
    val id: UUID,
    val accountId: UUID,
    val provider: IdentityProvider,
    val providerSubject: String,
    val createdAt: Instant,
) {
    init {
        require(providerSubject.isNotBlank()) {
            "LinkedIdentity providerSubject must not be blank"
        }
    }

    override fun toString(): String =
        "LinkedIdentity(id=$id, accountId=$accountId, provider=${provider.wireName}, " +
            "providerSubject=[REDACTED], createdAt=$createdAt)"
}
