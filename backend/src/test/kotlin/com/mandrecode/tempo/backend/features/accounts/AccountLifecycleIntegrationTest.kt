package com.mandrecode.tempo.backend.features.accounts

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.db.PostgresDatabaseClient
import com.mandrecode.tempo.backend.core.db.PostgresTestHarness
import com.mandrecode.tempo.backend.core.http.UnauthorizedException
import com.mandrecode.tempo.backend.features.accounts.auth.AccountAuthService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLifecycleHooks
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLifecycleService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLinkingService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLinkingStores
import com.mandrecode.tempo.backend.features.accounts.auth.OidcTokenVerifier
import com.mandrecode.tempo.backend.features.accounts.auth.TokenService
import com.mandrecode.tempo.backend.features.accounts.auth.VerifiedOidcIdentity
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
import com.mandrecode.tempo.backend.features.accounts.routes.WEB_DELETE_CSRF_COOKIE
import com.mandrecode.tempo.backend.features.accounts.routes.WEB_DELETE_CSRF_FIELD
import com.mandrecode.tempo.backend.features.accounts.routes.WEB_DELETE_ID_TOKEN_FIELD
import com.mandrecode.tempo.backend.features.accounts.routes.WEB_DELETE_PROVIDER_FIELD
import com.mandrecode.tempo.backend.module
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.contentType
import io.ktor.http.formUrlEncode
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.exposed.v1.jdbc.insert
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.util.UUID
import kotlin.time.Instant

@Tag("integration")
@Testcontainers
class AccountLifecycleIntegrationTest {
    @Container
    private val postgres: PostgreSQLContainer = PostgresTestHarness.createContainer()

    private lateinit var client: PostgresDatabaseClient
    private lateinit var accountRepo: PostgresAccountRepository
    private lateinit var deviceRepo: PostgresDeviceRepository
    private lateinit var linkedIdentityRepo: PostgresLinkedIdentityRepository

    private val fixedNow = Instant.parse("2026-06-01T12:00:00Z")

    @BeforeEach
    fun setUp() {
        PostgresTestHarness.provisionAndMigrate(postgres)
        client = PostgresTestHarness.createAppClient(postgres, maximumPoolSize = 1)
        accountRepo = PostgresAccountRepository(client)
        deviceRepo = PostgresDeviceRepository(client)
        linkedIdentityRepo = PostgresLinkedIdentityRepository(client)
    }

    @AfterEach
    fun tearDown() {
        if (::client.isInitialized) {
            client.close()
        }
    }

