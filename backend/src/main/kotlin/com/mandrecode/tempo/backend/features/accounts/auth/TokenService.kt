package com.mandrecode.tempo.backend.features.accounts.auth

import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.config.SecretValue
import com.nimbusds.jose.JOSEException
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.MACSigner
import com.nimbusds.jose.crypto.MACVerifier
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.ParseException
import java.util.Base64
import java.util.Date
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Verified claims extracted from a valid HS256 access token.
 */
data class AccessTokenClaims(
    val accountId: UUID,
    val deviceId: UUID,
    val issuedAt: Instant,
    val expiresAt: Instant,
)

/**
 * Newly minted access token and its UTC expiration instant.
 */
data class IssuedAccessToken(
    val token: String,
    val expiresAt: Instant,
)

/**
 * Parsed routing fields extracted from a well-formed opaque refresh token.
 */
data class ParsedRefreshToken(
    val accountId: UUID,
    val deviceId: UUID,
    val rawToken: String,
)

/**
 * Newly minted opaque refresh token paired with its keyed HMAC-SHA256 digest for persistence.
 */
data class IssuedRefreshToken(
    val rawToken: String,
    val hash: String,
) {
    override fun toString(): String = "IssuedRefreshToken(rawToken=[REDACTED], hash=[REDACTED])"
}

/**
 * Issues and verifies 15-minute stateless HS256 JWT access tokens (with `kid`-based key rotation)
 * and RLS-friendly opaque refresh tokens hashed with HMAC-SHA256 + server pepper.
 */
