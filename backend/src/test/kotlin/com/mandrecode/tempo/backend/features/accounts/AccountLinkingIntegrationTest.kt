package com.mandrecode.tempo.backend.features.accounts

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.db.PG_INSUFFICIENT_PRIVILEGE_STATE
import com.mandrecode.tempo.backend.core.db.PostgresDatabaseClient
import com.mandrecode.tempo.backend.core.db.PostgresTestHarness
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.ProblemDetails
import com.mandrecode.tempo.backend.core.http.UnauthorizedException
import com.mandrecode.tempo.backend.features.accounts.auth.AccountAuthService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLinkingService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountMergeParticipant
import com.mandrecode.tempo.backend.features.accounts.auth.OidcTokenVerifier
import com.mandrecode.tempo.backend.features.accounts.auth.TokenService
import com.mandrecode.tempo.backend.features.accounts.auth.VerifiedOidcIdentity
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresAccountRepository
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresDeviceRepository
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresLinkedIdentityRepository
import com.mandrecode.tempo.backend.features.accounts.data.table.LinkedIdentitiesTable
import com.mandrecode.tempo.backend.features.accounts.domain.model.IdentityProvider
import com.mandrecode.tempo.backend.features.accounts.dto.AccountLinkOutcome
import com.mandrecode.tempo.backend.features.accounts.dto.AccountLinkRequest
import com.mandrecode.tempo.backend.features.accounts.dto.AccountLinkResponse
import com.mandrecode.tempo.backend.features.accounts.dto.AccountSummaryResponse
import com.mandrecode.tempo.backend.features.accounts.dto.AuthTokensResponse
import com.mandrecode.tempo.backend.features.accounts.dto.RefreshTokenRequest
import com.mandrecode.tempo.backend.features.accounts.dto.SignInRequest
import com.mandrecode.tempo.backend.module
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.test.runTest
import org.jetbrains.exposed.v1.jdbc.deleteAll
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.util.UUID
import kotlin.time.Instant

@Tag("integration")
@Testcontainers
class AccountLinkingIntegrationTest {
    @Container
    private val postgres: PostgreSQLContainer = PostgresTestHarness.createContainer()

    private lateinit var client: PostgresDatabaseClient
    private lateinit var accountRepo: PostgresAccountRepository
    private lateinit var deviceRepo: PostgresDeviceRepository
    private lateinit var linkedIdentityRepo: PostgresLinkedIdentityRepository

    private val baselineTime = Instant.parse("2026-06-01T00:00:00Z")

