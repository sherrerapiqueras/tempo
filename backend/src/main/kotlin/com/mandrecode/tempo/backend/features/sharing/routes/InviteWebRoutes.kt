package com.mandrecode.tempo.backend.features.sharing.routes

import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.http.RateLimitResult
import com.mandrecode.tempo.backend.core.http.SkipProblemStatusPagesKey
import com.mandrecode.tempo.backend.core.http.clientIpRateLimitKey
import com.mandrecode.tempo.backend.features.sharing.application.InviteRateLimiters
import com.mandrecode.tempo.backend.features.sharing.domain.model.InviteConstants
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.withCharset
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.security.SecureRandom
import java.util.Base64

const val INVITE_WEB_PATH = "/invite"
const val ASSET_LINKS_PATH = "/.well-known/assetlinks.json"

private const val CSP_NONCE_BYTES = 16
private const val ASSET_LINKS_CACHE_CONTROL = "public, max-age=3600"
private const val HANDLE_ALL_URLS_RELATION = "delegate_permission/common.handle_all_urls"
private const val ANDROID_APP_NAMESPACE = "android_app"

private val secureRandom = SecureRandom()
private val base64UrlEncoder: Base64.Encoder = Base64.getUrlEncoder().withoutPadding()

@Serializable
data class AssetLinkStatementDto(
    val relation: List<String>,
    val target: AssetLinkTargetDto,
)

@Serializable
data class AssetLinkTargetDto(
    val namespace: String,
    @SerialName("package_name")
    val packageName: String,
    @SerialName("sha256_cert_fingerprints")
    val sha256CertFingerprints: List<String>,
)

/**
 * Unauthenticated web invite fallback (`GET /invite`) and Digital Asset Links
 * (`GET /.well-known/assetlinks.json`) routes (`#299`).
 *
 * The invite bearer token travels exclusively in the URL `#fragment`, so the server never sees,
 * echoes, or logs it.
 */
fun Route.inviteWebRoutes(
    config: AppConfig,
    rateLimiters: InviteRateLimiters,
) {
    val playStoreUrl = "https://play.google.com/store/apps/details?id=${config.androidAppLinksPackage}"

    val handleInviteWeb: suspend io.ktor.server.routing.RoutingContext.() -> Unit = {
        val ipKey = call.clientIpRateLimitKey(rateLimiters.ipHasher)
        val limitResult = rateLimiters.webFallback.check(ipKey)
        val nonce = generateCspNonce()
        call.applyInviteSecurityHeaders(nonce)
        if (limitResult is RateLimitResult.Denied) {
            call.attributes.put(SkipProblemStatusPagesKey, true)
            call.response.header(HttpHeaders.RetryAfter, limitResult.retryAfterSeconds.toString())
            call.respondText(
                text = renderRateLimitedHtml(nonce),
                contentType = ContentType.Text.Html.withCharset(Charsets.UTF_8),
                status = HttpStatusCode.TooManyRequests,
            )
        } else {
            call.respondText(
                text = renderInviteFallbackHtml(nonce = nonce, playStoreUrl = playStoreUrl),
                contentType = ContentType.Text.Html.withCharset(Charsets.UTF_8),
                status = HttpStatusCode.OK,
            )
        }
    }

    get(INVITE_WEB_PATH, handleInviteWeb)
    get("$INVITE_WEB_PATH/", handleInviteWeb)

    get(ASSET_LINKS_PATH) {
        call.response.header(HttpHeaders.CacheControl, ASSET_LINKS_CACHE_CONTROL)
        call.response.header("X-Content-Type-Options", "nosniff")
        call.respond(HttpStatusCode.OK, buildAssetLinksStatements(config))
    }
}

internal fun buildAssetLinksStatements(config: AppConfig): List<AssetLinkStatementDto> =
    buildList {
        if (config.androidAppLinksSha256Fingerprints.isNotEmpty()) {
            add(
                AssetLinkStatementDto(
                    relation = listOf(HANDLE_ALL_URLS_RELATION),
                    target =
                        AssetLinkTargetDto(
                            namespace = ANDROID_APP_NAMESPACE,
                            packageName = config.androidAppLinksPackage,
                            sha256CertFingerprints = config.androidAppLinksSha256Fingerprints,
                        ),
                ),
            )
        }
        if (config.androidAppLinksDebugSha256Fingerprints.isNotEmpty()) {
            add(
                AssetLinkStatementDto(
                    relation = listOf(HANDLE_ALL_URLS_RELATION),
                    target =
                        AssetLinkTargetDto(
                            namespace = ANDROID_APP_NAMESPACE,
                            packageName = "${config.androidAppLinksPackage}.debug",
                            sha256CertFingerprints = config.androidAppLinksDebugSha256Fingerprints,
                        ),
                ),
            )
        }
    }

