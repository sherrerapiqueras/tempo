package com.mandrecode.tempo.backend.features.sharing.routes

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.http.RollingWindowRateLimiter
import com.mandrecode.tempo.backend.features.sharing.application.InviteRateLimiters
import com.mandrecode.tempo.backend.module
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.builtins.ListSerializer
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.minutes

class InviteWebRoutesTest {
    private val releaseFp =
        "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99"
    private val debugFp =
        "11:22:33:44:55:66:77:88:99:00:11:22:33:44:55:66:77:88:99:00:11:22:33:44:55:66:77:88:99:00:11:22"
    private val json = AppDependencies.defaultJson()

    @Test
    fun `GET invite returns strict CSP headers and fragment-handling fallback HTML`() =
        testApplication {
            val config = AppConfig.localDefaults()
            application { module(AppDependencies.default(config = config)) }

            val response = client.get("/invite?token=should-never-be-echoed")
            assertThat(response.status).isEqualTo(HttpStatusCode.OK)
            assertThat(response.contentType()?.withoutParameters()).isEqualTo(ContentType.Text.Html)
            assertThat(response.headers[HttpHeaders.CacheControl]).isEqualTo("no-store")
            assertThat(response.headers["X-Frame-Options"]).isEqualTo("DENY")
            assertThat(response.headers["X-Content-Type-Options"]).isEqualTo("nosniff")
            assertThat(response.headers["Referrer-Policy"]).isEqualTo("no-referrer")
            assertThat(response.headers["X-Robots-Tag"]).isEqualTo("noindex, nofollow")

            val trailingSlash = client.get("/invite/")
            assertThat(trailingSlash.status).isEqualTo(HttpStatusCode.OK)
            assertThat(trailingSlash.contentType()?.withoutParameters()).isEqualTo(ContentType.Text.Html)
            assertThat(trailingSlash.headers["X-Robots-Tag"]).isEqualTo("noindex, nofollow")
            assertThat(trailingSlash.headers["Content-Security-Policy"]).contains("default-src 'none'")

            val csp = response.headers["Content-Security-Policy"]
            assertThat(csp).contains("default-src 'none'")
            assertThat(csp).contains("connect-src 'none'")
            assertThat(csp).contains("frame-ancestors 'none'")
            assertThat(csp).contains("script-src 'nonce-")

            val body = response.bodyAsText()
            assertThat(body).doesNotContain("should-never-be-echoed")
            assertThat(body).contains("window.location.hash")
            assertThat(body).contains("tempo://invite#")
            assertThat(body).contains("https://play.google.com/store/apps/details?id=com.mandrecode.tempo")
        }

    @Test
    fun `GET invite enforces salted IP rate limit`() =
        testApplication {
            val config = AppConfig.localDefaults()
            val limiters =
                InviteRateLimiters(webFallback = RollingWindowRateLimiter(maxRequests = 1, window = 1.minutes))
            application { module(AppDependencies.default(config = config, inviteRateLimiters = limiters)) }

            assertThat(
                client.get("/invite") { header(HttpHeaders.XForwardedFor, "203.0.113.42") }.status,
            ).isEqualTo(HttpStatusCode.OK)
            val denied = client.get("/invite") { header(HttpHeaders.XForwardedFor, "203.0.113.42") }
            assertThat(denied.status).isEqualTo(HttpStatusCode.TooManyRequests)
            assertThat(denied.headers[HttpHeaders.RetryAfter]).isNotNull()
        }

    @Test
    fun `GET well-known assetlinks returns release and debug targets with cache header`() =
        testApplication {
            val config =
                AppConfig.localDefaults().copy(
                    androidAppLinksPackage = "com.mandrecode.tempo",
                    androidAppLinksSha256Fingerprints = listOf(releaseFp),
                    androidAppLinksDebugSha256Fingerprints = listOf(debugFp),
                )
            application { module(AppDependencies.default(config = config)) }

            val response = client.get("/.well-known/assetlinks.json")
            assertThat(response.status).isEqualTo(HttpStatusCode.OK)
            assertThat(response.contentType()?.withoutParameters()).isEqualTo(ContentType.Application.Json)
            assertThat(response.headers[HttpHeaders.CacheControl]).isEqualTo("public, max-age=3600")

            val statements =
                json.decodeFromString(
                    ListSerializer(AssetLinkStatementDto.serializer()),
                    response.bodyAsText(),
                )
            assertThat(statements).hasSize(2)
            assertThat(statements[0].target.packageName).isEqualTo("com.mandrecode.tempo")
            assertThat(statements[0].target.sha256CertFingerprints).containsExactly(releaseFp)
            assertThat(statements[1].target.packageName).isEqualTo("com.mandrecode.tempo.debug")
            assertThat(statements[1].target.sha256CertFingerprints).containsExactly(debugFp)
        }
}
