package com.mandrecode.tempo.backend.features.accounts

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.db.PostgresDatabaseClient
import com.mandrecode.tempo.backend.core.db.PostgresTestHarness
import com.mandrecode.tempo.backend.features.accounts.auth.AccountAuthService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLifecycleHooks
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLifecycleService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLifecycleStores
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLinkingService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLinkingStores
import com.mandrecode.tempo.backend.features.accounts.auth.GoogleIdTokenVerifier
import com.mandrecode.tempo.backend.features.accounts.auth.TokenService
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresAccountRepository
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresDeviceRepository
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresLinkedIdentityRepository
import com.mandrecode.tempo.backend.features.accounts.data.table.DevicesTable
import com.mandrecode.tempo.backend.features.accounts.domain.AccountDeletionParticipant
import com.mandrecode.tempo.backend.features.accounts.domain.AccountExportContributor
import com.mandrecode.tempo.backend.features.accounts.domain.model.IdentityProvider
import com.mandrecode.tempo.backend.features.accounts.dto.AccountExportResponse
import com.mandrecode.tempo.backend.features.accounts.dto.AccountLinkRequest
import com.mandrecode.tempo.backend.features.accounts.dto.AuthTokensResponse
import com.mandrecode.tempo.backend.features.accounts.dto.RefreshTokenRequest
import com.mandrecode.tempo.backend.features.accounts.routes.WEB_DELETE_CSRF_FIELD
import com.mandrecode.tempo.backend.features.accounts.routes.WEB_DELETE_CSRF_HOST_COOKIE
import com.mandrecode.tempo.backend.features.accounts.routes.WEB_DELETE_ID_TOKEN_FIELD
import com.mandrecode.tempo.backend.features.accounts.routes.WEB_DELETE_PROVIDER_FIELD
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
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.statements.StatementType
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.util.Date
import java.util.UUID
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@Tag("integration")
@Testcontainers
class AccountLifecycleIntegrationTest {
    @Container
    private val postgres: PostgreSQLContainer = PostgresTestHarness.createContainer()

    private lateinit var client: PostgresDatabaseClient
    private lateinit var writerClient: PostgresDatabaseClient
    private lateinit var accountRepo: PostgresAccountRepository
    private lateinit var deviceRepo: PostgresDeviceRepository
    private lateinit var linkedIdentityRepo: PostgresLinkedIdentityRepository

    private val fixedNow = Instant.parse("2026-06-01T12:00:00Z")
    private val webClientId = "web-client.apps.googleusercontent.com"
    private val mobileClientId = "mobile-client.apps.googleusercontent.com"
    private val rsaKey: RSAKey = RSAKeyGenerator(2048).keyID("google-pg-test-1").generate()
    private val jwkSource = ImmutableJWKSet<SecurityContext>(JWKSet(rsaKey.toPublicJWK()))

    private data class WebForm(
        val cookieValue: String,
        val csrfToken: String,
        val oidcNonceHash: String,
    )

    @BeforeEach
    fun setUp() {
        PostgresTestHarness.provisionAndMigrate(postgres)
        client = PostgresTestHarness.createAppClient(postgres, maximumPoolSize = 1)
        writerClient = PostgresTestHarness.createAppClient(postgres, maximumPoolSize = 1)
        accountRepo = PostgresAccountRepository(client)
        deviceRepo = PostgresDeviceRepository(client)
        linkedIdentityRepo = PostgresLinkedIdentityRepository(client)
    }

    @AfterEach
    fun tearDown() {
        if (::client.isInitialized) {
            client.close()
        }
        if (::writerClient.isInitialized) {
            writerClient.close()
        }
    }

    @Test
    fun `export runs in one REPEATABLE READ READ ONLY snapshot tx with nosniff and hard-delete cascades`() =
        testApplication {
            var observedScopeAccountId: UUID? = null
            var observedIsolationLevel: String? = null
            var observedReadOnly: String? = null
            var observedDevicesInContributor = -1
            val writerDeviceRepo = PostgresDeviceRepository(writerClient)
            var injectedConcurrentDevice = false

            val participant = AccountDeletionParticipant { scope -> observedScopeAccountId = scope.accountId }
            val contributor =
                AccountExportContributor { scope, builder ->
                    if (!injectedConcurrentDevice) {
                        injectedConcurrentDevice = true
                        runBlocking {
                            writerDeviceRepo.register(scope.accountId, "concurrent-hash", UUID.randomUUID(), fixedNow)
                        }
                    }
                    observedIsolationLevel = queryShowValue(scope.transaction, "transaction_isolation")
                    observedReadOnly = queryShowValue(scope.transaction, "transaction_read_only")
                    observedDevicesInContributor = countDevicesInTx(scope.accountId)
                    builder.categories +=
                        buildJsonObject {
                            put("id", 1)
                            put("name", "Shared")
                            put("isDefault", false)
                        }
                }
            val deps =
                buildDependencies(deletionParticipants = listOf(participant), exportContributors = listOf(contributor))
            application { module(deps) }

            val created = createAccount(client, deps.json)
            val accountId = UUID.fromString(created.accountId)
            linkGoogle(client, deps.json, created.accessToken, signGoogleToken(mobileClientId, "opaque-sub-pg"))
            val exportRes =
                client.get("/v1/account/export") {
                    header(HttpHeaders.Authorization, "Bearer ${created.accessToken}")
                }
            assertExportResponse(
                exportRes,
                deps.json,
                observedIsolationLevel,
                observedReadOnly,
                observedDevicesInContributor,
            )
            assertThat(deviceRepo.listForAccount(accountId)).hasSize(2)
            assertDeleteCascades(client, deps.json, created, accountId)
            assertThat(observedScopeAccountId).isEqualTo(accountId)
        }

