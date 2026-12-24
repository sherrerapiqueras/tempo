package com.mandrecode.tempo.backend.features.accounts.auth

import com.mandrecode.tempo.backend.features.accounts.domain.model.IdentityProvider

/**
 * Verified opaque identity extracted from an external OIDC ID token.
 *
 * Intentionally carries only [provider] and opaque [subject] (`sub` claim) — never email, name,
 * or profile metadata.
 */
data class VerifiedOidcIdentity(
    val provider: IdentityProvider,
    val subject: String,
) {
    init {
        require(subject.isNotBlank()) {
            "VerifiedOidcIdentity subject must not be blank"
        }
    }

    override fun toString(): String = "VerifiedOidcIdentity(provider=${provider.wireName}, subject=[REDACTED])"
}

/**
 * Verifies external OIDC ID tokens and returns the opaque provider subject only.
 */
interface OidcTokenVerifier {
    val provider: IdentityProvider

    suspend fun verify(
        idToken: String,
        expectedNonce: String? = null,
    ): VerifiedOidcIdentity
}
