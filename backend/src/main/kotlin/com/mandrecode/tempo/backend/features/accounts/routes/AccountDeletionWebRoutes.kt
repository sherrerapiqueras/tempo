package com.mandrecode.tempo.backend.features.accounts.routes

import com.mandrecode.tempo.backend.core.config.SecretValue
import com.mandrecode.tempo.backend.core.http.AccountRateLimiters
import com.mandrecode.tempo.backend.core.http.RateLimitResult
import com.mandrecode.tempo.backend.core.http.SkipProblemStatusPagesKey
import com.mandrecode.tempo.backend.core.http.clientIpRateLimitKey
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLifecycleService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLinkingService
import com.mandrecode.tempo.backend.features.accounts.auth.WebAccountDeletionOutcome
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.withCharset
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.contentType
import io.ktor.server.request.receiveParameters
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import java.security.SecureRandom
import java.util.Base64

const val WEB_DELETE_PATH = "/account/delete"
const val WEB_DELETE_CSRF_FIELD = "csrfToken"
const val WEB_DELETE_PROVIDER_FIELD = "provider"
const val WEB_DELETE_ID_TOKEN_FIELD = "idToken"
const val WEB_DELETE_DEFAULT_PROVIDER = "google"

private const val CSRF_TOKEN_BYTES = 32
private const val OIDC_NONCE_BYTES = 32
private const val CSP_NONCE_BYTES = 16
private const val SAME_SITE_ATTR = "SameSite"
private const val SAME_SITE_STRICT = "Strict"

private val secureRandom = SecureRandom()
private val base64UrlEncoder: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()

/**
 * Unauthenticated Google Play public web account-deletion routes (`GET` / `POST /account/delete`).
 *
 * Enforces strict Content-Security-Policy and `X-Frame-Options: DENY` headers, HMAC-SHA256-signed
 * `HttpOnly; SameSite=Strict` cookies (`__Host-` prefixed outside local), server-issued OIDC
 * `nonce` binding, web-client-pinned OIDC verification, salted-IP rate limiting, and zero-PII HTML
 * responses.
 */
fun Route.accountDeletionWebRoutes(
    accountLifecycleService: AccountLifecycleService?,
    googleWebClientId: String,
    isLocalEnvironment: Boolean,
    authTokenPepper: SecretValue,
    rateLimiters: AccountRateLimiters,
) {
    val trimmedWebClientId = googleWebClientId.trim()
    val csrfKey = deriveWebDeleteCsrfKey(authTokenPepper)

    get(WEB_DELETE_PATH) {
        val cspNonce = generateRandomToken(CSP_NONCE_BYTES)
        val hasWebClientId = trimmedWebClientId.isNotEmpty()
        call.applyWebSecurityHeaders(nonce = cspNonce, includeGoogleGsi = hasWebClientId)
        val (csrfToken, oidcNonceHash) =
            if (hasWebClientId) {
                val issuedCsrf = generateRandomToken(CSRF_TOKEN_BYTES)
                val issuedRawNonce = generateRandomToken(OIDC_NONCE_BYTES)
                val signedCookie = signCsrfCookie(csrfKey, issuedCsrf, issuedRawNonce)
                call.setCsrfCookie(signedCookie, isLocalEnvironment)
                issuedCsrf to AccountLinkingService.sha256Hex(issuedRawNonce)
            } else {
                "" to ""
            }
        call.respondText(
            text =
                renderDeletionPageHtml(
                    nonce = cspNonce,
                    csrfToken = csrfToken,
                    oidcNonceHash = oidcNonceHash,
                    googleWebClientId = trimmedWebClientId,
                ),
            contentType = ContentType.Text.Html.withCharset(Charsets.UTF_8),
            status = HttpStatusCode.OK,
        )
    }

    post(WEB_DELETE_PATH) {
        call.handleWebDeletePost(
            accountLifecycleService = accountLifecycleService,
            googleWebClientId = trimmedWebClientId,
            isLocalEnvironment = isLocalEnvironment,
            csrfKey = csrfKey,
            rateLimiters = rateLimiters,
        )
    }
}

