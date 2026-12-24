package com.mandrecode.tempo.backend.features.accounts.auth

import com.mandrecode.tempo.backend.core.http.ServiceUnavailableException
import com.mandrecode.tempo.backend.features.accounts.domain.model.IdentityProvider

/**
 * Placeholder seam for Sign in with Apple OIDC verification.
 *
 * Cleanly rejects unconfigured Apple requests with a structured `503 SERVICE_UNAVAILABLE`
 * response until the iOS client enables Apple Sign-In.
 */
class AppleIdTokenVerifier : OidcTokenVerifier {
    override val provider: IdentityProvider = IdentityProvider.APPLE

    override suspend fun verify(
        idToken: String,
        expectedNonce: String?,
    ): VerifiedOidcIdentity = throw ServiceUnavailableException(detail = APPLE_NOT_CONFIGURED_DETAIL)

    companion object {
        private const val APPLE_NOT_CONFIGURED_DETAIL = "Apple sign-in is not yet configured."
    }
}