    private fun countDevicesInTx(accountId: UUID): Int =
        DevicesTable
            .selectAll()
            .where { DevicesTable.accountId eq accountId }
            .count()
            .toInt()

    private fun queryShowValue(
        tx: org.jetbrains.exposed.v1.jdbc.JdbcTransaction,
        setting: String,
    ): String? =
        tx.exec(
            stmt = "SHOW $setting",
            explicitStatementType = StatementType.SELECT,
        ) { rs ->
            if (rs.next()) rs.getString(1) else null
        }

    private suspend fun assertExportResponse(
        exportRes: HttpResponse,
        json: Json,
        observedIsolationLevel: String?,
        observedReadOnly: String?,
        observedDevicesInContributor: Int,
    ) {
        assertThat(exportRes.status).isEqualTo(HttpStatusCode.OK)
        assertThat(exportRes.headers["X-Content-Type-Options"]).isEqualTo("nosniff")
        assertThat(observedIsolationLevel).isEqualTo("repeatable read")
        assertThat(observedReadOnly).isEqualTo("on")
        // Concurrent insert committed during the export transaction is invisible to the snapshot.
        assertThat(observedDevicesInContributor).isEqualTo(1)
        val exportBody = exportRes.bodyAsText()
        assertThat(exportBody).doesNotContain("refreshToken")
        assertThat(exportBody).doesNotContain("opaque-sub-pg")
        val dto = json.decodeFromString<AccountExportResponse>(exportBody)
        assertThat(dto.account.linkedProviders).containsExactly("google")
        assertThat(dto.devices).hasSize(1)
        assertThat(dto.backup.categories).hasSize(1)
    }

    private suspend fun assertDeleteCascades(
        httpClient: HttpClient,
        json: Json,
        created: AuthTokensResponse,
        accountId: UUID,
    ) {
        val deleteRes =
            httpClient.delete("/v1/account") {
                header(HttpHeaders.Authorization, "Bearer ${created.accessToken}")
            }
        assertThat(deleteRes.status).isEqualTo(HttpStatusCode.NoContent)
        assertThat(accountRepo.findById(accountId)).isNull()
        assertThat(deviceRepo.listForAccount(accountId)).isEmpty()
        assertThat(
            linkedIdentityRepo.resolveAccountByLinkedIdentity(IdentityProvider.GOOGLE, "opaque-sub-pg"),
        ).isNull()

        val refreshRes =
            httpClient.post("/v1/auth/refresh") {
                contentType(ContentType.Application.Json)
                setBody(
                    json.encodeToString(
                        RefreshTokenRequest.serializer(),
                        RefreshTokenRequest(created.refreshToken),
                    ),
                )
            }
        assertThat(refreshRes.status).isEqualTo(HttpStatusCode.Unauthorized)
    }

    @Test
    fun `participant failure rolls back both participant SQL writes and account deletion atomically`() =
        runTest {
            val account = accountRepo.create(now = fixedNow)
            val originalDevice = deviceRepo.register(account.id, "hash-original", now = fixedNow)
            val sideEffectDeviceId = UUID.randomUUID()

            val failingParticipant =
                AccountDeletionParticipant { scope ->
                    DevicesTable.insert { row ->
                        row[id] = sideEffectDeviceId
                        row[accountId] = scope.accountId
                        row[refreshTokenHash] = "hash-side-effect"
                        row[lastSeenAt] = fixedNow
                        row[createdAt] = fixedNow
                        row[updatedAt] = fixedNow
                    }
                    error("Simulated participant failure")
                }

            val thrown =
                runCatching {
                    accountRepo.deleteWithCleanup(account.id) { scope ->
                        failingParticipant.onAccountDeleting(scope)
                    }
                }.exceptionOrNull()

            assertThat(thrown).isInstanceOf(IllegalStateException::class.java)
            assertThat(accountRepo.findById(account.id)).isNotNull()
            assertThat(deviceRepo.listForAccount(account.id).map { it.id })
                .containsExactly(originalDevice.id)
        }