    @BeforeEach
    fun setUp() {
        PostgresTestHarness.provisionAndMigrate(postgres)
        // Single-connection pool enforces PgBouncer transaction-pooling behavior for RLS checks.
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
    fun `linked_identities enforces strict RLS isolation under tempo_app`() =
        runTest {
            val accountA = accountRepo.create(now = baselineTime)
            val accountB = accountRepo.create(now = baselineTime)
            val linkA = linkedIdentityRepo.link(accountA.id, IdentityProvider.GOOGLE, "sub-a", now = baselineTime)
            val linkB = linkedIdentityRepo.link(accountB.id, IdentityProvider.APPLE, "sub-b", now = baselineTime)

            client.inSystemTransaction {
                assertThat(LinkedIdentitiesTable.selectAll().toList()).isEmpty()
                assertThat(LinkedIdentitiesTable.deleteAll()).isEqualTo(0)
            }

            client.inAccountTransaction(accountA.id) {
                val visible = LinkedIdentitiesTable.selectAll().map { it[LinkedIdentitiesTable.id] }
                assertThat(visible).containsExactly(linkA.id)
            }

            val crossInsert =
                assertThrows<Throwable> {
                    client.inAccountTransaction(accountA.id) {
                        LinkedIdentitiesTable.insert { row ->
                            row[id] = UUID.randomUUID()
                            row[accountId] = accountB.id
                            row[provider] = IdentityProvider.GOOGLE.wireName
                            row[providerSubject] = "evil-sub"
                            row[createdAt] = baselineTime
                        }
                    }
                }
            assertThat(PostgresTestHarness.extractSqlState(crossInsert))
                .isEqualTo(PG_INSUFFICIENT_PRIVILEGE_STATE)

            assertThat(linkedIdentityRepo.resolveAccountByLinkedIdentity(IdentityProvider.GOOGLE, "sub-a"))
                .isEqualTo(accountA.id)
            assertThat(linkedIdentityRepo.resolveAccountByLinkedIdentity(IdentityProvider.APPLE, "sub-b"))
                .isEqualTo(accountB.id)
            assertThat(linkedIdentityRepo.resolveAccountByLinkedIdentity(IdentityProvider.GOOGLE, "unknown"))
                .isNull()
            assertThat(linkB.accountId).isEqualTo(accountB.id)
        }

    @Test
    fun `merge_account_core atomically moves devices and non-conflicting identities and validates guards`() =
        runTest {
            val source = accountRepo.create(now = baselineTime)
            val target = accountRepo.create(now = baselineTime)
            val sourceDevice = deviceRepo.register(source.id, "hash-source", now = baselineTime)
            val targetDevice = deviceRepo.register(target.id, "hash-target", now = baselineTime)

            linkedIdentityRepo.link(target.id, IdentityProvider.GOOGLE, "target-google", now = baselineTime)
            linkedIdentityRepo.link(source.id, IdentityProvider.GOOGLE, "source-google", now = baselineTime)
            linkedIdentityRepo.link(source.id, IdentityProvider.APPLE, "source-apple", now = baselineTime)

            assertThrows<IllegalArgumentException> {
                linkedIdentityRepo.mergeAccountCore(source.id, source.id)
            }

            linkedIdentityRepo.mergeAccountCore(source.id, target.id)

            assertThat(accountRepo.findById(source.id)).isNull()
            assertThat(deviceRepo.listForAccount(target.id).map { it.id })
                .containsExactly(sourceDevice.id, targetDevice.id)
            assertThat(linkedIdentityRepo.listProvidersForAccount(target.id))
                .containsExactly(IdentityProvider.APPLE, IdentityProvider.GOOGLE)
                .inOrder()
            assertThat(linkedIdentityRepo.resolveAccountByLinkedIdentity(IdentityProvider.GOOGLE, "target-google"))
                .isEqualTo(target.id)
            assertThat(linkedIdentityRepo.resolveAccountByLinkedIdentity(IdentityProvider.GOOGLE, "source-google"))
                .isNull()
            assertThat(linkedIdentityRepo.resolveAccountByLinkedIdentity(IdentityProvider.APPLE, "source-apple"))
                .isEqualTo(target.id)
        }

    @Test
    fun `end-to-end HTTP account linking, recovery sign-in, switch, and merge on Postgres 17`() =
        testApplication {
            val context = buildIntegrationDependencies()
            application { module(context.deps) }

            val target = createAccount(client, context.deps.json)
            val linkRes = postLink(client, context.deps.json, target.accessToken, "valid-google-token")
            assertThat(linkRes.status).isEqualTo(HttpStatusCode.OK)
            assertThat(
                context.deps.json
                    .decodeFromString<AccountLinkResponse>(linkRes.bodyAsText())
                    .outcome,
            ).isEqualTo(AccountLinkOutcome.LINKED)

            val recovered = signInAndAssert(client, context.deps.json, target.accountId)
            val summary = getAccountSummary(client, context.deps.json, recovered.accessToken)
            assertThat(summary.linkedProviders).containsExactly("google")
            assertThat(summary.deviceCount).isEqualTo(2)

            verifyEmptySourceSwitch(client, context.deps.json)
            verifyDataSourceMerge(
                httpClient = client,
                json = context.deps.json,
                targetAccountId = target.accountId,
                accountsWithData = context.accountsWithData,
                mergedPairs = context.mergedPairs,
            )
        }

    private data class IntegrationContext(
        val deps: AppDependencies,
        val accountsWithData: MutableSet<UUID>,
        val mergedPairs: MutableList<Pair<UUID, UUID>>,
    )

    private fun buildIntegrationDependencies(): IntegrationContext {
        val config = AppConfig.localDefaults()
        val tokenService = TokenService.fromConfig(config)
        val accountsWithData = mutableSetOf<UUID>()
        val mergedPairs = mutableListOf<Pair<UUID, UUID>>()
        val mergeParticipant =
            object : AccountMergeParticipant {
                override suspend fun hasCloudData(accountId: UUID): Boolean = accountId in accountsWithData

                override suspend fun mergeInto(
                    sourceAccountId: UUID,
                    targetAccountId: UUID,
                ) {
                    mergedPairs += sourceAccountId to targetAccountId
                }
            }
        val fakeVerifier =
            object : OidcTokenVerifier {
                override val provider: IdentityProvider = IdentityProvider.GOOGLE

                override suspend fun verify(idToken: String): VerifiedOidcIdentity =
                    if (idToken == "valid-google-token") {
                        VerifiedOidcIdentity(IdentityProvider.GOOGLE, "opaque-sub-123")
                    } else {
                        throw UnauthorizedException("Invalid identity token.")
                    }
            }
        val deps =
            AppDependencies.default(
                config = config,
                tokenService = tokenService,
                accountAuthService = AccountAuthService(accountRepo, deviceRepo, tokenService),
                accountLinkingService =
                    AccountLinkingService(
                        accountRepository = accountRepo,
                        deviceRepository = deviceRepo,
                        linkedIdentityRepository = linkedIdentityRepo,
                        tokenService = tokenService,
                        verifiers = mapOf(IdentityProvider.GOOGLE to fakeVerifier),
                        mergeParticipants = listOf(mergeParticipant),
                    ),
            )
        return IntegrationContext(deps, accountsWithData, mergedPairs)
    }

    private suspend fun verifyEmptySourceSwitch(
        httpClient: io.ktor.client.HttpClient,
        json: kotlinx.serialization.json.Json,
    ) {
        val emptySource = createAccount(httpClient, json)
        val switchRes = postLink(httpClient, json, emptySource.accessToken, "valid-google-token")
        val switchDto = json.decodeFromString<AccountLinkResponse>(switchRes.bodyAsText())
        assertThat(switchDto.outcome).isEqualTo(AccountLinkOutcome.SWITCHED)
        val refreshRes =
            httpClient.post("/v1/auth/refresh") {
                contentType(ContentType.Application.Json)
                setBody(
                    json.encodeToString(
                        RefreshTokenRequest.serializer(),
                        RefreshTokenRequest(checkNotNull(switchDto.refreshToken)),
                    ),
                )
            }
        assertThat(refreshRes.status).isEqualTo(HttpStatusCode.OK)
    }

    private suspend fun verifyDataSourceMerge(
        httpClient: io.ktor.client.HttpClient,
        json: kotlinx.serialization.json.Json,
        targetAccountId: String,
        accountsWithData: MutableSet<UUID>,
        mergedPairs: MutableList<Pair<UUID, UUID>>,
    ) {
        val dataSource = createAccount(httpClient, json)
        val dataSourceId = UUID.fromString(dataSource.accountId)
        accountsWithData += dataSourceId

        val requiredRes = postLink(httpClient, json, dataSource.accessToken, "valid-google-token", false)
        assertThat(requiredRes.status).isEqualTo(HttpStatusCode.Conflict)
        assertThat(requiredRes.contentType()?.withoutParameters()).isEqualTo(ContentType.Application.ProblemJson)
        assertThat(json.decodeFromString<ProblemDetails>(requiredRes.bodyAsText()).code)
            .isEqualTo(ErrorCode.ACCOUNT_MERGE_REQUIRED)

        val mergedRes = postLink(httpClient, json, dataSource.accessToken, "valid-google-token", true)
        assertThat(mergedRes.status).isEqualTo(HttpStatusCode.OK)
        assertThat(json.decodeFromString<AccountLinkResponse>(mergedRes.bodyAsText()).outcome)
            .isEqualTo(AccountLinkOutcome.MERGED)
        assertThat(mergedPairs).containsExactly(dataSourceId to UUID.fromString(targetAccountId))
        assertThat(accountRepo.findById(dataSourceId)).isNull()
    }

    private suspend fun createAccount(
        httpClient: io.ktor.client.HttpClient,
        json: kotlinx.serialization.json.Json,
    ): AuthTokensResponse = json.decodeFromString(httpClient.post("/v1/accounts").bodyAsText())

    private suspend fun postLink(
        httpClient: io.ktor.client.HttpClient,
        json: kotlinx.serialization.json.Json,
        accessToken: String,
        idToken: String,
        confirmMerge: Boolean = false,
    ) = httpClient.post("/v1/account/link") {
        header(HttpHeaders.Authorization, "Bearer $accessToken")
        contentType(ContentType.Application.Json)
        setBody(
            json.encodeToString(
                AccountLinkRequest.serializer(),
                AccountLinkRequest("google", idToken, confirmMerge),
            ),
        )
    }

    private suspend fun signInAndAssert(
        httpClient: io.ktor.client.HttpClient,
        json: kotlinx.serialization.json.Json,
        expectedAccountId: String,
    ): AuthTokensResponse {
        val signInRes =
            httpClient.post("/v1/auth/sign-in") {
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(SignInRequest.serializer(), SignInRequest("google", "valid-google-token")))
            }
        assertThat(signInRes.status).isEqualTo(HttpStatusCode.OK)
        val recovered = json.decodeFromString<AuthTokensResponse>(signInRes.bodyAsText())
        assertThat(recovered.accountId).isEqualTo(expectedAccountId)
        return recovered
    }

    private suspend fun getAccountSummary(
        httpClient: io.ktor.client.HttpClient,
        json: kotlinx.serialization.json.Json,
        accessToken: String,
    ): AccountSummaryResponse =
        json.decodeFromString(
            httpClient
                .get("/v1/account") {
                    header(HttpHeaders.Authorization, "Bearer $accessToken")
                }.bodyAsText(),
        )
}