class TokenService(
    jwtSecret: SecretValue,
    jwtPreviousSecret: SecretValue? = null,
    tokenPepper: SecretValue,
    private val issuer: String = AppConfig.DEFAULT_AUTH_JWT_ISSUER,
    private val accessTokenTtl: Duration = DEFAULT_ACCESS_TOKEN_TTL,
    private val clock: () -> Instant = { Clock.System.now() },
) {
    private val activeKid: String
    private val signer: MACSigner
    private val verifiersByKid: Map<String, MACVerifier>
    private val pepperKey: SecretKeySpec
    private val secureRandom = SecureRandom()

    init {
        val activeSecretBytes = jwtSecret.value.toByteArray(Charsets.UTF_8)
        require(activeSecretBytes.size >= AppConfig.MIN_SECRET_BYTES) {
            "AUTH_JWT_SECRET must be at least ${AppConfig.MIN_SECRET_BYTES} bytes"
        }
        val pepperBytes = tokenPepper.value.toByteArray(Charsets.UTF_8)
        require(pepperBytes.size >= AppConfig.MIN_SECRET_BYTES) {
            "AUTH_TOKEN_PEPPER must be at least ${AppConfig.MIN_SECRET_BYTES} bytes"
        }
        require(issuer.isNotBlank()) { "AUTH_JWT_ISSUER must not be blank" }
        require(accessTokenTtl.isPositive()) { "accessTokenTtl must be positive" }

        activeKid = deriveKeyId(activeSecretBytes)
        signer = MACSigner(activeSecretBytes)
        pepperKey = SecretKeySpec(pepperBytes, HMAC_SHA256_ALGORITHM)

        val verifiers = mutableMapOf(activeKid to MACVerifier(activeSecretBytes))
        if (jwtPreviousSecret != null) {
            val previousBytes = jwtPreviousSecret.value.toByteArray(Charsets.UTF_8)
            require(previousBytes.size >= AppConfig.MIN_SECRET_BYTES) {
                "AUTH_JWT_PREVIOUS_SECRET must be at least ${AppConfig.MIN_SECRET_BYTES} bytes"
            }
            verifiers[deriveKeyId(previousBytes)] = MACVerifier(previousBytes)
        }
        verifiersByKid = verifiers.toMap()
    }

    fun issueAccessToken(
        accountId: UUID,
        deviceId: UUID,
    ): IssuedAccessToken {
        val issuedAt = clock()
        val expiresAt = issuedAt + accessTokenTtl
        val header =
            JWSHeader
                .Builder(JWSAlgorithm.HS256)
                .keyID(activeKid)
                .build()
        val claims =
            JWTClaimsSet
                .Builder()
                .subject(accountId.toString())
                .claim(CLAIM_DEVICE_ID, deviceId.toString())
                .issuer(issuer)
                .issueTime(Date(issuedAt.toEpochMilliseconds()))
                .expirationTime(Date(expiresAt.toEpochMilliseconds()))
                .build()
        val signedJwt = SignedJWT(header, claims)
        signedJwt.sign(signer)
        return IssuedAccessToken(
            token = signedJwt.serialize(),
            expiresAt = expiresAt,
        )
    }

    fun verifyAccessToken(token: String): AccessTokenClaims? {
        if (token.isBlank() || token.length > MAX_JWT_LENGTH) {
            return null
        }
        return try {
            val signedJwt = SignedJWT.parse(token)
            verifySignedJwt(signedJwt)
        } catch (_: ParseException) {
            null
        } catch (_: JOSEException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun verifySignedJwt(signedJwt: SignedJWT): AccessTokenClaims? {
        val kid = signedJwt.header.keyID
        val isHs256 = signedJwt.header.algorithm == JWSAlgorithm.HS256
        val verifier = if (isHs256 && kid != null) verifiersByKid[kid] else null
        return if (verifier != null && signedJwt.verify(verifier)) {
            extractAndValidateClaims(signedJwt.jwtClaimsSet)
        } else {
            null
        }
    }

    private fun extractAndValidateClaims(claims: JWTClaimsSet): AccessTokenClaims? {
        val expirationDate = claims.expirationTime
        val issuedAtDate = claims.issueTime
        val notBefore = claims.notBeforeTime?.let { Instant.fromEpochMilliseconds(it.time) }
        val accountId = parseUuidOrNull(claims.subject)
        val deviceId = parseUuidOrNull(claims.getStringClaim(CLAIM_DEVICE_ID))
        val hasRequiredFields = expirationDate != null && issuedAtDate != null
        return if (hasRequiredFields && accountId != null && deviceId != null) {
            buildValidClaimsOrNull(
                issuerClaim = claims.issuer,
                accountId = accountId,
                deviceId = deviceId,
                issuedAt = Instant.fromEpochMilliseconds(issuedAtDate.time),
                expiresAt = Instant.fromEpochMilliseconds(expirationDate.time),
                notBefore = notBefore,
            )
        } else {
            null
        }
    }

    private fun buildValidClaimsOrNull(
        issuerClaim: String?,
        accountId: UUID,
        deviceId: UUID,
        issuedAt: Instant,
        expiresAt: Instant,
        notBefore: Instant?,
    ): AccessTokenClaims? {
        val now = clock()
        val timeRangeValid = expiresAt > issuedAt && now < expiresAt && issuedAt <= now + CLOCK_SKEW
        val notBeforeValid = notBefore == null || notBefore <= now + CLOCK_SKEW
        return if (issuerClaim == issuer && timeRangeValid && notBeforeValid) {
            AccessTokenClaims(
                accountId = accountId,
                deviceId = deviceId,
                issuedAt = issuedAt,
                expiresAt = expiresAt,
            )
        } else {
            null
        }
    }

    fun issueRefreshToken(
        accountId: UUID,
        deviceId: UUID,
    ): IssuedRefreshToken {
        val entropy = ByteArray(REFRESH_TOKEN_ENTROPY_BYTES)
        secureRandom.nextBytes(entropy)
        val encodedEntropy = BASE64_URL_ENCODER.encodeToString(entropy)
        val rawToken = "$REFRESH_TOKEN_PREFIX${accountId}_${deviceId}_$encodedEntropy"
        return IssuedRefreshToken(
            rawToken = rawToken,
            hash = hashRefreshToken(rawToken),
        )
    }

    fun hashRefreshToken(rawToken: String): String {
        val mac = Mac.getInstance(HMAC_SHA256_ALGORITHM)
        mac.init(pepperKey)
        return mac.doFinal(rawToken.toByteArray(Charsets.UTF_8)).toHexString()
    }

    fun matchesRefreshTokenHash(
        presentedRawToken: String,
        storedHash: String,
    ): Boolean {
        val computed = hashRefreshToken(presentedRawToken).toByteArray(Charsets.UTF_8)
        val stored = storedHash.toByteArray(Charsets.UTF_8)
        return MessageDigest.isEqual(computed, stored)
    }

    fun parseRefreshToken(rawToken: String): ParsedRefreshToken? {
        val match = REFRESH_TOKEN_REGEX.matchEntire(rawToken)
        val accountId = match?.let { parseUuidOrNull(it.groupValues[1]) }
        val deviceId = match?.let { parseUuidOrNull(it.groupValues[2]) }
        val hasValidEntropy = match != null && hasExpectedEntropyLength(match.groupValues[3])
        return if (accountId != null && deviceId != null && hasValidEntropy) {
            ParsedRefreshToken(
                accountId = accountId,
                deviceId = deviceId,
                rawToken = rawToken,
            )
        } else {
            null
        }
    }

    fun activeKeyId(): String = activeKid

    companion object {
        const val TOKEN_TYPE_BEARER = "Bearer"
        const val CLAIM_DEVICE_ID = "did"
        const val REFRESH_TOKEN_PREFIX = "tmp_rt_"
        const val REFRESH_TOKEN_ENTROPY_BYTES = 32
        private const val HMAC_SHA256_ALGORITHM = "HmacSHA256"
        private const val KEY_ID_HEX_LENGTH = 16
        private const val MAX_JWT_LENGTH = 4096
        val DEFAULT_ACCESS_TOKEN_TTL: Duration = 15.minutes
        private val CLOCK_SKEW: Duration = 60.seconds
        private val BASE64_URL_ENCODER: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()
        private const val UUID_PATTERN = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"
        private val REFRESH_TOKEN_REGEX =
            Regex("^${REFRESH_TOKEN_PREFIX}($UUID_PATTERN)_($UUID_PATTERN)_([A-Za-z0-9_-]{43})$")

        fun fromConfig(
            config: AppConfig,
            clock: () -> Instant = { Clock.System.now() },
        ): TokenService =
            TokenService(
                jwtSecret = config.authJwtSecret,
                jwtPreviousSecret = config.authJwtPreviousSecret,
                tokenPepper = config.authTokenPepper,
                issuer = config.authJwtIssuer,
                clock = clock,
            )

        internal fun deriveKeyId(secretBytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(secretBytes)
            return digest.toHexString().take(KEY_ID_HEX_LENGTH)
        }
    }
}

private val BASE64_URL_DECODER: Base64.Decoder = Base64.getUrlDecoder()

private fun hasExpectedEntropyLength(encodedEntropy: String): Boolean =
    try {
        BASE64_URL_DECODER.decode(encodedEntropy).size == TokenService.REFRESH_TOKEN_ENTROPY_BYTES
    } catch (_: IllegalArgumentException) {
        false
    }

private fun parseUuidOrNull(raw: String?): UUID? =
    if (raw.isNullOrBlank()) {
        null
    } else {
        try {
            UUID.fromString(raw)
        } catch (_: IllegalArgumentException) {
            null
        }
    }