private suspend fun ApplicationCall.handleWebDeletePost(
    accountLifecycleService: AccountLifecycleService?,
    googleWebClientId: String,
    isLocalEnvironment: Boolean,
    csrfKey: ByteArray,
    rateLimiters: AccountRateLimiters,
) {
    clearCsrfCookie(isLocalEnvironment)
    val ipKey = clientIpRateLimitKey(rateLimiters.ipHasher)
    val limitResult = rateLimiters.webAccountDelete.check(ipKey)
    when {
        limitResult is RateLimitResult.Denied -> {
            response.header(HttpHeaders.RetryAfter, limitResult.retryAfterSeconds.toString())
            respondResultHtml(
                status = HttpStatusCode.TooManyRequests,
                heading = "Too many requests",
                message = "Too many deletion attempts were made. Please wait a minute and try again.",
            )
        }

        googleWebClientId.isEmpty() -> {
            respondResultHtml(
                status = HttpStatusCode.ServiceUnavailable,
                heading = "Web sign-in deletion unavailable",
                message = "Browser-based Google sign-in is not configured on this server.",
            )
        }

        else -> {
            processWebDeleteForm(
                accountLifecycleService = accountLifecycleService,
                isLocalEnvironment = isLocalEnvironment,
                csrfKey = csrfKey,
            )
        }
    }
}

private suspend fun ApplicationCall.processWebDeleteForm(
    accountLifecycleService: AccountLifecycleService?,
    isLocalEnvironment: Boolean,
    csrfKey: ByteArray,
) {
    val contentType = request.contentType().withoutParameters()
    if (!contentType.match(ContentType.Application.FormUrlEncoded)) {
        respondResultHtml(
            status = HttpStatusCode.BadRequest,
            heading = "Invalid request",
            message = "Please submit the account deletion form from the deletion page.",
        )
        return
    }

    val parameters = receiveParameters()
    val cookieValue = request.cookies[webDeleteCsrfCookieName(isLocalEnvironment)]
    val formToken = parameters[WEB_DELETE_CSRF_FIELD]
    val verifiedCsrf =
        verifyCsrfCookieAndForm(
            cookieValue = cookieValue,
            formToken = formToken,
            csrfKey = csrfKey,
        )
    when {
        verifiedCsrf == null -> {
            respondResultHtml(
                status = HttpStatusCode.Forbidden,
                heading = "Security check failed",
                message = "Your session token was missing or expired. Please reload the page and try again.",
            )
        }

        accountLifecycleService == null -> {
            respondResultHtml(
                status = HttpStatusCode.ServiceUnavailable,
                heading = "Service unavailable",
                message = "Account deletion is temporarily unavailable. Please try again later.",
            )
        }

        else -> {
            val providerRaw =
                parameters[WEB_DELETE_PROVIDER_FIELD]
                    ?.trim()
                    .takeUnless { it.isNullOrEmpty() }
                    ?: WEB_DELETE_DEFAULT_PROVIDER
            val idToken = parameters[WEB_DELETE_ID_TOKEN_FIELD].orEmpty()
            val outcome =
                accountLifecycleService.deleteLinkedAccountByIdentity(
                    providerRaw = providerRaw,
                    idToken = idToken,
                    expectedNonce = verifiedCsrf.rawNonce,
                )
            respondDeletionOutcome(outcome)
        }
    }
}

