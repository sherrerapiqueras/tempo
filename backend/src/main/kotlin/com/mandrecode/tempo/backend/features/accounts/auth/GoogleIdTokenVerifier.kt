package com.mandrecode.tempo.backend.features.accounts.auth

import com.mandrecode.tempo.backend.core.http.ServiceUnavailableException
import com.mandrecode.tempo.backend.core.http.UnauthorizedException
import com.mandrecode.tempo.backend.features.accounts.domain.model.IdentityProvider
import com.nimbusds.jose.JOSEException
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.RemoteKeySourceException
import com.nimbusds.jose.jwk.source.JWKSource
import com.nimbusds.jose.jwk.source.JWKSourceBuilder
import com.nimbusds.jose.proc.BadJOSEException
import com.nimbusds.jose.proc.JWSVerificationKeySelector
import com.nimbusds.jose.proc.SecurityContext
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.proc.BadJWTException
import com.nimbusds.jwt.proc.DefaultJWTProcessor
import com.nimbusds.jwt.proc.JWTClaimsSetVerifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import java.net.URI
import java.security.MessageDigest
import java.text.ParseException
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Verifies Google OIDC ID tokens using RS256 signatures against Google's JWKS endpoint with
 * caching and automatic key rotation.
 *
 * Returns only the opaque `sub` claim — never extracts, returns, or logs `email`, `name`, or
 * raw token strings.
 */
class GoogleIdTokenVerifier(
    allowedClientIds: Collection<String>,
    private val jwkSource: JWKSource<SecurityContext>? = null,
    private val jwksUri: URI = URI.create(GOOGLE_JWKS_URI),
    private val clock: () -> Instant = { Clock.System.now() },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : OidcTokenVerifier {
    private val logger = LoggerFactory.getLogger(GoogleIdTokenVerifier::class.java)
    private val configuredClientIds: Set<String> =
        allowedClientIds
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

    private val processor: DefaultJWTProcessor<SecurityContext> by lazy {
        val source = jwkSource ?: JWKSourceBuilder.create<SecurityContext>(jwksUri.toURL()).build()
        DefaultJWTProcessor<SecurityContext>().apply {
            jwsKeySelector = JWSVerificationKeySelector(JWSAlgorithm.RS256, source)
            jwtClaimsSetVerifier =
                JWTClaimsSetVerifier { claims, _ ->
                    validateClaims(claims)
                }
        }
    }

    override val provider: IdentityProvider = IdentityProvider.GOOGLE

    override suspend fun verify(
        idToken: String,
        expectedNonce: String?,
    ): VerifiedOidcIdentity {
        validateVerifyInputs(idToken, expectedNonce)
        return withContext(ioDispatcher) {
            processToken(idToken = idToken, expectedNonce = expectedNonce)
        }
    }

    private fun validateVerifyInputs(
        idToken: String,
        expectedNonce: String?,
    ) {
        if (configuredClientIds.isEmpty()) {
            throw ServiceUnavailableException(detail = GOOGLE_NOT_CONFIGURED_DETAIL)
        }
        val invalidInput =
            idToken.isBlank() ||
                idToken.length > MAX_ID_TOKEN_LENGTH ||
                (expectedNonce != null && expectedNonce.isBlank())
        if (invalidInput) {
            throw UnauthorizedException(detail = INVALID_ID_TOKEN_DETAIL)
        }
    }

    private fun processToken(
        idToken: String,
        expectedNonce: String?,
    ): VerifiedOidcIdentity =
        try {
            val claims = processor.process(idToken, null)
            expectedNonce?.let { validateNonce(claims, it) }
            val subject =
                claims.subject
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: throw UnauthorizedException(detail = INVALID_ID_TOKEN_DETAIL)
            VerifiedOidcIdentity(
                provider = IdentityProvider.GOOGLE,
                subject = subject,
            )
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: RemoteKeySourceException) {
            // Never log the raw ID token or provider claim contents.
            logger.warn("Google JWKS retrieval failed during ID token verification (type={})", ex::class.simpleName)
            throw ServiceUnavailableException(detail = JWKS_UNAVAILABLE_DETAIL, cause = ex)
        } catch (_: ParseException) {
            throw UnauthorizedException(detail = INVALID_ID_TOKEN_DETAIL)
        } catch (_: BadJOSEException) {
            throw UnauthorizedException(detail = INVALID_ID_TOKEN_DETAIL)
        } catch (_: JOSEException) {
            throw UnauthorizedException(detail = INVALID_ID_TOKEN_DETAIL)
        } catch (_: IllegalArgumentException) {
            throw UnauthorizedException(detail = INVALID_ID_TOKEN_DETAIL)
        }

    private fun validateNonce(
        claims: JWTClaimsSet,
        expectedNonce: String,
    ) {
        val actualNonce =
            try {
                claims.getStringClaim(NONCE_CLAIM)
            } catch (_: ParseException) {
                null
            }
        val matches =
            !actualNonce.isNullOrBlank() &&
                MessageDigest.isEqual(
                    actualNonce.toByteArray(Charsets.UTF_8),
                    expectedNonce.toByteArray(Charsets.UTF_8),
                )
        if (!matches) {
            throw UnauthorizedException(detail = INVALID_ID_TOKEN_DETAIL)
        }
    }

    private fun validateClaims(claims: JWTClaimsSet) {
        val now = clock()
        val audiences = claims.audience.orEmpty()
        val authorizedParty = extractAuthorizedParty(claims)
        val expirationDate = claims.expirationTime
        val issuedAtDate = claims.issueTime
        val notBeforeDate = claims.notBeforeTime
        val failure =
            when {
                claims.issuer !in ALLOWED_ISSUERS -> {
                    "Invalid issuer"
                }

                audiences.none { it in configuredClientIds } -> {
                    "Invalid audience"
                }

                audiences.size > 1 && authorizedParty !in configuredClientIds -> {
                    "Invalid authorized party"
                }

                expirationDate == null -> {
                    "Missing expiration"
                }

                now > Instant.fromEpochMilliseconds(expirationDate.time) + CLOCK_SKEW -> {
                    "Token expired"
                }

                issuedAtDate != null && Instant.fromEpochMilliseconds(issuedAtDate.time) > now + CLOCK_SKEW -> {
                    "Token issued in the future"
                }

                notBeforeDate != null && Instant.fromEpochMilliseconds(notBeforeDate.time) > now + CLOCK_SKEW -> {
                    "Token not yet valid"
                }

                claims.subject.isNullOrBlank() -> {
                    "Missing subject"
                }

                else -> {
                    null
                }
            }
        if (failure != null) {
            throw BadJWTException(failure)
        }
    }

    private fun extractAuthorizedParty(claims: JWTClaimsSet): String? =
        try {
            claims.getStringClaim(AZP_CLAIM)
        } catch (_: ParseException) {
            null
        }

    companion object {
        const val GOOGLE_JWKS_URI = "https://www.googleapis.com/oauth2/v3/certs"
        val ALLOWED_ISSUERS: Set<String> =
            setOf(
                "https://accounts.google.com",
                "accounts.google.com",
            )
        private val CLOCK_SKEW: Duration = 60.seconds
        private const val MAX_ID_TOKEN_LENGTH = 8192
        private const val AZP_CLAIM = "azp"
        private const val NONCE_CLAIM = "nonce"
        private const val GOOGLE_NOT_CONFIGURED_DETAIL = "Google sign-in is not configured."
        private const val INVALID_ID_TOKEN_DETAIL = "Invalid identity token."
        private const val JWKS_UNAVAILABLE_DETAIL = "Identity provider verification is temporarily unavailable."
    }
}