    @Test
    fun `POST account delete enforces web-only audience, HMAC cookie, OIDC nonce, and __Host- cookie on Postgres 17`() =
        testApplication {
            val deps = buildDependencies(environment = "production")
            application { module(deps) }

            val created = createAccount(client, deps.json)
            val accountId = UUID.fromString(created.accountId)
            // Link using a mobile OAuth client ID (allowed by /v1/account/link, forbidden by /account/delete).
            linkGoogle(client, deps.json, created.accessToken, signGoogleToken(mobileClientId, "opaque-sub-pg"))

            // 1. Mobile audience token is rejected by POST /account/delete.
            val form1 = fetchWebForm(client)
            val mobileToken = signGoogleToken(mobileClientId, "opaque-sub-pg", nonce = form1.oidcNonceHash)
            val mobileRes = postWebDelete(client, form1.cookieValue, form1.csrfToken, mobileToken)
            assertThat(mobileRes.status).isEqualTo(HttpStatusCode.Unauthorized)
            assertThat(mobileRes.headers[HttpHeaders.SetCookie]).contains("Max-Age=0")
            assertThat(accountRepo.findById(accountId)).isNotNull()

            // 2. Tampered HMAC cookie is rejected with 403 and clears cookie.
            val form2 = fetchWebForm(client)
            val parts = form2.cookieValue.split('.')
            val badSig = if (parts[2].startsWith("A")) "B${parts[2].drop(1)}" else "A${parts[2].drop(1)}"
            val validWebForForm2 = signGoogleToken(webClientId, "opaque-sub-pg", nonce = form2.oidcNonceHash)
            val tamperedRes =
                postWebDelete(client, "${parts[0]}.${parts[1]}.$badSig", form2.csrfToken, validWebForForm2)
            assertThat(tamperedRes.status).isEqualTo(HttpStatusCode.Forbidden)
            assertThat(tamperedRes.headers[HttpHeaders.SetCookie]).contains("Max-Age=0")
            assertThat(accountRepo.findById(accountId)).isNotNull()

            // 3. Mismatched OIDC nonce is rejected with 401 and clears cookie.
            val form3 = fetchWebForm(client)
            val wrongNonceToken = signGoogleToken(webClientId, "opaque-sub-pg", nonce = "f".repeat(64))
            val wrongNonceRes = postWebDelete(client, form3.cookieValue, form3.csrfToken, wrongNonceToken)
            assertThat(wrongNonceRes.status).isEqualTo(HttpStatusCode.Unauthorized)
            assertThat(wrongNonceRes.headers[HttpHeaders.SetCookie]).contains("Max-Age=0")
            assertThat(accountRepo.findById(accountId)).isNotNull()

            // 4. Valid web client ID + valid HMAC + matching CSRF + matching OIDC nonce deletes cleanly.
            val form4 = fetchWebForm(client)
            val validWebToken = signGoogleToken(webClientId, "opaque-sub-pg", nonce = form4.oidcNonceHash)
            val deleteRes = postWebDelete(client, form4.cookieValue, form4.csrfToken, validWebToken)
            assertThat(deleteRes.status).isEqualTo(HttpStatusCode.OK)
            assertThat(deleteRes.headers["X-Frame-Options"]).isEqualTo("DENY")
            assertThat(deleteRes.headers[HttpHeaders.SetCookie]).contains("Max-Age=0")
            val html = deleteRes.bodyAsText()
            assertThat(html).contains("Cloud account deleted")
            assertThat(html).doesNotContain(created.accountId)
            assertThat(html).doesNotContain("opaque-sub-pg")
            assertThat(html).doesNotContain(validWebToken)
            assertThat(html).doesNotContain(form4.csrfToken)

            assertThat(accountRepo.findById(accountId)).isNull()
            assertThat(
                linkedIdentityRepo.resolveAccountByLinkedIdentity(IdentityProvider.GOOGLE, "opaque-sub-pg"),
            ).isNull()
        }

    @Test
    fun `blank GOOGLE_WEB_CLIENT_ID omits cookie and returns 503 on Postgres 17`() =
        testApplication {
            val deps = buildDependencies(environment = "production", configuredWebClientId = "")
            application { module(deps) }

            val created = createAccount(client, deps.json)
            val accountId = UUID.fromString(created.accountId)
            linkGoogle(client, deps.json, created.accessToken, signGoogleToken(mobileClientId, "opaque-sub-pg"))

            val getRes = client.get("/account/delete")
            assertThat(getRes.status).isEqualTo(HttpStatusCode.OK)
            assertThat(getRes.headers[HttpHeaders.SetCookie]).isNull()
            assertThat(getRes.headers["X-Frame-Options"]).isEqualTo("DENY")

            val postRes = postWebDelete(client, "any", "any", signGoogleToken(webClientId, "opaque-sub-pg"))
            assertThat(postRes.status).isEqualTo(HttpStatusCode.ServiceUnavailable)
            assertThat(accountRepo.findById(accountId)).isNotNull()
        }

