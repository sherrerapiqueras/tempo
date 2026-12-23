package com.mandrecode.tempo.backend.features.accounts.routes

import com.mandrecode.tempo.backend.core.config.SecretValue
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

const val WEB_DELETE_CSRF_COOKIE = "tempo_delete_csrf"
const val WEB_DELETE_CSRF_HOST_COOKIE = "__Host-tempo_delete_csrf"

private const val HMAC_SHA256_ALGORITHM = "HmacSHA256"
private const val WEB_DELETE_CSRF_KEY_DOMAIN = "tempo-web-delete-csrf-v1"
private const val COOKIE_SEPARATOR = "."
private const val EXPECTED_COOKIE_PARTS = 3
private val BASE64_URL_32_BYTES_REGEX = Regex("^[A-Za-z0-9_-]{43}$")
private val csrfBase64UrlEncoder: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()

/**
 * Parsed and verified CSRF + OIDC nonce pair extracted from the HMAC-signed deletion cookie.
 * Always redacted in [toString] so tokens never leak into logs or failure diagnostics.
 */
internal data class VerifiedWebDeleteCsrf(
    val csrfToken: String,
    val rawNonce: String,
) {
    override fun toString(): String = "VerifiedWebDeleteCsrf(csrfToken=[REDACTED], rawNonce=[REDACTED])"
}

internal fun webDeleteCsrfCookieName(isLocalEnvironment: Boolean): String =
    if (isLocalEnvironment) {
        WEB_DELETE_CSRF_COOKIE
    } else {
        WEB_DELETE_CSRF_HOST_COOKIE
    }

internal fun webDeleteCsrfCookiePath(isLocalEnvironment: Boolean): String =
    if (isLocalEnvironment) {
        WEB_DELETE_PATH
    } else {
        "/"
    }

internal fun deriveWebDeleteCsrfKey(authTokenPepper: SecretValue): ByteArray =
    computeHmacSha256(
        keyBytes = authTokenPepper.value.toByteArray(Charsets.UTF_8),
        message = WEB_DELETE_CSRF_KEY_DOMAIN,
    )

internal fun signCsrfCookie(
    csrfKey: ByteArray,
    csrfToken: String,
    rawNonce: String,
): String {
    val payload = "$csrfToken$COOKIE_SEPARATOR$rawNonce"
    val macBase64Url = csrfBase64UrlEncoder.encodeToString(computeHmacSha256(csrfKey, payload))
    return "$payload$COOKIE_SEPARATOR$macBase64Url"
}

internal fun verifyCsrfCookieAndForm(
    cookieValue: String?,
    formToken: String?,
    csrfKey: ByteArray,
): VerifiedWebDeleteCsrf? {
    val parts = cookieValue?.takeIf { it.isNotBlank() }?.split(COOKIE_SEPARATOR)
    val hasValidShape =
        !formToken.isNullOrBlank() &&
            parts != null &&
            parts.size == EXPECTED_COOKIE_PARTS &&
            parts.all { BASE64_URL_32_BYTES_REGEX.matches(it) }
    return if (!hasValidShape) {
        null
    } else {
        verifySignedParts(parts[0], parts[1], parts[2], formToken, csrfKey)
    }
}

private fun verifySignedParts(
    cookieCsrf: String,
    rawNonce: String,
    presentedSignature: String,
    formToken: String,
    csrfKey: ByteArray,
): VerifiedWebDeleteCsrf? {
    val expectedSignature =
        csrfBase64UrlEncoder.encodeToString(
            computeHmacSha256(csrfKey, "$cookieCsrf$COOKIE_SEPARATOR$rawNonce"),
        )
    val hmacValid =
        MessageDigest.isEqual(
            presentedSignature.toByteArray(Charsets.UTF_8),
            expectedSignature.toByteArray(Charsets.UTF_8),
        )
    val csrfMatches =
        MessageDigest.isEqual(
            cookieCsrf.toByteArray(Charsets.UTF_8),
            formToken.toByteArray(Charsets.UTF_8),
        )
    return if (hmacValid && csrfMatches) {
        VerifiedWebDeleteCsrf(csrfToken = cookieCsrf, rawNonce = rawNonce)
    } else {
        null
    }
}

private fun computeHmacSha256(
    keyBytes: ByteArray,
    message: String,
): ByteArray {
    val mac = Mac.getInstance(HMAC_SHA256_ALGORITHM)
    mac.init(SecretKeySpec(keyBytes, HMAC_SHA256_ALGORITHM))
    return mac.doFinal(message.toByteArray(Charsets.UTF_8))
}
