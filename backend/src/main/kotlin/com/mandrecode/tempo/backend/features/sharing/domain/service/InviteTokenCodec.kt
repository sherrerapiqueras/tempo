package com.mandrecode.tempo.backend.features.sharing.domain.service

import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.config.SecretValue
import com.mandrecode.tempo.backend.features.sharing.domain.model.InviteConstants
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Generates high-entropy bearer invite tokens, computes domain-separated HMAC-SHA256 digests
 * keyed with the server pepper, validates token syntax, and constructs fragment-only invite URLs.
 */
class InviteTokenCodec(
    tokenPepper: SecretValue,
) {
    private val pepperKey: SecretKeySpec
    private val secureRandom = SecureRandom()

    init {
        val pepperBytes = tokenPepper.value.toByteArray(Charsets.UTF_8)
        require(pepperBytes.size >= AppConfig.MIN_SECRET_BYTES) {
            "AUTH_TOKEN_PEPPER must be at least ${AppConfig.MIN_SECRET_BYTES} bytes"
        }
        pepperKey = SecretKeySpec(pepperBytes, HMAC_SHA256_ALGORITHM)
    }

    fun generateToken(): String {
        val bytes = ByteArray(TOKEN_ENTROPY_BYTES)
        secureRandom.nextBytes(bytes)
        return BASE64_URL_ENCODER.encodeToString(bytes)
    }

    fun hashToken(rawToken: String): String {
        val mac = Mac.getInstance(HMAC_SHA256_ALGORITHM)
        mac.init(pepperKey)
        val payload = "$HASH_DOMAIN_PREFIX$rawToken".toByteArray(Charsets.UTF_8)
        return mac.doFinal(payload).toHexString()
    }

    fun isValidTokenSyntax(rawToken: String): Boolean = TOKEN_SYNTAX_REGEX.matches(rawToken)

    fun buildInviteUrl(
        inviteBaseUrl: String,
        rawToken: String,
    ): String = "${inviteBaseUrl.trimEnd('/')}/invite#$rawToken"

    private companion object {
        const val HMAC_SHA256_ALGORITHM = "HmacSHA256"
        const val TOKEN_ENTROPY_BYTES = 32
        const val HASH_DOMAIN_PREFIX = "tempo-category-invite-v1:"
        val BASE64_URL_ENCODER: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()
        val TOKEN_SYNTAX_REGEX =
            Regex("^[A-Za-z0-9_-]{${InviteConstants.MIN_TOKEN_LENGTH},${InviteConstants.MAX_TOKEN_LENGTH}}$")
    }
}