    private fun buildDependencies(
        environment: String = "production",
        configuredWebClientId: String = webClientId,
        deletionParticipants: List<AccountDeletionParticipant> = emptyList(),
        exportContributors: List<AccountExportContributor> = emptyList(),
    ): AppDependencies {
        val env =
            mutableMapOf(
                AppConfig.ENV_TEMPO_ENV to environment,
                AppConfig.ENV_GOOGLE_OAUTH_CLIENT_IDS to mobileClientId,
                AppConfig.ENV_GOOGLE_WEB_CLIENT_ID to configuredWebClientId,
            )
        if (environment != "local") {
            env[AppConfig.ENV_DATABASE_URL] = "jdbc:postgresql://localhost:5432/tempo"
            env[AppConfig.ENV_AUTH_JWT_SECRET] = "test-jwt-secret-with-more-than-thirty-two-bytes-012345"
            env[AppConfig.ENV_AUTH_TOKEN_PEPPER] = "test-token-pepper-with-more-than-thirty-two-bytes-abcd"
        }
        val config = AppConfig.fromEnv(env)
        val tokenService = TokenService.fromConfig(config, clock = { fixedNow })
        val mobileAndWebVerifier =
            GoogleIdTokenVerifier(
                allowedClientIds = listOf(mobileClientId, configuredWebClientId).filter { it.isNotBlank() },
                jwkSource = jwkSource,
                clock = { fixedNow },
            )
        val webVerifiers =
            if (configuredWebClientId.isNotBlank()) {
                mapOf(
                    IdentityProvider.GOOGLE to
                        GoogleIdTokenVerifier(
                            allowedClientIds = listOf(configuredWebClientId),
                            jwkSource = jwkSource,
                            clock = { fixedNow },
                        ),
                )
            } else {
                emptyMap()
            }
        return AppDependencies.default(
            config = config,
            tokenService = tokenService,
            accountAuthService =
                AccountAuthService(
                    databaseClient = client,
                    accountRepository = accountRepo,
                    deviceRepository = deviceRepo,
                    tokenService = tokenService,
                    clock = { fixedNow },
                ),
            accountLinkingService =
                AccountLinkingService(
                    stores = AccountLinkingStores(client, accountRepo, deviceRepo, linkedIdentityRepo),
                    tokenService = tokenService,
                    verifiers = mapOf(IdentityProvider.GOOGLE to mobileAndWebVerifier),
                ),
            accountLifecycleService =
                AccountLifecycleService(
                    stores = AccountLifecycleStores(client, accountRepo, deviceRepo, linkedIdentityRepo),
                    webVerifiers = webVerifiers,
                    hooks = AccountLifecycleHooks(deletionParticipants, exportContributors),
                    clock = { fixedNow },
                ),
        )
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
                .issueTime(Date((fixedNow - 1.minutes).toEpochMilliseconds()))
                .expirationTime(Date((fixedNow + 10.minutes).toEpochMilliseconds()))
        nonce?.let { builder.claim("nonce", it) }
        return SignedJWT(
            JWSHeader.Builder(JWSAlgorithm.RS256).keyID(rsaKey.keyID).build(),
            builder.build(),
        ).apply { sign(RSASSASigner(rsaKey)) }
            .serialize()
    }

    private suspend fun fetchWebForm(httpClient: HttpClient): WebForm {
        val res = httpClient.get("/account/delete")
        assertThat(res.status).isEqualTo(HttpStatusCode.OK)
        assertThat(res.headers["X-Frame-Options"]).isEqualTo("DENY")
        val setCookie = checkNotNull(res.headers[HttpHeaders.SetCookie])
        assertThat(setCookie).startsWith("$WEB_DELETE_CSRF_HOST_COOKIE=")
        assertThat(setCookie).contains("Path=/")
        assertThat(setCookie).contains("Secure")
        assertThat(setCookie).contains("HttpOnly")
        assertThat(setCookie).contains("SameSite=Strict")
        val cookieValue = setCookie.substringAfter("$WEB_DELETE_CSRF_HOST_COOKIE=").substringBefore(";")
        val html = res.bodyAsText()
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
        return WebForm(cookieValue, csrfToken, oidcNonceHash)
    }

    private suspend fun postWebDelete(
        httpClient: HttpClient,
        cookieValue: String,
        formCsrf: String,
        idToken: String,
    ): HttpResponse =
        httpClient.post("/account/delete") {
            header(HttpHeaders.Cookie, "$WEB_DELETE_CSRF_HOST_COOKIE=$cookieValue")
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
}
