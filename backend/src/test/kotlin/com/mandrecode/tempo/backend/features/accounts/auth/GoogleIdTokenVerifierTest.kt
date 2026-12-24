package com.mandrecode.tempo.backend.features.accounts.auth

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.ServiceUnavailableException
import com.mandrecode.tempo.backend.core.http.UnauthorizedException
import com.mandrecode.tempo.backend.features.accounts.domain.model.IdentityProvider
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.RemoteKeySourceException
import com.nimbusds.jose.crypto.MACSigner
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jose.jwk.source.ImmutableJWKSet
import com.nimbusds.jose.jwk.source.JWKSource
import com.nimbusds.jose.proc.SecurityContext
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.slf4j.LoggerFactory
import java.io.IOException
import java.util.Date
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class GoogleIdTokenVerifierTest {
    private val clientId = "tempo-web-client.apps.googleusercontent.com"
    private val now = Instant.parse("2026-06-01T12:00:00Z")
    private val rsaKey1: RSAKey = RSAKeyGenerator(2048).keyID("google-key-1").generate()
    private val rsaKey2: RSAKey = RSAKeyGenerator(2048).keyID("google-key-2").generate()

    private fun signToken(
        key: RSAKey = rsaKey1,
        issuer: String? = "https://accounts.google.com",
        audience: List<String> = listOf(clientId),
        subject: String? = "11223344556677889900",
        issuedAt: Instant? = now - 1.minutes,
        expiresAt: Instant? = now + 10.minutes,
        notBefore: Instant? = null,
        extraClaims: Map<String, Any> = mapOf("email" to "alice@example.com", "name" to "Alice"),
    ): String {
        val builder = JWTClaimsSet.Builder()
        issuer?.let(builder::issuer)
        if (audience.isNotEmpty()) {
            builder.audience(audience)
        }
        subject?.let(builder::subject)
        issuedAt?.let { builder.issueTime(Date(it.toEpochMilliseconds())) }
        expiresAt?.let { builder.expirationTime(Date(it.toEpochMilliseconds())) }
        notBefore?.let { builder.notBeforeTime(Date(it.toEpochMilliseconds())) }
        extraClaims.forEach { (k, v) -> builder.claim(k, v) }

        val jwt =
            SignedJWT(
                JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.keyID).build(),
                builder.build(),
            )
        jwt.sign(RSASSASigner(key))
        return jwt.serialize()
    }

    @Test
    fun `verify accepts valid RS256 Google tokens, both issuers, key rotation, and returns opaque sub only`() =
        runTest {
            val jwkSource =
                ImmutableJWKSet<SecurityContext>(
                    JWKSet(listOf(rsaKey1.toPublicJWK(), rsaKey2.toPublicJWK())),
                )
            val verifier =
                GoogleIdTokenVerifier(
                    allowedClientIds = listOf(clientId),
                    jwkSource = jwkSource,
                    clock = { now },
                )

            val token1 = signToken(key = rsaKey1, issuer = "https://accounts.google.com", subject = "sub-1")
            val result1 = verifier.verify(token1)
            assertThat(result1.provider).isEqualTo(IdentityProvider.GOOGLE)
            assertThat(result1.subject).isEqualTo("sub-1")
            assertThat(result1.toString()).doesNotContain("sub-1")
            assertThat(result1.toString()).contains("[REDACTED]")

            val token2 = signToken(key = rsaKey2, issuer = "accounts.google.com", subject = "sub-2")
            val result2 = verifier.verify(token2)
            assertThat(result2.provider).isEqualTo(IdentityProvider.GOOGLE)
            assertThat(result2.subject).isEqualTo("sub-2")

            // Token within 60-second expiration clock skew is accepted.
            val slightlyExpired = signToken(expiresAt = now - 30.seconds, subject = "sub-skew")
            assertThat(verifier.verify(slightlyExpired).subject).isEqualTo("sub-skew")
        }

    @Test
    fun `verify rejects wrong issuer, wrong audience, expired, future iat, missing exp, and blank sub`() =
        runTest {
            val jwkSource = ImmutableJWKSet<SecurityContext>(JWKSet(rsaKey1.toPublicJWK()))
            val verifier =
                GoogleIdTokenVerifier(
                    allowedClientIds = listOf(clientId),
                    jwkSource = jwkSource,
                    clock = { now },
                )

            val badTokens =
                listOf(
                    signToken(issuer = "https://evil.example.com"),
                    signToken(audience = listOf("other-app.apps.googleusercontent.com")),
                    signToken(expiresAt = now - 2.minutes),
                    signToken(expiresAt = null),
                    signToken(issuedAt = now + 2.minutes),
                    signToken(subject = "   "),
                    signToken(subject = null),
                )

            for (token in badTokens) {
                val error = assertThrows<UnauthorizedException> { verifier.verify(token) }
                assertThat(error.errorCode).isEqualTo(ErrorCode.UNAUTHORIZED)
                assertThat(error.detail).doesNotContain("alice@example.com")
            }
        }

    @Test
    fun `verify rejects unknown kid, HS256 downgrade, blank, malformed, and oversized tokens`() =
        runTest {
            val jwkSource = ImmutableJWKSet<SecurityContext>(JWKSet(rsaKey1.toPublicJWK()))
            val verifier =
                GoogleIdTokenVerifier(
                    allowedClientIds = listOf(clientId),
                    jwkSource = jwkSource,
                    clock = { now },
                )

            val unknownKeyToken = signToken(key = rsaKey2)
            val hs256Token =
                SignedJWT(
                    JWSHeader.Builder(JWSAlgorithm.HS256).keyID(rsaKey1.keyID).build(),
                    JWTClaimsSet
                        .Builder()
                        .issuer("https://accounts.google.com")
                        .audience(clientId)
                        .subject("attacker")
                        .expirationTime(Date((now + 10.minutes).toEpochMilliseconds()))
                        .build(),
                ).apply {
                    sign(MACSigner("a".repeat(32)))
                }.serialize()

            val badTokens =
                listOf(
                    unknownKeyToken,
                    hs256Token,
                    "",
                    "   ",
                    "not-a-jwt",
                    "a".repeat(9000),
                )

            for (token in badTokens) {
                assertThrows<UnauthorizedException> { verifier.verify(token) }
            }
        }

    @Test
    fun `verify rejects unconfigured client IDs and Apple seam returns 503`() =
        runTest {
            val unconfiguredGoogle = GoogleIdTokenVerifier(allowedClientIds = emptyList())
            val googleError = assertThrows<ServiceUnavailableException> { unconfiguredGoogle.verify(signToken()) }
            assertThat(googleError.errorCode).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE)

            val apple = AppleIdTokenVerifier()
            assertThat(apple.provider).isEqualTo(IdentityProvider.APPLE)
            val appleError = assertThrows<ServiceUnavailableException> { apple.verify("any-apple-token") }
            assertThat(appleError.errorCode).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE)
        }

    @Test
    fun `verify maps RemoteKeySourceException to 503 without logging raw token or email`() =
        runTest {
            val failingSource =
                JWKSource<SecurityContext> { _, _ ->
                    throw RemoteKeySourceException("network down", IOException("timeout"))
                }
            val verifier =
                GoogleIdTokenVerifier(
                    allowedClientIds = listOf(clientId),
                    jwkSource = failingSource,
                    clock = { now },
                )
            val token = signToken(extraClaims = mapOf("email" to "secret-user@example.com"))

            val logger = LoggerFactory.getLogger(GoogleIdTokenVerifier::class.java) as Logger
            val appender = ListAppender<ILoggingEvent>().apply { start() }
            logger.addAppender(appender)
            try {
                val error = assertThrows<ServiceUnavailableException> { verifier.verify(token) }
                assertThat(error.errorCode).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE)
                for (event in appender.list) {
                    assertThat(event.formattedMessage).doesNotContain(token)
                    assertThat(event.formattedMessage).doesNotContain("secret-user@example.com")
                }
            } finally {
                logger.detachAppender(appender)
                appender.stop()
            }
        }

    @Test
    fun `verify enforces nbf with clock skew and azp for multi-audience tokens`() =
        runTest {
            val jwkSource = ImmutableJWKSet<SecurityContext>(JWKSet(rsaKey1.toPublicJWK()))
            val verifier =
                GoogleIdTokenVerifier(
                    allowedClientIds = listOf(clientId),
                    jwkSource = jwkSource,
                    clock = { now },
                )

            // nbf within 60-second clock skew is accepted; beyond skew is rejected.
            val nbfWithinSkew = signToken(notBefore = now + 30.seconds, subject = "sub-nbf-ok")
            assertThat(verifier.verify(nbfWithinSkew).subject).isEqualTo("sub-nbf-ok")
            val nbfTooEarly = signToken(notBefore = now + 2.minutes)
            assertThat(assertThrows<UnauthorizedException> { verifier.verify(nbfTooEarly) }.errorCode)
                .isEqualTo(ErrorCode.UNAUTHORIZED)

            // Multi-audience token requires azp matching an allowed client ID.
            val multiAudValid =
                signToken(
                    audience = listOf(clientId, "other-client.apps.googleusercontent.com"),
                    extraClaims = mapOf("azp" to clientId),
                    subject = "sub-azp-ok",
                )
            assertThat(verifier.verify(multiAudValid).subject).isEqualTo("sub-azp-ok")

            val multiAudMissingAzp =
                signToken(
                    audience = listOf(clientId, "other-client.apps.googleusercontent.com"),
                    extraClaims = emptyMap(),
                )
            val multiAudWrongAzp =
                signToken(
                    audience = listOf(clientId, "other-client.apps.googleusercontent.com"),
                    extraClaims = mapOf("azp" to "evil-client.apps.googleusercontent.com"),
                )
            val multiAudNonStringAzp =
                signToken(
                    audience = listOf(clientId, "other-client.apps.googleusercontent.com"),
                    extraClaims = mapOf("azp" to 12345),
                )
            for (token in listOf(multiAudMissingAzp, multiAudWrongAzp, multiAudNonStringAzp)) {
                assertThat(assertThrows<UnauthorizedException> { verifier.verify(token) }.errorCode)
                    .isEqualTo(ErrorCode.UNAUTHORIZED)
            }
        }

    @Test
    fun `verify enforces constant-time nonce match when expectedNonce is supplied`() =
        runTest {
            val jwkSource = ImmutableJWKSet<SecurityContext>(JWKSet(rsaKey1.toPublicJWK()))
            val verifier =
                GoogleIdTokenVerifier(
                    allowedClientIds = listOf(clientId),
                    jwkSource = jwkSource,
                    clock = { now },
                )
            val expectedHash = "a".repeat(64)

            val matching = signToken(subject = "sub-nonce", extraClaims = mapOf("nonce" to expectedHash))
            assertThat(verifier.verify(matching, expectedNonce = expectedHash).subject).isEqualTo("sub-nonce")
            // Optional when caller does not specify expectedNonce.
            assertThat(verifier.verify(matching, expectedNonce = null).subject).isEqualTo("sub-nonce")

            val badCases =
                listOf(
                    signToken(extraClaims = emptyMap()) to expectedHash,
                    signToken(extraClaims = mapOf("nonce" to "   ")) to expectedHash,
                    signToken(extraClaims = mapOf("nonce" to "b".repeat(64))) to expectedHash,
                    signToken(extraClaims = mapOf("nonce" to 42)) to expectedHash,
                    matching to "   ",
                )
            for ((token, nonce) in badCases) {
                assertThat(assertThrows<UnauthorizedException> { verifier.verify(token, nonce) }.errorCode)
                    .isEqualTo(ErrorCode.UNAUTHORIZED)
            }
        }
}
