package com.mandrecode.tempo.backend.features.accounts.routes

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.config.SecretValue
import com.mandrecode.tempo.backend.core.db.DatabaseClient
import com.mandrecode.tempo.backend.core.db.DatabaseHealthCheck
import com.mandrecode.tempo.backend.core.http.AccountRateLimiters
import com.mandrecode.tempo.backend.core.http.RollingWindowRateLimiter
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLinkingService
import com.mandrecode.tempo.backend.features.accounts.auth.GoogleIdTokenVerifier
import com.mandrecode.tempo.backend.features.accounts.auth.WebAccountDeletionOutcome
import com.mandrecode.tempo.backend.module
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jose.jwk.source.ImmutableJWKSet
import com.nimbusds.jose.proc.SecurityContext
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.contentType
import io.ktor.http.formUrlEncode
import io.ktor.server.testing.testApplication
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.util.Date
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class AccountDeletionWebRoutesTest {
    private val testRsaKey: RSAKey = RSAKeyGenerator(2048).keyID("google-web-test-1").generate()
    private val testJwkSource = ImmutableJWKSet<SecurityContext>(JWKSet(testRsaKey.toPublicJWK()))

    private data class WebDeleteFormValues(
        val cookieName: String,
        val cookieValue: String,
        val csrfToken: String,
        val oidcNonceHash: String,
    )

    @Test
    fun `withDatabase omits Google web verifier when blank and wires it when configured`() =
        runTest {
            val dbClient = mockk<DatabaseClient>(relaxed = true)
            val wiredWithBlankWebId =
                AppDependencies.withDatabase(
                    config =
                        AppConfig.fromEnv(
                            mapOf(
                                AppConfig.ENV_TEMPO_ENV to "local",
                                AppConfig.ENV_GOOGLE_OAUTH_CLIENT_IDS to TEST_MOBILE_CLIENT_ID,
                                AppConfig.ENV_GOOGLE_WEB_CLIENT_ID to "",
                            ),
                        ),
                    databaseClient = dbClient,
                    databaseHealthCheck = DatabaseHealthCheck(dbClient),
                )
            val blankOutcome =
                checkNotNull(wiredWithBlankWebId.accountLifecycleService).deleteLinkedAccountByIdentity(
                    providerRaw = "google",
                    idToken = "some-token",
                    expectedNonce = "raw-nonce",
                )
            assertThat(blankOutcome).isEqualTo(WebAccountDeletionOutcome.ProviderUnavailable)

            val wiredWithWebId =
                AppDependencies.withDatabase(
                    config =
                        AppConfig.fromEnv(
                            mapOf(
                                AppConfig.ENV_TEMPO_ENV to "local",
                                AppConfig.ENV_GOOGLE_WEB_CLIENT_ID to TEST_WEB_CLIENT_ID,
                            ),
                        ),
                    databaseClient = dbClient,
                    databaseHealthCheck = DatabaseHealthCheck(dbClient),
                )
            assertThat(wiredWithWebId.accountLifecycleService).isNotNull()
        }

    @Test
    fun `GET account delete sets __Host- cookie, HMAC+nonce, X-Frame-Options, and strict CSP in production`() =
        testApplication {
            val harness = buildLifecycleHarness(environment = "production", googleWebClientId = TEST_WEB_CLIENT_ID)
            application { module(harness.deps) }

            val res = client.get("/account/delete")
            assertThat(res.status).isEqualTo(HttpStatusCode.OK)
            assertThat(res.contentType()?.withoutParameters()).isEqualTo(ContentType.Text.Html)
            val csp = checkNotNull(res.headers["Content-Security-Policy"])
            assertThat(csp).contains("default-src 'none'")
            assertThat(csp).contains("frame-ancestors 'none'")
            assertThat(csp).contains("base-uri 'none'")
            assertThat(csp).contains("form-action 'self'")
            assertThat(csp).contains("https://accounts.google.com/gsi/client")
            assertThat(csp).contains("'nonce-")
            assertThat(res.headers["X-Frame-Options"]).isEqualTo("DENY")
            assertThat(res.headers["X-Content-Type-Options"]).isEqualTo("nosniff")
            assertThat(res.headers["Referrer-Policy"]).isEqualTo("no-referrer")
            assertThat(res.headers[HttpHeaders.CacheControl]).isEqualTo("no-store")

            val setCookie = checkNotNull(res.headers[HttpHeaders.SetCookie])
            assertThat(setCookie).contains("$WEB_DELETE_CSRF_HOST_COOKIE=")
            assertThat(setCookie).contains("Path=/")
            assertThat(setCookie).doesNotContain("Domain=")
            assertThat(setCookie).contains("HttpOnly")
            assertThat(setCookie).contains("SameSite=Strict")
            assertThat(setCookie).contains("Secure")

            val html = res.bodyAsText()
            val form = extractWebDeleteForm(res, html, isLocalEnvironment = false)
            val cookieParts = form.cookieValue.split('.')
            assertThat(cookieParts).hasSize(3)
            val cookieCsrf = cookieParts[0]
            val rawNonce = cookieParts[1]
            val signature = cookieParts[2]

            assertThat(form.csrfToken).isEqualTo(cookieCsrf)
            assertThat(form.oidcNonceHash).isEqualTo(AccountLinkingService.sha256Hex(rawNonce))
            assertThat(form.oidcNonceHash).matches("^[0-9a-f]{64}$")
            assertThat(html).contains("12 months")
            assertThat(html).contains("Settings &rarr; Cloud Account")
            assertThat(html).contains("data-client_id=\"$TEST_WEB_CLIENT_ID\"")
            assertThat(html).contains("data-nonce=\"${form.oidcNonceHash}\"")
            assertThat(html).contains("name=\"$WEB_DELETE_CSRF_FIELD\"")
            assertThat(html).doesNotContain(rawNonce)
            assertThat(html).doesNotContain(signature)
            assertThat(html).doesNotContain(form.cookieValue)
        }

    @Test
    fun `blank GOOGLE_WEB_CLIENT_ID omits CSRF cookie on GET and returns 503 on POST`() =
        testApplication {
            val harness = buildLifecycleHarness(environment = "production", googleWebClientId = "")
            application { module(harness.deps) }

            val created = createLifecycleAccount(client, harness.deps.json)
            linkGoogleAccount(client, harness.deps.json, created.accessToken, "valid-google-token")

            val getRes = client.get("/account/delete")
            assertThat(getRes.status).isEqualTo(HttpStatusCode.OK)
            assertThat(getRes.headers[HttpHeaders.SetCookie]).isNull()
            assertThat(getRes.headers["X-Frame-Options"]).isEqualTo("DENY")
            val csp = checkNotNull(getRes.headers["Content-Security-Policy"])
            assertThat(csp).doesNotContain("accounts.google.com")
            assertThat(csp).doesNotContain("script-src")
            val html = getRes.bodyAsText()
            assertThat(html).contains("Web sign-in deletion unavailable")
            assertThat(html).contains("12 months")
            assertThat(html).doesNotContain("g_id_signin")
            assertThat(html).doesNotContain("data-nonce=")

            val validCsrf = "a".repeat(43)
            val signedCookie = signCsrfCookie(harness.csrfKey, validCsrf, "b".repeat(43))
            val postRes =
                postWebDelete(client, WEB_DELETE_CSRF_HOST_COOKIE, signedCookie, validCsrf, "valid-google-token")
            assertThat(postRes.status).isEqualTo(HttpStatusCode.ServiceUnavailable)
            assertThat(postRes.headers["X-Frame-Options"]).isEqualTo("DENY")
            assertThat(postRes.headers[HttpHeaders.SetCookie]).contains("Max-Age=0")
            assertThat(harness.store.accounts).hasSize(1)
        }

    @Test
    fun `local GET account delete uses non-Host cookie scoped to account delete without Secure`() =
        testApplication {
            val harness = buildLifecycleHarness(environment = "local", googleWebClientId = TEST_WEB_CLIENT_ID)
            application { module(harness.deps) }

            val res = client.get("/account/delete")
            assertThat(res.status).isEqualTo(HttpStatusCode.OK)
            val setCookie = checkNotNull(res.headers[HttpHeaders.SetCookie])
            assertThat(setCookie).startsWith("$WEB_DELETE_CSRF_COOKIE=")
            assertThat(setCookie).doesNotContain(WEB_DELETE_CSRF_HOST_COOKIE)
            assertThat(setCookie).contains("Path=$WEB_DELETE_PATH")
            assertThat(setCookie).contains("HttpOnly")
            assertThat(setCookie).contains("SameSite=Strict")
            assertThat(setCookie).doesNotContain("Secure")
        }

    @Test
    fun `POST account delete enforces HMAC cookie, CSRF, mobile audience rejection, and OIDC nonce binding`() =
        testApplication {
            val harness =
                buildLifecycleHarness(
                    environment = "production",
                    googleWebClientId = TEST_WEB_CLIENT_ID,
                    rateLimiters =
                        AccountRateLimiters(
                            accountCreate = generousLimiter(),
                            tokenRefresh = generousLimiter(),
                            deviceRevoke = generousLimiter(),
                            webAccountDelete = generousLimiter(),
                        ),
                    mobileVerifier =
                        GoogleIdTokenVerifier(
                            allowedClientIds = listOf(TEST_MOBILE_CLIENT_ID, TEST_WEB_CLIENT_ID),
                            jwkSource = testJwkSource,
                            clock = { LIFECYCLE_FIXED_NOW },
                        ),
                    webVerifier =
                        GoogleIdTokenVerifier(
                            allowedClientIds = listOf(TEST_WEB_CLIENT_ID),
                            jwkSource = testJwkSource,
                            clock = { LIFECYCLE_FIXED_NOW },
                        ),
                )
            application { module(harness.deps) }

            val rootLogger = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
            val appender = ListAppender<ILoggingEvent>().apply { start() }
            rootLogger.addAppender(appender)
            try {
                val created = createLifecycleAccount(client, harness.deps.json)
                linkGoogleAccount(
                    client,
                    harness.deps.json,
                    created.accessToken,
                    signGoogleToken(audience = TEST_MOBILE_CLIENT_ID, subject = "opaque-sub-rs256"),
                )
                val pageRes = client.get("/account/delete")
                val form = extractWebDeleteForm(pageRes, pageRes.bodyAsText(), isLocalEnvironment = false)
                assertMobileAudienceRejected(client, form, harness.store)
                assertCookieAndNonceRejections(client, form, harness.store)
                val validWebToken = assertValidWebDeleteAndCleanup(client, form, created.accountId, harness.store)
                assertLogsFreeOfSecrets(appender.list, form.csrfToken, form.cookieValue.split('.')[1], validWebToken)
            } finally {
                rootLogger.detachAppender(appender)
                appender.stop()
            }
        }

    private suspend fun assertMobileAudienceRejected(
        httpClient: HttpClient,
        form: WebDeleteFormValues,
        store: InMemoryAccountStore,
    ) {
        val mobileTokenWithNonce =
            signGoogleToken(TEST_MOBILE_CLIENT_ID, "opaque-sub-rs256", form.oidcNonceHash)
        val mobileRejected =
            postWebDelete(httpClient, form.cookieName, form.cookieValue, form.csrfToken, mobileTokenWithNonce)
        assertThat(mobileRejected.status).isEqualTo(HttpStatusCode.Unauthorized)
        assertThat(mobileRejected.headers[HttpHeaders.SetCookie]).contains("Max-Age=0")
        assertThat(mobileRejected.bodyAsText()).doesNotContain(mobileTokenWithNonce)
        assertThat(store.accounts).hasSize(1)
    }

    private suspend fun assertValidWebDeleteAndCleanup(
        httpClient: HttpClient,
        form: WebDeleteFormValues,
        accountId: String,
        store: InMemoryAccountStore,
    ): String {
        val rawNonce = form.cookieValue.split('.')[1]
        val validWebToken = signGoogleToken(TEST_WEB_CLIENT_ID, "opaque-sub-rs256", form.oidcNonceHash)
        val deleted =
            postWebDelete(httpClient, form.cookieName, form.cookieValue, form.csrfToken, validWebToken, "203.0.113.55")
        assertThat(deleted.status).isEqualTo(HttpStatusCode.OK)
        assertThat(deleted.headers["X-Frame-Options"]).isEqualTo("DENY")
        assertThat(deleted.headers[HttpHeaders.SetCookie]).contains("Max-Age=0")
        val deletedHtml = deleted.bodyAsText()
        assertThat(deletedHtml).contains("Cloud account deleted")
        assertThat(deletedHtml).doesNotContain(accountId)
        assertThat(deletedHtml).doesNotContain("opaque-sub-rs256")
        assertThat(deletedHtml).doesNotContain(validWebToken)
        assertThat(deletedHtml).doesNotContain(form.csrfToken)
        assertThat(deletedHtml).doesNotContain(rawNonce)
        assertThat(deletedHtml).doesNotContain(form.oidcNonceHash)
        assertThat(store.accounts).isEmpty()
        assertThat(store.identities).isEmpty()

        val notFound = postWebDelete(httpClient, form.cookieName, form.cookieValue, form.csrfToken, validWebToken)
        assertThat(notFound.status).isEqualTo(HttpStatusCode.NotFound)
        assertThat(notFound.bodyAsText()).contains("No linked account found")
        return validWebToken
    }

    private suspend fun assertCookieAndNonceRejections(
        httpClient: HttpClient,
        form: WebDeleteFormValues,
        store: InMemoryAccountStore,
    ) {
        val validWebToken = signGoogleToken(TEST_WEB_CLIENT_ID, "opaque-sub-rs256", form.oidcNonceHash)

        val parts = form.cookieValue.split('.')
        val tamperedSig = if (parts[2].startsWith("A")) "B${parts[2].drop(1)}" else "A${parts[2].drop(1)}"
        val tamperedCookie = "${parts[0]}.${parts[1]}.$tamperedSig"
        val tamperedRes = postWebDelete(httpClient, form.cookieName, tamperedCookie, form.csrfToken, validWebToken)
        assertThat(tamperedRes.status).isEqualTo(HttpStatusCode.Forbidden)
        assertThat(tamperedRes.headers[HttpHeaders.SetCookie]).contains("Max-Age=0")
        assertThat(store.accounts).hasSize(1)

        val tossedCookieRes =
            postWebDelete(httpClient, WEB_DELETE_CSRF_COOKIE, form.cookieValue, form.csrfToken, validWebToken)
        assertThat(tossedCookieRes.status).isEqualTo(HttpStatusCode.Forbidden)
        assertThat(tossedCookieRes.headers[HttpHeaders.SetCookie]).contains("Max-Age=0")

        val mismatchRes = postWebDelete(httpClient, form.cookieName, form.cookieValue, "wrong-token", validWebToken)
        assertThat(mismatchRes.status).isEqualTo(HttpStatusCode.Forbidden)
        assertThat(mismatchRes.headers[HttpHeaders.SetCookie]).contains("Max-Age=0")

        val badContentType =
            httpClient.post("/account/delete") {
                contentType(ContentType.Application.Json)
                setBody("{}")
            }
        assertThat(badContentType.status).isEqualTo(HttpStatusCode.BadRequest)
        assertThat(badContentType.headers[HttpHeaders.SetCookie]).contains("Max-Age=0")

        val missingNonceToken = signGoogleToken(TEST_WEB_CLIENT_ID, "opaque-sub-rs256", nonce = null)
        val missingNonceRes =
            postWebDelete(httpClient, form.cookieName, form.cookieValue, form.csrfToken, missingNonceToken)
        assertThat(missingNonceRes.status).isEqualTo(HttpStatusCode.Unauthorized)
        assertThat(missingNonceRes.headers[HttpHeaders.SetCookie]).contains("Max-Age=0")
        assertThat(missingNonceRes.bodyAsText()).contains("Verification failed")

        val wrongNonceToken = signGoogleToken(TEST_WEB_CLIENT_ID, "opaque-sub-rs256", nonce = "c".repeat(64))
        val wrongNonceRes =
            postWebDelete(httpClient, form.cookieName, form.cookieValue, form.csrfToken, wrongNonceToken)
        assertThat(wrongNonceRes.status).isEqualTo(HttpStatusCode.Unauthorized)
        assertThat(wrongNonceRes.headers[HttpHeaders.SetCookie]).contains("Max-Age=0")
        assertThat(store.accounts).hasSize(1)
    }

    private fun assertLogsFreeOfSecrets(
        events: List<ILoggingEvent>,
        csrfToken: String,
        rawNonce: String,
        idToken: String,
    ) {
        for (event in events) {
            assertThat(event.formattedMessage).doesNotContain(idToken)
            assertThat(event.formattedMessage).doesNotContain("opaque-sub-rs256")
            assertThat(event.formattedMessage).doesNotContain(csrfToken)
            assertThat(event.formattedMessage).doesNotContain(rawNonce)
            assertThat(event.formattedMessage).doesNotContain("203.0.113.55")
        }
    }

    @Test
    fun `POST account delete handles provider unavailable, rate limit, HMAC helpers, and HTML escaping`() =
        testApplication {
            val tightLimiters =
                AccountRateLimiters(
                    accountCreate = RollingWindowRateLimiter(10, 60.seconds, nowProvider = { LIFECYCLE_FIXED_NOW }),
                    tokenRefresh = RollingWindowRateLimiter(10, 60.seconds, nowProvider = { LIFECYCLE_FIXED_NOW }),
                    deviceRevoke = RollingWindowRateLimiter(10, 60.seconds, nowProvider = { LIFECYCLE_FIXED_NOW }),
                    webAccountDelete = RollingWindowRateLimiter(1, 60.seconds, nowProvider = { LIFECYCLE_FIXED_NOW }),
                )
            val unavailable =
                buildLifecycleHarness(
                    webVerifier = FakeGoogleVerifier(throwUnavailable = true),
                    rateLimiters = tightLimiters,
                )
            application { module(unavailable.deps) }

            val csrf = "a".repeat(43)
            val rawNonce = "b".repeat(43)
            val signed = signCsrfCookie(unavailable.csrfKey, csrf, rawNonce)

            val first =
                postWebDelete(client, WEB_DELETE_CSRF_HOST_COOKIE, signed, csrf, "any-token", "198.51.100.12")
            assertThat(first.status).isEqualTo(HttpStatusCode.ServiceUnavailable)
            assertThat(first.headers[HttpHeaders.SetCookie]).contains("Max-Age=0")

            val rateLimited =
                postWebDelete(client, WEB_DELETE_CSRF_HOST_COOKIE, signed, csrf, "any-token", "198.51.100.12")
            assertThat(rateLimited.status).isEqualTo(HttpStatusCode.TooManyRequests)
            assertThat(rateLimited.headers[HttpHeaders.RetryAfter]).isEqualTo("60")
            assertThat(rateLimited.headers[HttpHeaders.SetCookie]).contains("Max-Age=0")
            assertThat(rateLimited.bodyAsText()).contains("Too many requests")

            assertCsrfHelperEdgeCases(unavailable.csrfKey, csrf, rawNonce, signed)
            assertThat(escapeHtml("<script>\"'&")).isEqualTo("&lt;script&gt;&quot;&#39;&amp;")
        }

    private fun assertCsrfHelperEdgeCases(
        csrfKey: ByteArray,
        csrf: String,
        rawNonce: String,
        signed: String,
    ) {
        val otherKey = deriveWebDeleteCsrfKey(SecretValue("different-pepper-with-more-than-thirty-two-bytes-xyz"))
        val verified = verifyCsrfCookieAndForm(signed, csrf, csrfKey)
        assertThat(verified).isNotNull()
        assertThat(verified.toString()).doesNotContain(csrf)
        assertThat(verified.toString()).doesNotContain(rawNonce)
        assertThat(verified.toString()).contains("[REDACTED]")
        assertThat(verifyCsrfCookieAndForm(null, csrf, csrfKey)).isNull()
        assertThat(verifyCsrfCookieAndForm(signed, null, csrfKey)).isNull()
        assertThat(verifyCsrfCookieAndForm("bad.format", csrf, csrfKey)).isNull()
        assertThat(verifyCsrfCookieAndForm("x.y.z", csrf, csrfKey)).isNull()
        assertThat(verifyCsrfCookieAndForm(signed, csrf, otherKey)).isNull()
        assertThat(verifyCsrfCookieAndForm(signed, "c".repeat(43), csrfKey)).isNull()
    }

    @Test
    fun `POST account delete returns 503 when accountLifecycleService is null`() =
        testApplication {
            val harness = buildLifecycleHarness(includeLifecycleService = false)
            application { module(harness.deps) }

            val csrf = "a".repeat(43)
            val signed = signCsrfCookie(harness.csrfKey, csrf, "b".repeat(43))
            val res = postWebDelete(client, WEB_DELETE_CSRF_HOST_COOKIE, signed, csrf, "valid-google-token")
            assertThat(res.status).isEqualTo(HttpStatusCode.ServiceUnavailable)
            assertThat(res.headers[HttpHeaders.SetCookie]).contains("Max-Age=0")
        }

    private fun signGoogleToken(
        audience: String,
        subject: String,
        nonce: String? = null,
    ): String {
        val builder =
            JWTClaimsSet
                .Builder()
                .issuer("https://accounts.google.com")
                .audience(audience)
                .subject(subject)
                .issueTime(Date((LIFECYCLE_FIXED_NOW - 1.minutes).toEpochMilliseconds()))
                .expirationTime(Date((LIFECYCLE_FIXED_NOW + 10.minutes).toEpochMilliseconds()))
        nonce?.let { builder.claim("nonce", it) }
        return SignedJWT(
            JWSHeader.Builder(JWSAlgorithm.RS256).keyID(testRsaKey.keyID).build(),
            builder.build(),
        ).apply { sign(RSASSASigner(testRsaKey)) }
            .serialize()
    }

    private fun extractWebDeleteForm(
        response: HttpResponse,
        html: String,
        isLocalEnvironment: Boolean,
    ): WebDeleteFormValues {
        val cookieName = webDeleteCsrfCookieName(isLocalEnvironment)
        val setCookie = checkNotNull(response.headers[HttpHeaders.SetCookie])
        val cookieValue = setCookie.substringAfter("$cookieName=").substringBefore(";")
        val csrfToken =
            Regex("""name="$WEB_DELETE_CSRF_FIELD"\s+value="([^"]+)"""")
                .find(html)
                ?.groupValues
                ?.get(1)
                .orEmpty()
        val oidcNonceHash =
            Regex("""data-nonce="([^"]+)"""")
                .find(html)
                ?.groupValues
                ?.get(1)
                .orEmpty()
        return WebDeleteFormValues(cookieName, cookieValue, csrfToken, oidcNonceHash)
    }

    private suspend fun postWebDelete(
        httpClient: HttpClient,
        cookieName: String,
        cookieValue: String,
        formCsrf: String,
        idToken: String,
        forwardedFor: String? = null,
    ): HttpResponse =
        httpClient.post("/account/delete") {
            header(HttpHeaders.Cookie, "$cookieName=$cookieValue")
            forwardedFor?.let { header(HttpHeaders.XForwardedFor, it) }
            contentType(ContentType.Application.FormUrlEncoded)
            setBody(
                Parameters
                    .build {
                        append(WEB_DELETE_CSRF_FIELD, formCsrf)
                        append(WEB_DELETE_PROVIDER_FIELD, "google")
                        append(WEB_DELETE_ID_TOKEN_FIELD, idToken)
                    }.formUrlEncode(),
            )
        }
}