private suspend fun ApplicationCall.respondDeletionOutcome(outcome: WebAccountDeletionOutcome) {
    when (outcome) {
        WebAccountDeletionOutcome.Deleted -> {
            respondResultHtml(
                status = HttpStatusCode.OK,
                heading = "Cloud account deleted",
                message =
                    "Your Tempo cloud account and linked sign-in record have been permanently deleted. " +
                        "Local data stored on your devices is untouched.",
            )
        }

        WebAccountDeletionOutcome.AccountNotFound -> {
            respondResultHtml(
                status = HttpStatusCode.NotFound,
                heading = "No linked account found",
                message =
                    "No Tempo cloud account is linked to this sign-in identity. " +
                        "If you used an anonymous account, delete it from inside the Tempo app or wait for " +
                        "the automatic 12-month inactivity purge.",
            )
        }

        WebAccountDeletionOutcome.InvalidToken -> {
            respondResultHtml(
                status = HttpStatusCode.Unauthorized,
                heading = "Verification failed",
                message = "We could not verify your sign-in token. Please reload the page and try again.",
            )
        }

        WebAccountDeletionOutcome.ProviderUnavailable -> {
            respondResultHtml(
                status = HttpStatusCode.ServiceUnavailable,
                heading = "Sign-in unavailable",
                message = "External sign-in verification is not currently available. Please try again later.",
            )
        }
    }
}

private suspend fun ApplicationCall.respondResultHtml(
    status: HttpStatusCode,
    heading: String,
    message: String,
) {
    attributes.put(SkipProblemStatusPagesKey, true)
    val nonce = generateRandomToken(CSP_NONCE_BYTES)
    applyWebSecurityHeaders(nonce = nonce, includeGoogleGsi = false)
    respondText(
        text = renderResultPageHtml(nonce = nonce, heading = heading, message = message),
        contentType = ContentType.Text.Html.withCharset(Charsets.UTF_8),
        status = status,
    )
}

private fun ApplicationCall.setCsrfCookie(
    signedCookieValue: String,
    isLocalEnvironment: Boolean,
) {
    response.cookies.append(
        name = webDeleteCsrfCookieName(isLocalEnvironment),
        value = signedCookieValue,
        httpOnly = true,
        secure = !isLocalEnvironment,
        path = webDeleteCsrfCookiePath(isLocalEnvironment),
        extensions = mapOf(SAME_SITE_ATTR to SAME_SITE_STRICT),
    )
}

private fun ApplicationCall.clearCsrfCookie(isLocalEnvironment: Boolean) {
    response.cookies.append(
        name = webDeleteCsrfCookieName(isLocalEnvironment),
        value = "",
        maxAge = 0L,
        httpOnly = true,
        secure = !isLocalEnvironment,
        path = webDeleteCsrfCookiePath(isLocalEnvironment),
        extensions = mapOf(SAME_SITE_ATTR to SAME_SITE_STRICT),
    )
}

private fun ApplicationCall.applyWebSecurityHeaders(
    nonce: String,
    includeGoogleGsi: Boolean,
) {
    val csp =
        if (includeGoogleGsi) {
            "default-src 'none'; " +
                "script-src 'nonce-$nonce' https://accounts.google.com/gsi/client; " +
                "style-src 'nonce-$nonce' https://accounts.google.com/gsi/style; " +
                "frame-src https://accounts.google.com/gsi/; " +
                "connect-src https://accounts.google.com/gsi/; " +
                "form-action 'self'; frame-ancestors 'none'; base-uri 'none'"
        } else {
            "default-src 'none'; style-src 'nonce-$nonce'; form-action 'self'; " +
                "frame-ancestors 'none'; base-uri 'none'"
        }
    response.header("Content-Security-Policy", csp)
    response.header("X-Frame-Options", "DENY")
    response.header("X-Content-Type-Options", "nosniff")
    response.header("Referrer-Policy", "no-referrer")
    response.header(HttpHeaders.CacheControl, "no-store")
}

private fun generateRandomToken(byteCount: Int): String {
    val bytes = ByteArray(byteCount)
    secureRandom.nextBytes(bytes)
    return base64UrlEncoder.encodeToString(bytes)
}
