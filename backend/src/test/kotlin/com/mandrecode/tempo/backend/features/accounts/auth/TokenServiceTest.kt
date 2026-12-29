package com.mandrecode.tempo.backend.features.accounts.auth

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.core.config.SecretValue
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.MACSigner
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.Date
import java.util.UUID
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class TokenServiceTest {
    private val secretV1 = SecretValue("jwt-secret-version-one-with-enough-bytes-0123456789")
    private val secretV2 = SecretValue("jwt-secret-version-two-with-enough-bytes-9876543210")
    private val pepperA = SecretValue("token-pepper-alpha-with-enough-bytes-0123456789abcd")
    private val pepperB = SecretValue("token-pepper-bravo-with-enough-bytes-abcd9876543210")

    @Test
    fun `access token issues 15-minute HS256 JWT with kid, sub, did, iss, iat, and exp`() {
        var now = Instant.parse("2026-06-01T10:00:00Z")
        val service =
            TokenService(
                jwtSecret = secretV1,
                tokenPepper = pepperA,
                clock = { now },
            )
        val accountId = UUID.randomUUID()
        val deviceId = UUID.randomUUID()

        val issued = service.issueAccessToken(accountId, deviceId)
        assertThat(issued.expiresAt).isEqualTo(now + 15.minutes)

        val parsed = SignedJWT.parse(issued.token)
        assertThat(parsed.header.algorithm).isEqualTo(JWSAlgorithm.HS256)
        assertThat(parsed.header.keyID).isEqualTo(service.activeKeyId())
        assertThat(parsed.jwtClaimsSet.subject).isEqualTo(accountId.toString())
        assertThat(parsed.jwtClaimsSet.getStringClaim("did")).isEqualTo(deviceId.toString())
        assertThat(parsed.jwtClaimsSet.issuer).isEqualTo("tempo-backend")

        val verified = service.verifyAccessToken(issued.token)
        assertThat(verified).isEqualTo(
            AccessTokenClaims(
                accountId = accountId,
                deviceId = deviceId,
                issuedAt = now,
                expiresAt = now + 15.minutes,
            ),
        )

        // Exactly at exp -> expired.
        now += 15.minutes
        assertThat(service.verifyAccessToken(issued.token)).isNull()
    }

    @Test
    fun `access token verification supports zero-downtime key rotation via previous secret`() {
        val now = Instant.parse("2026-06-01T10:00:00Z")
        val oldService = TokenService(jwtSecret = secretV1, tokenPepper = pepperA, clock = { now })
        val rotatedService =
            TokenService(
                jwtSecret = secretV2,
                jwtPreviousSecret = secretV1,
                tokenPepper = pepperA,
                clock = { now },
            )
        val retiredService = TokenService(jwtSecret = secretV2, tokenPepper = pepperA, clock = { now })

        val accountId = UUID.randomUUID()
        val deviceId = UUID.randomUUID()
        val oldToken = oldService.issueAccessToken(accountId, deviceId).token
        val newToken = rotatedService.issueAccessToken(accountId, deviceId).token

        assertThat(rotatedService.verifyAccessToken(oldToken)?.accountId).isEqualTo(accountId)
        assertThat(rotatedService.verifyAccessToken(newToken)?.accountId).isEqualTo(accountId)
        assertThat(retiredService.verifyAccessToken(oldToken)).isNull()
    }

    @Test
    fun `access token verification rejects tampered, blank, wrong-issuer, wrong-alg, and unknown-kid JWTs`() {
        val now = Instant.parse("2026-06-01T10:00:00Z")
        val service = TokenService(jwtSecret = secretV1, tokenPepper = pepperA, clock = { now })
        val wrongIssuerService =
            TokenService(
                jwtSecret = secretV1,
                tokenPepper = pepperA,
                issuer = "other-issuer",
                clock = { now },
            )
        val accountId = UUID.randomUUID()
        val deviceId = UUID.randomUUID()
        val valid = service.issueAccessToken(accountId, deviceId).token

        assertThat(service.verifyAccessToken("")).isNull()
        assertThat(service.verifyAccessToken("not-a-jwt")).isNull()
        val tampered =
            valid.split(".").let { (h, p, s) -> "$h.$p.${if (s.startsWith('A')) 'B' else 'A'}${s.drop(1)}" }
        assertThat(service.verifyAccessToken(tampered)).isNull()
        assertThat(service.verifyAccessToken(wrongIssuerService.issueAccessToken(accountId, deviceId).token)).isNull()

        val secretBytes = secretV1.value.toByteArray(Charsets.UTF_8)
        assertThat(
            service.verifyAccessToken(
                signTestJwt(
                    algorithm = JWSAlgorithm.HS384,
                    keyId = service.activeKeyId(),
                    subject = accountId.toString(),
                    deviceId = deviceId.toString(),
                    issuedAt = now,
                    secretBytes = secretBytes + ByteArray(16),
                ),
            ),
        ).isNull()
        assertThat(
            service.verifyAccessToken(
                signTestJwt(
                    algorithm = JWSAlgorithm.HS256,
                    keyId = null,
                    subject = accountId.toString(),
                    deviceId = deviceId.toString(),
                    issuedAt = now,
                    secretBytes = secretBytes,
                ),
            ),
        ).isNull()
        assertThat(
            service.verifyAccessToken(
                signTestJwt(
                    algorithm = JWSAlgorithm.HS256,
                    keyId = service.activeKeyId(),
                    subject = "not-a-uuid",
                    deviceId = deviceId.toString(),
                    issuedAt = now,
                    secretBytes = secretBytes,
                ),
            ),
        ).isNull()
    }

    @Test
    fun `refresh token encodes account and device routing prefix, hashes with pepper, and redacts toString`() {
        val serviceA = TokenService(jwtSecret = secretV1, tokenPepper = pepperA)
        val serviceB = TokenService(jwtSecret = secretV1, tokenPepper = pepperB)
        val accountId = UUID.randomUUID()
        val deviceId = UUID.randomUUID()

        val issued = serviceA.issueRefreshToken(accountId, deviceId)
        assertThat(issued.rawToken).startsWith("tmp_rt_${accountId}_${deviceId}_")
        assertThat(issued.hash).hasLength(64)
        assertThat(issued.hash).doesNotContain(issued.rawToken)
        assertThat(issued.toString()).doesNotContain(issued.rawToken)
        assertThat(issued.toString()).doesNotContain(issued.hash)

        val parsed = serviceA.parseRefreshToken(issued.rawToken)
        assertThat(parsed).isEqualTo(
            ParsedRefreshToken(
                accountId = accountId,
                deviceId = deviceId,
                rawToken = issued.rawToken,
            ),
        )

        assertThat(serviceA.matchesRefreshTokenHash(issued.rawToken, issued.hash)).isTrue()
        assertThat(serviceA.matchesRefreshTokenHash(issued.rawToken + "x", issued.hash)).isFalse()
        assertThat(serviceB.matchesRefreshTokenHash(issued.rawToken, issued.hash)).isFalse()

        // Malformed refresh tokens rejected cleanly.
        assertThat(serviceA.parseRefreshToken("")).isNull()
        assertThat(serviceA.parseRefreshToken("tmp_rt_notauuid_${deviceId}_${"a".repeat(43)}")).isNull()
        assertThat(serviceA.parseRefreshToken("tmp_rt_${accountId}_${deviceId}_short")).isNull()
        assertThat(serviceA.parseRefreshToken("wrong_${accountId}_${deviceId}_${"a".repeat(43)}")).isNull()
    }

    @Test
    fun `TokenService validates minimum secret lengths`() {
        assertThrows<IllegalArgumentException> {
            TokenService(jwtSecret = SecretValue("short"), tokenPepper = pepperA)
        }
        assertThrows<IllegalArgumentException> {
            TokenService(jwtSecret = secretV1, tokenPepper = SecretValue("short"))
        }
        assertThrows<IllegalArgumentException> {
            TokenService(
                jwtSecret = secretV1,
                jwtPreviousSecret = SecretValue("short"),
                tokenPepper = pepperA,
            )
        }
    }

    @Test
    fun `access token verification rejects non-positive lifetime and future nbf beyond clock skew`() {
        val now = Instant.parse("2026-06-01T10:00:00Z")
        val service = TokenService(jwtSecret = secretV1, tokenPepper = pepperA, clock = { now })
        val secretBytes = secretV1.value.toByteArray(Charsets.UTF_8)
        val accountId = UUID.randomUUID().toString()
        val deviceId = UUID.randomUUID().toString()

        fun mint(
            iat: Instant,
            exp: Instant,
            nbf: Instant? = null,
        ) = signCustomTimeJwt(service.activeKeyId(), accountId, deviceId, iat, exp, nbf, secretBytes)

        assertThat(service.verifyAccessToken(mint(now - 5.seconds, now - 5.seconds))).isNull()
        assertThat(service.verifyAccessToken(mint(now + 30.seconds, now + 10.seconds))).isNull()
        assertThat(service.verifyAccessToken(mint(now, now + 15.minutes, now + 61.seconds))).isNull()
        assertThat(service.verifyAccessToken(mint(now, now + 15.minutes, now + 30.seconds))).isNotNull()
        assertThat(service.verifyAccessToken(mint(now - 10.seconds, now + 15.minutes, now - 5.seconds))).isNotNull()
    }

    private fun signCustomTimeJwt(
        keyId: String,
        subject: String,
        deviceId: String,
        issuedAt: Instant,
        expiresAt: Instant,
        notBefore: Instant?,
        secretBytes: ByteArray,
    ): String {
        val header = JWSHeader.Builder(JWSAlgorithm.HS256).keyID(keyId).build()
        val builder =
            JWTClaimsSet
                .Builder()
                .subject(subject)
                .claim("did", deviceId)
                .issuer("tempo-backend")
                .issueTime(Date(issuedAt.toEpochMilliseconds()))
                .expirationTime(Date(expiresAt.toEpochMilliseconds()))
        if (notBefore != null) {
            builder.notBeforeTime(Date(notBefore.toEpochMilliseconds()))
        }
        return SignedJWT(header, builder.build())
            .apply { sign(MACSigner(secretBytes)) }
            .serialize()
    }

    private fun signTestJwt(
        algorithm: JWSAlgorithm,
        keyId: String?,
        subject: String,
        deviceId: String,
        issuedAt: Instant,
        secretBytes: ByteArray,
    ): String {
        val header = JWSHeader.Builder(algorithm).keyID(keyId).build()
        val claims =
            JWTClaimsSet
                .Builder()
                .subject(subject)
                .claim("did", deviceId)
                .issuer("tempo-backend")
                .issueTime(Date(issuedAt.toEpochMilliseconds()))
                .expirationTime(Date((issuedAt + 15.minutes).toEpochMilliseconds()))
                .build()
        return SignedJWT(header, claims)
            .apply { sign(MACSigner(secretBytes)) }
            .serialize()
    }
}
