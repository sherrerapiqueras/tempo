package com.mandrecode.tempo.backend.features.accounts.routes

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.core.db.DatabaseClient
import com.mandrecode.tempo.backend.core.db.DatabaseHealthCheck
import com.mandrecode.tempo.backend.core.db.SystemTransactionScope
import com.mandrecode.tempo.backend.core.http.AccountRateLimiters
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.ProblemDetails
import com.mandrecode.tempo.backend.core.http.RollingWindowRateLimiter
import com.mandrecode.tempo.backend.core.http.ServiceUnavailableException
import com.mandrecode.tempo.backend.core.http.UnauthorizedException
import com.mandrecode.tempo.backend.features.accounts.auth.AccountAuthService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLifecycleHooks
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLifecycleService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLinkingService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLinkingStores
import com.mandrecode.tempo.backend.features.accounts.auth.OidcTokenVerifier
import com.mandrecode.tempo.backend.features.accounts.auth.TokenService
import com.mandrecode.tempo.backend.features.accounts.auth.VerifiedOidcIdentity
import com.mandrecode.tempo.backend.features.accounts.domain.AccountDeletionParticipant
import com.mandrecode.tempo.backend.features.accounts.domain.AccountExportContributor
import com.mandrecode.tempo.backend.features.accounts.domain.model.Account
import com.mandrecode.tempo.backend.features.accounts.domain.model.Device
import com.mandrecode.tempo.backend.features.accounts.domain.model.IdentityProvider
import com.mandrecode.tempo.backend.features.accounts.domain.model.LinkedIdentity
import com.mandrecode.tempo.backend.features.accounts.domain.repository.AccountRepository
import com.mandrecode.tempo.backend.features.accounts.domain.repository.CreatedAccountWithDevice
import com.mandrecode.tempo.backend.features.accounts.domain.repository.DeviceRepository
import com.mandrecode.tempo.backend.features.accounts.domain.repository.LinkedIdentityRepository
import com.mandrecode.tempo.backend.features.accounts.domain.repository.RefreshRotationCommand
import com.mandrecode.tempo.backend.features.accounts.domain.repository.RefreshRotationResult
import com.mandrecode.tempo.backend.features.accounts.dto.AccountExportResponse
import com.mandrecode.tempo.backend.features.accounts.dto.AccountLinkRequest
import com.mandrecode.tempo.backend.features.accounts.dto.AuthTokensResponse
import com.mandrecode.tempo.backend.features.accounts.dto.RefreshTokenRequest
import com.mandrecode.tempo.backend.module
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.util.UUID
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class AccountLifecycleRoutesTest {
    private val fixedNow = Instant.parse("2026-06-01T12:30:45Z")

    private class InMemoryAccountStore :
        AccountRepository,
        DeviceRepository,
        LinkedIdentityRepository {
        val accounts = mutableMapOf<UUID, Account>()
        val devices = mutableMapOf<UUID, Device>()
        val identities = mutableListOf<LinkedIdentity>()

        override suspend fun create(
            id: UUID,
            now: Instant,
        ): Account = Account(id = id, createdAt = now, updatedAt = now).also { accounts[id] = it }

        override suspend fun createWithInitialDevice(
            accountId: UUID,
            deviceId: UUID,
            refreshTokenHash: String,
            now: Instant,
        ): CreatedAccountWithDevice =
            CreatedAccountWithDevice(
                account = create(accountId, now),
                device = register(accountId, refreshTokenHash, deviceId, now),
            )

        override suspend fun findById(accountId: UUID): Account? = accounts[accountId]

        override suspend fun delete(accountId: UUID): Boolean = deleteWithCleanup(accountId) {}

        override suspend fun deleteWithCleanup(
            accountId: UUID,
            cleanup: (AccountTransactionScope) -> Unit,
        ): Boolean {
            if (!accounts.containsKey(accountId)) {
                return false
            }
            cleanup(mockk(relaxed = true))
            devices.entries.removeIf { it.value.accountId == accountId }
            identities.removeAll { it.accountId == accountId }
            accounts.remove(accountId)
            return true
        }

        override suspend fun register(
            accountId: UUID,
            refreshTokenHash: String,
            deviceId: UUID,
            now: Instant,
        ): Device =
            Device(
                id = deviceId,
                accountId = accountId,
                refreshTokenHash = refreshTokenHash,
                lastSeenAt = now,
                createdAt = now,
                updatedAt = now,
            ).also { devices[deviceId] = it }

        override suspend fun findById(
            accountId: UUID,
            deviceId: UUID,
        ): Device? = devices[deviceId]?.takeIf { it.accountId == accountId }

        override fun findById(
            scope: AccountTransactionScope,
            deviceId: UUID,
        ): Device? = devices[deviceId]?.takeIf { it.accountId == scope.accountId }

        override suspend fun listForAccount(accountId: UUID): List<Device> =
            devices.values.filter { it.accountId == accountId }.sortedBy { it.createdAt }

        override suspend fun updateRefreshTokenAndLastSeen(
            accountId: UUID,
            deviceId: UUID,
            refreshTokenHash: String,
            lastSeenAt: Instant,
            clearPreviousToken: Boolean,
        ): Device? = findById(accountId, deviceId)

        override fun updateRefreshTokenAndLastSeen(
            scope: AccountTransactionScope,
            deviceId: UUID,
            refreshTokenHash: String,
            lastSeenAt: Instant,
            clearPreviousToken: Boolean,
        ): Device? = findById(scope, deviceId)

        override suspend fun rotateRefreshToken(command: RefreshRotationCommand): RefreshRotationResult =
            RefreshRotationResult.NotFoundOrMismatch

        override suspend fun delete(
            accountId: UUID,
            deviceId: UUID,
        ): Boolean = devices.remove(deviceId)?.accountId == accountId

        override suspend fun link(
            accountId: UUID,
            provider: IdentityProvider,
            providerSubject: String,
            id: UUID,
            now: Instant,
        ): LinkedIdentity = LinkedIdentity(id, accountId, provider, providerSubject, now).also { identities += it }

        override fun link(
            scope: AccountTransactionScope,
            provider: IdentityProvider,
            providerSubject: String,
            id: UUID,
            now: Instant,
        ): LinkedIdentity = LinkedIdentity(id, scope.accountId, provider, providerSubject, now).also { identities += it }

        override suspend fun listProvidersForAccount(accountId: UUID): List<IdentityProvider> =
            identities.filter { it.accountId == accountId }.map { it.provider }.sortedBy { it.wireName }

        override fun listProvidersForAccount(scope: AccountTransactionScope): List<IdentityProvider> =
            identities.filter { it.accountId == scope.accountId }.map { it.provider }.sortedBy { it.wireName }

        override suspend fun resolveAccountByLinkedIdentity(
            provider: IdentityProvider,
            providerSubject: String,
        ): UUID? =
            identities
                .firstOrNull { it.provider == provider && it.providerSubject == providerSubject }
                ?.accountId

        override suspend fun mergeAccountCore(
            sourceAccountId: UUID,
            targetAccountId: UUID,
            callerDeviceId: UUID,
        ) = Unit

        override fun mergeAccountCore(
            scope: AccountTransactionScope,
            targetAccountId: UUID,
            callerDeviceId: UUID,
        ) = Unit
    }

    private class NoOpDatabaseClient : DatabaseClient {
        override suspend fun <T> inAccountTransaction(
            accountId: UUID,
            block: AccountTransactionScope.() -> T,
        ): T = AccountTransactionScope(accountId, mockk<JdbcTransaction>(relaxed = true)).block()

        override suspend fun <T> inSystemTransaction(block: SystemTransactionScope.() -> T): T =
            SystemTransactionScope(mockk<JdbcTransaction>(relaxed = true)).block()

        override suspend fun isHealthy(): Boolean = true

        override fun close() = Unit
    }

    private class FakeGoogleVerifier(
        private val subjectsByToken: Map<String, String> = mapOf("valid-google-token" to "opaque-sub-42"),
        private val throwUnavailable: Boolean = false,
    ) : OidcTokenVerifier {
        override val provider: IdentityProvider = IdentityProvider.GOOGLE

        override suspend fun verify(
            idToken: String,
            expectedNonce: String?,
        ): VerifiedOidcIdentity {
            if (throwUnavailable) {
                throw ServiceUnavailableException("Google JWKS unavailable")
            }
            val subject = subjectsByToken[idToken] ?: throw UnauthorizedException("Invalid token")
            return VerifiedOidcIdentity(IdentityProvider.GOOGLE, subject)
        }
    }

    private data class TestHarness(
        val deps: AppDependencies,
        val store: InMemoryAccountStore,
    )

    private fun buildHarness(
        environment: String = "production",
        googleWebClientId: String = "web-client.apps.googleusercontent.com",
        rateLimiters: AccountRateLimiters = AccountRateLimiters.defaults(),
        deletionParticipants: List<AccountDeletionParticipant> = emptyList(),
        exportContributors: List<AccountExportContributor> = emptyList(),
        verifier: OidcTokenVerifier = FakeGoogleVerifier(),
        includeLifecycleService: Boolean = true,
    ): TestHarness {
        val env =
            mutableMapOf(
                AppConfig.ENV_TEMPO_ENV to environment,
                AppConfig.ENV_GOOGLE_WEB_CLIENT_ID to googleWebClientId,
            )
        if (environment != "local") {
            env[AppConfig.ENV_DATABASE_URL] = "jdbc:postgresql://localhost:5432/tempo"
            env[AppConfig.ENV_AUTH_JWT_SECRET] = "test-jwt-secret-with-more-than-thirty-two-bytes-012345"
            env[AppConfig.ENV_AUTH_TOKEN_PEPPER] = "test-token-pepper-with-more-than-thirty-two-bytes-abcd"
        }
        val config = AppConfig.fromEnv(env)
        val store = InMemoryAccountStore()
        val tokenService = TokenService.fromConfig(config, clock = { fixedNow })
        val verifiers = mapOf(IdentityProvider.GOOGLE to verifier)
        val authService = AccountAuthService(store, store, tokenService, clock = { fixedNow })
        val linkingService =
            AccountLinkingService(
                stores = AccountLinkingStores(NoOpDatabaseClient(), store, store, store),
                tokenService = tokenService,
                verifiers = verifiers,
            )
        val lifecycleService =
            if (includeLifecycleService) {
                AccountLifecycleService(
                    accountRepository = store,
                    deviceRepository = store,
                    linkedIdentityRepository = store,
                    verifiers = verifiers,
                    hooks = AccountLifecycleHooks(deletionParticipants, exportContributors),
                    clock = { fixedNow },
                )
            } else {
                null
            }
        val deps =
            AppDependencies.default(
                config = config,
                tokenService = tokenService,
                rateLimiters = rateLimiters,
                accountAuthService = authService,
                accountLinkingService = linkingService,
                accountLifecycleService = lifecycleService,
            )
        return TestHarness(deps, store)
    }

    @Test
    fun `GET export returns BACKUP_FORMAT v2 envelope without secrets, invokes contributors, and checks revocation`() =
        testApplication {
            var contributedAccount: UUID? = null
            val contributor =
                AccountExportContributor { accountId, builder ->
                    contributedAccount = accountId
                    builder.categories +=
                        buildJsonObject {
                            put("id", 10)
                            put("name", "Shared Groceries")
                            put("isDefault", false)
                            put("uid", "11111111-1111-4111-8111-111111111111")
                        }
                    builder.tasks +=
                        buildJsonObject {
                            put("id", 20)
                            put("title", "Milk")
                            put("categoryId", 10)
                        }
                }
            val harness = buildHarness(exportContributors = listOf(contributor))
            application { module(harness.deps) }

            assertThat(client.get("/v1/account/export").status).isEqualTo(HttpStatusCode.Unauthorized)

            val created = createAccount(client, harness.deps.json)
            linkGoogle(client, harness.deps.json, created.accessToken, "valid-google-token")

            val exportRes =
                client.get("/v1/account/export") {
                    header(HttpHeaders.Authorization, "Bearer ${created.accessToken}")
                }
            assertThat(exportRes.status).isEqualTo(HttpStatusCode.OK)
            assertThat(exportRes.headers[HttpHeaders.ContentDisposition])
                .isEqualTo("attachment; filename=\"tempo-cloud-export.json\"")
            assertThat(exportRes.headers[HttpHeaders.CacheControl]).isEqualTo("no-store")

            val rawJson = exportRes.bodyAsText()
            assertThat(rawJson).doesNotContain("refreshToken")
            assertThat(rawJson).doesNotContain("refresh_token_hash")
            assertThat(rawJson).doesNotContain("opaque-sub-42")
            assertThat(rawJson).doesNotContain("isCurrent")
            assertThat(rawJson).contains("\"settings\":null")

            val rootObj =
                harness.deps.json
                    .parseToJsonElement(rawJson)
                    .jsonObject
            assertThat(rootObj["backup"]?.jsonObject?.get("settings")).isEqualTo(JsonNull)

            val dto = harness.deps.json.decodeFromString<AccountExportResponse>(rawJson)
            assertThat(contributedAccount).isEqualTo(UUID.fromString(created.accountId))
            assertExportEnvelope(dto, created)

            // Revoked device cannot export.
            harness.store.devices.remove(UUID.fromString(created.deviceId))
            val revokedRes =
                client.get("/v1/account/export") {
                    header(HttpHeaders.Authorization, "Bearer ${created.accessToken}")
                }
            assertThat(revokedRes.status).isEqualTo(HttpStatusCode.Unauthorized)
        }

    private fun assertExportEnvelope(
        dto: AccountExportResponse,
        created: AuthTokensResponse,
    ) {
        assertThat(dto.exportVersion).isEqualTo(1)
        assertThat(dto.exportedAt).isEqualTo("2026-06-01T12:30:45Z")
        assertThat(dto.account.accountId).isEqualTo(created.accountId)
        assertThat(dto.account.linkedProviders).containsExactly("google")
        assertThat(dto.devices).hasSize(1)
        assertThat(dto.devices.single().id).isEqualTo(created.deviceId)
        assertThat(dto.backup.schemaVersion).isEqualTo(2)
        assertThat(dto.backup.appVersion).isEqualTo("backend")
        assertThat(dto.backup.exportedAt).isEqualTo("2026-06-01T12:30:45")
        assertThat(dto.backup.categories).hasSize(1)
        assertThat(dto.backup.tasks).hasSize(1)
        assertThat(dto.backup.taskSections).isEmpty()
        assertThat(dto.backup.habits).isEmpty()
        assertThat(dto.backup.habitChains).isEmpty()
        assertThat(dto.backup.habitChainMembers).isEmpty()
        assertThat(dto.backup.focusSessions).isEmpty()
    }

    @Test
    fun `DELETE account invokes participants, cascades records, and rejects revoked callers`() =
        testApplication {
            var participantInvoked = false
            val participant = AccountDeletionParticipant { participantInvoked = true }
            val harness = buildHarness(deletionParticipants = listOf(participant))
            application { module(harness.deps) }

            val created = createAccount(client, harness.deps.json)
            linkGoogle(client, harness.deps.json, created.accessToken, "valid-google-token")

            val deleteRes =
                client.delete("/v1/account") {
                    header(HttpHeaders.Authorization, "Bearer ${created.accessToken}")
                }
            assertThat(deleteRes.status).isEqualTo(HttpStatusCode.NoContent)
            assertThat(participantInvoked).isTrue()
            assertThat(harness.store.accounts).isEmpty()
            assertThat(harness.store.devices).isEmpty()
            assertThat(harness.store.identities).isEmpty()

            // Subsequent calls with previous JWT and refresh token fail with 401.
            val afterJwt =
                client.get("/v1/account") {
                    header(HttpHeaders.Authorization, "Bearer ${created.accessToken}")
                }
            assertThat(afterJwt.status).isEqualTo(HttpStatusCode.Unauthorized)
            val afterRefresh =
                client.post("/v1/auth/refresh") {
                    contentType(ContentType.Application.Json)
                    setBody(
                        harness.deps.json.encodeToString(
                            RefreshTokenRequest.serializer(),
                            RefreshTokenRequest(created.refreshToken),
                        ),
                    )
                }
            assertThat(afterRefresh.status).isEqualTo(HttpStatusCode.Unauthorized)
        }

    @Test
    fun `export and delete enforce per-account rate limiting and handle unconfigured service`() =
        testApplication {
            val tightLimiters =
                AccountRateLimiters(
                    accountCreate = RollingWindowRateLimiter(10, 60.seconds, nowProvider = { fixedNow }),
                    tokenRefresh = RollingWindowRateLimiter(10, 60.seconds, nowProvider = { fixedNow }),
                    deviceRevoke = RollingWindowRateLimiter(10, 60.seconds, nowProvider = { fixedNow }),
                    accountExport = RollingWindowRateLimiter(1, 60.seconds, nowProvider = { fixedNow }),
                    accountDelete = RollingWindowRateLimiter(1, 60.seconds, nowProvider = { fixedNow }),
                    webAccountDelete = RollingWindowRateLimiter(1, 60.seconds, nowProvider = { fixedNow }),
                )
            val harness = buildHarness(rateLimiters = tightLimiters)
            application { module(harness.deps) }

            val created = createAccount(client, harness.deps.json)
            assertThat(
                client
                    .get("/v1/account/export") {
                        header(HttpHeaders.Authorization, "Bearer ${created.accessToken}")
                    }.status,
            ).isEqualTo(HttpStatusCode.OK)
            val limitedExport =
                client.get("/v1/account/export") {
                    header(HttpHeaders.Authorization, "Bearer ${created.accessToken}")
                }
            assertThat(limitedExport.status).isEqualTo(HttpStatusCode.TooManyRequests)
            assertThat(limitedExport.headers[HttpHeaders.RetryAfter]).isEqualTo("60")
            assertThat(
                harness.deps.json
                    .decodeFromString<ProblemDetails>(limitedExport.bodyAsText())
                    .code,
            ).isEqualTo(ErrorCode.RATE_LIMITED)

            assertThat(
                client
                    .delete("/v1/account") {
                        header(HttpHeaders.Authorization, "Bearer ${created.accessToken}")
                    }.status,
            ).isEqualTo(HttpStatusCode.NoContent)
            val limitedDelete =
                client.delete("/v1/account") {
                    header(HttpHeaders.Authorization, "Bearer ${created.accessToken}")
                }
            assertThat(limitedDelete.status).isEqualTo(HttpStatusCode.TooManyRequests)
            assertThat(limitedDelete.headers[HttpHeaders.RetryAfter]).isEqualTo("60")

            val dbClient = mockk<DatabaseClient>(relaxed = true)
            val wired =
                AppDependencies.withDatabase(
                    config =
                        AppConfig.fromEnv(
                            mapOf(
                                AppConfig.ENV_TEMPO_ENV to "local",
                                AppConfig.ENV_GOOGLE_WEB_CLIENT_ID to "web-only.apps.googleusercontent.com",
                            ),
                        ),
                    databaseClient = dbClient,
                    databaseHealthCheck = DatabaseHealthCheck(dbClient),
                )
            assertThat(wired.accountLifecycleService).isNotNull()
        }

    @Test
    fun `GET account delete sets strict CSP, CSRF cookie, disclosures, and handles unconfigured client id`() =
        testApplication {
            val harness = buildHarness(environment = "production", googleWebClientId = "web-id-123")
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
            assertThat(res.headers["X-Content-Type-Options"]).isEqualTo("nosniff")
            assertThat(res.headers["Referrer-Policy"]).isEqualTo("no-referrer")
            assertThat(res.headers[HttpHeaders.CacheControl]).isEqualTo("no-store")

            val setCookie = checkNotNull(res.headers[HttpHeaders.SetCookie])
            assertThat(setCookie).contains("$WEB_DELETE_CSRF_COOKIE=")
            assertThat(setCookie).contains("HttpOnly")
            assertThat(setCookie).contains("SameSite=Strict")
            assertThat(setCookie).contains("Secure")

            val html = res.bodyAsText()
            assertThat(html).contains("12 months")
            assertThat(html).contains("Settings &rarr; Cloud Account")
            assertThat(html).contains("data-client_id=\"web-id-123\"")
            assertThat(html).contains("name=\"$WEB_DELETE_CSRF_FIELD\"")
        }

    @Test
    fun `GET account delete disables Google button and tightens CSP when GOOGLE_WEB_CLIENT_ID is blank`() =
        testApplication {
            val harness = buildHarness(environment = "local", googleWebClientId = "")
            application { module(harness.deps) }

            val res = client.get("/account/delete")
            assertThat(res.status).isEqualTo(HttpStatusCode.OK)
            val csp = checkNotNull(res.headers["Content-Security-Policy"])
            assertThat(csp).doesNotContain("accounts.google.com")
            assertThat(csp).doesNotContain("script-src")
            assertThat(res.headers[HttpHeaders.SetCookie]).doesNotContain("Secure")
            val html = res.bodyAsText()
            assertThat(html).contains("Web sign-in deletion unavailable")
            assertThat(html).contains("12 months")
            assertThat(html).doesNotContain("g_id_signin")
        }

    @Test
    fun `POST account delete enforces CSRF, verifies token, deletes linked account with zero PII, and rate limits`() =
        testApplication {
            val harness = buildHarness(environment = "production")
            application { module(harness.deps) }

            val rootLogger = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
            val appender = ListAppender<ILoggingEvent>().apply { start() }
            rootLogger.addAppender(appender)
            try {
                val created = createAccount(client, harness.deps.json)
                linkGoogle(client, harness.deps.json, created.accessToken, "valid-google-token")

                val csrfToken = "csrf-secret-value-123"
                assertWebDeleteRejections(client, csrfToken, harness.store)

                // Valid CSRF + valid ID token -> 200 deleted, zero PII echoed, cookie cleared.
                val deleted =
                    postWebDelete(client, csrfToken, csrfToken, "valid-google-token", "203.0.113.55")
                assertThat(deleted.status).isEqualTo(HttpStatusCode.OK)
                assertThat(deleted.headers[HttpHeaders.SetCookie]).contains("Max-Age=0")
                val deletedHtml = deleted.bodyAsText()
                assertThat(deletedHtml).contains("Cloud account deleted")
                assertThat(deletedHtml).doesNotContain(created.accountId)
                assertThat(deletedHtml).doesNotContain("opaque-sub-42")
                assertThat(deletedHtml).doesNotContain("valid-google-token")
                assertThat(deletedHtml).doesNotContain(csrfToken)
                assertThat(harness.store.accounts).isEmpty()
                assertThat(harness.store.identities).isEmpty()

                val notFound = postWebDelete(client, csrfToken, csrfToken, "valid-google-token")
                assertThat(notFound.status).isEqualTo(HttpStatusCode.NotFound)
                assertThat(notFound.contentType()?.withoutParameters()).isEqualTo(ContentType.Text.Html)
                assertThat(notFound.bodyAsText()).contains("No linked account found")

                assertLogsFreeOfSecrets(appender.list, csrfToken)
            } finally {
                rootLogger.detachAppender(appender)
                appender.stop()
            }
        }

    private suspend fun assertWebDeleteRejections(
        httpClient: HttpClient,
        csrfToken: String,
        store: InMemoryAccountStore,
    ) {
        val mismatch = postWebDelete(httpClient, csrfToken, "wrong-token", "valid-google-token")
        assertThat(mismatch.status).isEqualTo(HttpStatusCode.Forbidden)
        assertThat(store.accounts).hasSize(1)

        val badContentType =
            httpClient.post("/account/delete") {
                contentType(ContentType.Application.Json)
                setBody("{}")
            }
        assertThat(badContentType.status).isEqualTo(HttpStatusCode.BadRequest)

        val badToken = postWebDelete(httpClient, csrfToken, csrfToken, "bad-google-token")
        assertThat(badToken.status).isEqualTo(HttpStatusCode.Unauthorized)
        assertThat(badToken.contentType()?.withoutParameters()).isEqualTo(ContentType.Text.Html)
        assertThat(badToken.bodyAsText()).contains("Verification failed")
        assertThat(badToken.bodyAsText()).doesNotContain("bad-google-token")
        assertThat(store.accounts).hasSize(1)
    }

    private fun assertLogsFreeOfSecrets(
        events: List<ILoggingEvent>,
        csrfToken: String,
    ) {
        for (event in events) {
            assertThat(event.formattedMessage).doesNotContain("valid-google-token")
            assertThat(event.formattedMessage).doesNotContain("opaque-sub-42")
            assertThat(event.formattedMessage).doesNotContain(csrfToken)
            assertThat(event.formattedMessage).doesNotContain("203.0.113.55")
        }
    }

    @Test
    fun `POST account delete handles provider unavailable, unconfigured service, rate limit, and HTML escaping`() =
        testApplication {
            val tightLimiters =
                AccountRateLimiters(
                    accountCreate = RollingWindowRateLimiter(10, 60.seconds, nowProvider = { fixedNow }),
                    tokenRefresh = RollingWindowRateLimiter(10, 60.seconds, nowProvider = { fixedNow }),
                    deviceRevoke = RollingWindowRateLimiter(10, 60.seconds, nowProvider = { fixedNow }),
                    webAccountDelete = RollingWindowRateLimiter(1, 60.seconds, nowProvider = { fixedNow }),
                )
            val unavailable =
                buildHarness(
                    verifier = FakeGoogleVerifier(throwUnavailable = true),
                    rateLimiters = tightLimiters,
                )
            application { module(unavailable.deps) }

            val first =
                postWebDelete(
                    httpClient = client,
                    cookieToken = "tok",
                    formCsrf = "tok",
                    idToken = "any-token",
                    forwardedFor = "198.51.100.12",
                )
            assertThat(first.status).isEqualTo(HttpStatusCode.ServiceUnavailable)

            val rateLimited =
                postWebDelete(
                    httpClient = client,
                    cookieToken = "tok",
                    formCsrf = "tok",
                    idToken = "any-token",
                    forwardedFor = "198.51.100.12",
                )
            assertThat(rateLimited.status).isEqualTo(HttpStatusCode.TooManyRequests)
            assertThat(rateLimited.headers[HttpHeaders.RetryAfter]).isEqualTo("60")
            assertThat(rateLimited.bodyAsText()).contains("Too many requests")

            assertThat(isValidCsrfToken(null, "a")).isFalse()
            assertThat(isValidCsrfToken("a", null)).isFalse()
            assertThat(isValidCsrfToken("abc", "abcd")).isFalse()
            assertThat(isValidCsrfToken("abc", "abc")).isTrue()
            assertThat(escapeHtml("<script>\"'&")).isEqualTo("&lt;script&gt;&quot;&#39;&amp;")
        }

    @Test
    fun `POST account delete returns 503 when accountLifecycleService is null`() =
        testApplication {
            val harness = buildHarness(includeLifecycleService = false)
            application { module(harness.deps) }

            val res = postWebDelete(client, "tok", "tok", "valid-google-token")
            assertThat(res.status).isEqualTo(HttpStatusCode.ServiceUnavailable)
        }

    private suspend fun createAccount(
        httpClient: HttpClient,
        json: Json,
    ): AuthTokensResponse = json.decodeFromString(httpClient.post("/v1/accounts").bodyAsText())

    private suspend fun linkGoogle(
        httpClient: HttpClient,
        json: Json,
        accessToken: String,
        idToken: String,
    ) {
        val res =
            httpClient.post("/v1/account/link") {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(AccountLinkRequest.serializer(), AccountLinkRequest("google", idToken)))
            }
        assertThat(res.status).isEqualTo(HttpStatusCode.OK)
    }

    private suspend fun postWebDelete(
        httpClient: HttpClient,
        cookieToken: String,
        formCsrf: String,
        idToken: String,
        forwardedFor: String? = null,
    ): HttpResponse =
        httpClient.post("/account/delete") {
            header(HttpHeaders.Cookie, "$WEB_DELETE_CSRF_COOKIE=$cookieToken")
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