    @Test
    fun `export and transactional hard-delete cascade accounts, devices, and linked identities on Postgres 17`() =
        testApplication {
            var observedScopeAccountId: UUID? = null
            val participant =
                AccountDeletionParticipant { scope ->
                    observedScopeAccountId = scope.accountId
                }
            val contributor =
                AccountExportContributor { _, builder ->
                    builder.categories +=
                        buildJsonObject {
                            put("id", 1)
                            put("name", "Shared")
                            put("isDefault", false)
                        }
                }
            val deps =
                buildDependencies(
                    deletionParticipants = listOf(participant),
                    exportContributors = listOf(contributor),
                )
            application { module(deps) }

            val created = createAccount(client, deps.json)
            val accountId = UUID.fromString(created.accountId)
            linkGoogle(client, deps.json, created.accessToken, "valid-google-token")

            val exportRes =
                client.get("/v1/account/export") {
                    header(HttpHeaders.Authorization, "Bearer ${created.accessToken}")
                }
            assertThat(exportRes.status).isEqualTo(HttpStatusCode.OK)
            val exportBody = exportRes.bodyAsText()
            assertThat(exportBody).doesNotContain("refreshToken")
            assertThat(exportBody).doesNotContain("opaque-sub-pg")
            val dto = deps.json.decodeFromString<AccountExportResponse>(exportBody)
            assertThat(dto.account.linkedProviders).containsExactly("google")
            assertThat(dto.backup.categories).hasSize(1)

            val deleteRes =
                client.delete("/v1/account") {
                    header(HttpHeaders.Authorization, "Bearer ${created.accessToken}")
                }
            assertThat(deleteRes.status).isEqualTo(HttpStatusCode.NoContent)
            assertThat(observedScopeAccountId).isEqualTo(accountId)

            assertThat(accountRepo.findById(accountId)).isNull()
            assertThat(deviceRepo.listForAccount(accountId)).isEmpty()
            assertThat(
                linkedIdentityRepo.resolveAccountByLinkedIdentity(IdentityProvider.GOOGLE, "opaque-sub-pg"),
            ).isNull()

            val refreshRes =
                client.post("/v1/auth/refresh") {
                    contentType(ContentType.Application.Json)
                    setBody(
                        deps.json.encodeToString(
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
                    // Mutate a row inside the shared RLS-scoped transaction, then fail.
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
    fun `POST account delete hard-deletes linked account on Postgres 17 without echoing PII`() =
        testApplication {
            val deps = buildDependencies()
            application { module(deps) }

            val created = createAccount(client, deps.json)
            val accountId = UUID.fromString(created.accountId)
            linkGoogle(client, deps.json, created.accessToken, "valid-google-token")

            val pageRes = client.get("/account/delete")
            assertThat(pageRes.status).isEqualTo(HttpStatusCode.OK)
            val setCookie = checkNotNull(pageRes.headers[HttpHeaders.SetCookie])
            val csrfValue = setCookie.substringAfter("$WEB_DELETE_CSRF_COOKIE=").substringBefore(";")

            val deleteRes =
                client.post("/account/delete") {
                    header(HttpHeaders.Cookie, "$WEB_DELETE_CSRF_COOKIE=$csrfValue")
                    contentType(ContentType.Application.FormUrlEncoded)
                    setBody(
                        Parameters
                            .build {
                                append(WEB_DELETE_CSRF_FIELD, csrfValue)
                                append(WEB_DELETE_PROVIDER_FIELD, "google")
                                append(WEB_DELETE_ID_TOKEN_FIELD, "valid-google-token")
                            }.formUrlEncode(),
                    )
                }
            assertThat(deleteRes.status).isEqualTo(HttpStatusCode.OK)
            val html = deleteRes.bodyAsText()
            assertThat(html).contains("Cloud account deleted")
            assertThat(html).doesNotContain(created.accountId)
            assertThat(html).doesNotContain("opaque-sub-pg")
            assertThat(html).doesNotContain("valid-google-token")

            assertThat(accountRepo.findById(accountId)).isNull()
            assertThat(
                linkedIdentityRepo.resolveAccountByLinkedIdentity(IdentityProvider.GOOGLE, "opaque-sub-pg"),
            ).isNull()
        }

    private fun buildDependencies(
        deletionParticipants: List<AccountDeletionParticipant> = emptyList(),
        exportContributors: List<AccountExportContributor> = emptyList(),
    ): AppDependencies {
        val config =
            AppConfig.fromEnv(
                mapOf(
                    AppConfig.ENV_TEMPO_ENV to "local",
                    AppConfig.ENV_GOOGLE_WEB_CLIENT_ID to "web-client.apps.googleusercontent.com",
                ),
            )
        val tokenService = TokenService.fromConfig(config, clock = { fixedNow })
        val fakeVerifier =
            object : OidcTokenVerifier {
                override val provider: IdentityProvider = IdentityProvider.GOOGLE

                override suspend fun verify(
                    idToken: String,
                    expectedNonce: String?,
                ): VerifiedOidcIdentity =
                    if (idToken == "valid-google-token") {
                        VerifiedOidcIdentity(IdentityProvider.GOOGLE, "opaque-sub-pg")
                    } else {
                        throw UnauthorizedException("Invalid identity token.")
                    }
            }
        val verifiers = mapOf(IdentityProvider.GOOGLE to fakeVerifier)
        return AppDependencies.default(
            config = config,
            tokenService = tokenService,
            accountAuthService = AccountAuthService(accountRepo, deviceRepo, tokenService, clock = { fixedNow }),
            accountLinkingService =
                AccountLinkingService(
                    stores = AccountLinkingStores(client, accountRepo, deviceRepo, linkedIdentityRepo),
                    tokenService = tokenService,
                    verifiers = verifiers,
                ),
            accountLifecycleService =
                AccountLifecycleService(
                    accountRepository = accountRepo,
                    deviceRepository = deviceRepo,
                    linkedIdentityRepository = linkedIdentityRepo,
                    verifiers = verifiers,
                    hooks = AccountLifecycleHooks(deletionParticipants, exportContributors),
                    clock = { fixedNow },
                ),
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