private fun ApplicationCall.applyInviteSecurityHeaders(nonce: String) {
    val csp =
        "default-src 'none'; " +
            "script-src 'nonce-$nonce'; " +
            "style-src 'nonce-$nonce'; " +
            "connect-src 'none'; " +
            "frame-ancestors 'none'; " +
            "base-uri 'none'; " +
            "form-action 'none'"
    response.header("Content-Security-Policy", csp)
    response.header("X-Frame-Options", "DENY")
    response.header("X-Content-Type-Options", "nosniff")
    response.header("Referrer-Policy", "no-referrer")
    response.header("X-Robots-Tag", "noindex, nofollow")
    response.header(HttpHeaders.CacheControl, "no-store")
}

private fun generateCspNonce(): String {
    val bytes = ByteArray(CSP_NONCE_BYTES)
    secureRandom.nextBytes(bytes)
    return base64UrlEncoder.encodeToString(bytes)
}

private fun renderInviteFallbackHtml(
    nonce: String,
    playStoreUrl: String,
): String {
    val escapedPlayStoreUrl = escapeHtmlAttribute(playStoreUrl)
    val minLen = InviteConstants.MIN_TOKEN_LENGTH
    val maxLen = InviteConstants.MAX_TOKEN_LENGTH
    return """
        <!DOCTYPE html>
        <html lang="en">
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width, initial-scale=1" />
          <meta name="referrer" content="no-referrer" />
          <title>Open shared list in Tempo</title>
          <style nonce="$nonce">
            body { font-family: system-ui, -apple-system, sans-serif; margin: 0; padding: 2rem; background: #f8f9fa; color: #1b1b1f; display: flex; justify-content: center; }
            main { max-width: 28rem; width: 100%; background: #fff; border-radius: 1rem; padding: 1.75rem; box-shadow: 0 2px 12px rgba(0,0,0,0.08); }
            h1 { font-size: 1.35rem; margin: 0 0 0.75rem; }
            p { line-height: 1.5; margin: 0 0 1.25rem; color: #44474f; }
            a.btn { display: block; text-align: center; text-decoration: none; padding: 0.85rem 1rem; border-radius: 999px; font-weight: 600; margin-bottom: 0.75rem; }
            a.primary { background: #1b6ef3; color: #fff; }
            a.secondary { background: #e8eef7; color: #1b1b1f; }
            .hidden { display: none; }
          </style>
        </head>
        <body>
          <main>
            <h1>Shared list invite</h1>
            <p id="status-msg">Open this invite link in the Tempo app to preview and join the shared list.</p>
            <a id="open-app-btn" class="btn primary hidden" rel="noopener noreferrer">Open in Tempo</a>
            <a class="btn secondary" href="$escapedPlayStoreUrl" rel="noopener noreferrer">Get Tempo on Google Play</a>
          </main>
          <script nonce="$nonce">
            (function () {
              var hash = window.location.hash || "";
              var token = hash.charAt(0) === "#" ? hash.slice(1) : "";
              var pattern = /^[A-Za-z0-9_-]{$minLen,$maxLen}$/;
              var openBtn = document.getElementById("open-app-btn");
              var statusMsg = document.getElementById("status-msg");
              if (pattern.test(token)) {
                openBtn.setAttribute("href", "tempo://invite#" + token);
                openBtn.classList.remove("hidden");
              } else {
                statusMsg.textContent = "This invite link appears incomplete or invalid. Ask the owner for a new link.";
              }
            })();
          </script>
        </body>
        </html>
        """.trimIndent()
}

private fun renderRateLimitedHtml(nonce: String): String =
    """
    <!DOCTYPE html>
    <html lang="en">
    <head>
      <meta charset="utf-8" />
      <meta name="viewport" content="width=device-width, initial-scale=1" />
      <title>Too many requests</title>
      <style nonce="$nonce">
        body { font-family: system-ui, -apple-system, sans-serif; margin: 0; padding: 2rem; background: #f8f9fa; color: #1b1b1f; display: flex; justify-content: center; }
        main { max-width: 28rem; width: 100%; background: #fff; border-radius: 1rem; padding: 1.75rem; box-shadow: 0 2px 12px rgba(0,0,0,0.08); }
      </style>
    </head>
    <body>
      <main>
        <h1>Too many requests</h1>
        <p>Please wait a moment and try opening the invite link again.</p>
      </main>
    </body>
    </html>
    """.trimIndent()

private fun escapeHtmlAttribute(value: String): String =
    value
        .replace("&", "&amp;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
