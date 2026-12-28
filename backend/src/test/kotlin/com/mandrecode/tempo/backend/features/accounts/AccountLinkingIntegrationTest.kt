package com.mandrecode.tempo.backend.features.accounts

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.core.db.HikariDataSourceFactory
import com.mandrecode.tempo.backend.core.db.PG_INSUFFICIENT_PRIVILEGE_STATE
import com.mandrecode.tempo.backend.core.db.PostgresDatabaseClient
import com.mandrecode.tempo.backend.core.db.PostgresTestHarness
import com.mandrecode.tempo.backend.core.db.TEST_APP_USER
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.ProblemDetails
import com.mandrecode.tempo.backend.core.http.UnauthorizedException
import com.mandrecode.tempo.backend.features.accounts.auth.AccountAuthService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLinkingService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLinkingStores
import com.mandrecode.tempo.backend.features.accounts.auth.AccountMergeParticipant
import com.mandrecode.tempo.backend.features.accounts.auth.OidcTokenVerifier
import com.mandrecode.tempo.backend.features.accounts.auth.TokenService
import com.mandrecode.tempo.backend.features.accounts.auth.VerifiedOidcIdentity
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresAccountRepository
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresDeviceRepository
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresLinkedIdentityRepository
import com.mandrecode.tempo.backend.features.accounts.data.table.LinkedIdentitiesTable
import com.mandrecode.tempo.backend.features.accounts.domain.model.Device
import com.mandrecode.tempo.backend.features.accounts.domain.model.IdentityProvider
import com.mandrecode.tempo.backend.features.accounts.domain.repository.RefreshRotationCommand
import com.mandrecode.tempo.backend.features.accounts.domain.repository.RefreshRotationResult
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
import org.jetbrains.exposed.v1.core.VarCharColumnType
import org.jetbrains.exposed.v1.core.statements.StatementType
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
import kotlin.time.Duration.Companion.minutes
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
    fun `merge_account_core enforces caller auth, re-homes only caller device, clears grace hash, and drops ghosts`() =
        runTest {
            val source = accountRepo.create(now = baselineTime)
            val target = accountRepo.create(now = baselineTime)
            val unrelated = accountRepo.create(now = baselineTime)
            val callerDevice = seedRotatedCallerDevice(source.id)
            val otherSourceDevice = deviceRepo.register(source.id, "hash-other-source", now = baselineTime)
            val targetDevice = deviceRepo.register(target.id, "hash-target", now = baselineTime)
            linkedIdentityRepo.link(target.id, IdentityProvider.GOOGLE, "target-google", now = baselineTime)
            linkedIdentityRepo.link(source.id, IdentityProvider.GOOGLE, "source-google", now = baselineTime)
            linkedIdentityRepo.link(source.id, IdentityProvider.APPLE, "source-apple", now = baselineTime)

            assertMergeAuthorizationGuards(source.id, target.id, unrelated.id, callerDevice.id, targetDevice.id)

            // Authorized merge succeeds: only callerDevice re-homed, otherSourceDevice deleted, grace cleared.
            linkedIdentityRepo.mergeAccountCore(source.id, target.id, callerDevice.id)

            assertThat(accountRepo.findById(source.id)).isNull()
            val targetDevices = deviceRepo.listForAccount(target.id)
            assertThat(targetDevices.map { it.id }).containsExactly(callerDevice.id, targetDevice.id)
            assertThat(targetDevices.map { it.id }).doesNotContain(otherSourceDevice.id)
            val rehomedCaller = targetDevices.single { it.id == callerDevice.id }
            assertThat(rehomedCaller.previousRefreshTokenHash).isNull()
            assertThat(rehomedCaller.previousRefreshTokenExpiresAt).isNull()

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

    private suspend fun seedRotatedCallerDevice(accountId: UUID): Device {
        val callerDevice = deviceRepo.register(accountId, "hash-caller", now = baselineTime)
        val rotation =
            deviceRepo.rotateRefreshToken(
                RefreshRotationCommand(
                    accountId = accountId,
                    deviceId = callerDevice.id,
                    newRefreshTokenHash = "hash-caller-rotated",
                    graceWindowExpiresAt = baselineTime + 5.minutes,
                    now = baselineTime,
                    matchesPresentedHash = { it == "hash-caller" },
                ),
            )
        assertThat(rotation).isInstanceOf(RefreshRotationResult.Rotated::class.java)
        assertThat(deviceRepo.findById(accountId, callerDevice.id)?.previousRefreshTokenHash)
            .isEqualTo("hash-caller")
        return callerDevice
    }

    private suspend fun assertMergeAuthorizationGuards(
        sourceId: UUID,
        targetId: UUID,
        unrelatedId: UUID,
        callerDeviceId: UUID,
        targetDeviceId: UUID,
    ) {
        val nullContextFailure =
            assertThrows<Throwable> {
                client.inSystemTransaction { execMergeSql(transaction, sourceId, targetId, callerDeviceId) }
            }
        assertThat(PostgresTestHarness.extractSqlState(nullContextFailure))
            .isEqualTo(PG_INSUFFICIENT_PRIVILEGE_STATE)

        val mismatchedContextFailure =
            assertThrows<Throwable> {
                client.inAccountTransaction(unrelatedId) {
                    execMergeSql(transaction, sourceId, targetId, callerDeviceId)
                }
            }
        assertThat(PostgresTestHarness.extractSqlState(mismatchedContextFailure))
            .isEqualTo(PG_INSUFFICIENT_PRIVILEGE_STATE)

        assertThrows<IllegalArgumentException> {
            linkedIdentityRepo.mergeAccountCore(sourceId, sourceId, callerDeviceId)
        }
        val wrongDeviceFailure =
            assertThrows<Throwable> {
                linkedIdentityRepo.mergeAccountCore(sourceId, targetId, targetDeviceId)
            }
        assertThat(PostgresTestHarness.extractSqlState(wrongDeviceFailure)).isEqualTo("P0002")
    }

    @Test
    fun `atomic merge rolls back participant mutations, source account, devices, and links on failure`() =
        runTest {
            createTestMergeMarkerTable()
            val source = accountRepo.create(now = baselineTime)
            val target = accountRepo.create(now = baselineTime)
            val callerDevice = deviceRepo.register(source.id, "hash-src-caller", now = baselineTime)
            val extraDevice = deviceRepo.register(source.id, "hash-src-extra", now = baselineTime)
            linkedIdentityRepo.link(target.id, IdentityProvider.GOOGLE, "sub-target", now = baselineTime)
            linkedIdentityRepo.link(source.id, IdentityProvider.APPLE, "sub-src-apple", now = baselineTime)
            val markerId = insertTestMergeMarker(source.id)

            val linkingService = createFailingMergeLinkingService()
            assertThrows<IllegalStateException> {
                linkingService.linkIdentity(
                    principal =
                        com.mandrecode.tempo.backend.features.accounts.auth
                            .DevicePrincipal(source.id, callerDevice.id),
                    providerRaw = "google",
                    idToken = "valid-token",
                    confirmMerge = true,
                )
            }

            assertThat(accountRepo.findById(source.id)).isNotNull()
            assertThat(deviceRepo.listForAccount(source.id).map { it.id })
                .containsExactly(callerDevice.id, extraDevice.id)
            assertThat(linkedIdentityRepo.resolveAccountByLinkedIdentity(IdentityProvider.APPLE, "sub-src-apple"))
                .isEqualTo(source.id)
            assertThat(deviceRepo.listForAccount(target.id)).isEmpty()
            assertThat(countTestMergeMarker(source.id, markerId)).isEqualTo(1)
        }

    private suspend fun insertTestMergeMarker(accountId: UUID): UUID {
        val markerId = UUID.randomUUID()
        client.inAccountTransaction(accountId) {
            transaction.exec(
                stmt = "INSERT INTO public.test_merge_marker (id, account_id) VALUES (?::uuid, ?::uuid)",
                args =
                    listOf(
                        VarCharColumnType() to markerId.toString(),
                        VarCharColumnType() to accountId.toString(),
                    ),
            )
        }
        return markerId
    }

    private suspend fun countTestMergeMarker(
        accountId: UUID,
        markerId: UUID,
    ): Int =
        client.inAccountTransaction(accountId) {
            transaction.exec(
                stmt = "SELECT count(*) FROM public.test_merge_marker WHERE id = ?::uuid",
                args = listOf(VarCharColumnType() to markerId.toString()),
                explicitStatementType = StatementType.SELECT,
            ) { rs ->
                if (rs.next()) rs.getInt(1) else 0
            } ?: 0
        }

    private fun createFailingMergeLinkingService(): AccountLinkingService {
        val failingParticipant =
            object : AccountMergeParticipant {
                override fun hasCloudData(scope: AccountTransactionScope): Boolean = true

                override fun mergeInto(
                    scope: AccountTransactionScope,
                    targetAccountId: UUID,
                ) {
                    scope.transaction.exec(
                        stmt = "DELETE FROM public.test_merge_marker WHERE account_id = ?::uuid",
                        args = listOf(VarCharColumnType() to scope.accountId.toString()),
                    )
                    throw IllegalStateException("Simulated participant failure")
                }
            }
        val verifier =
            object : OidcTokenVerifier {
                override val provider: IdentityProvider = IdentityProvider.GOOGLE

                override suspend fun verify(
                    idToken: String,
                    expectedNonce: String?,
                ): VerifiedOidcIdentity =
                    VerifiedOidcIdentity(
                        provider = IdentityProvider.GOOGLE,
                        subject = "sub-target",
                    )
            }
        return AccountLinkingService(
            stores = AccountLinkingStores(client, accountRepo, deviceRepo, linkedIdentityRepo),
            tokenService = TokenService.fromConfig(AppConfig.localDefaults()),
            verifiers = mapOf(IdentityProvider.GOOGLE to verifier),
            mergeParticipants = listOf(failingParticipant),
        )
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

    private fun execMergeSql(
        tx: org.jetbrains.exposed.v1.jdbc.JdbcTransaction,
        sourceId: UUID,
        targetId: UUID,
        callerDeviceId: UUID,
    ) {
        tx.exec(
            stmt = "SELECT public.merge_account_core(?::uuid, ?::uuid, ?::uuid)",
            args =
                listOf(
                    VarCharColumnType() to sourceId.toString(),
                    VarCharColumnType() to targetId.toString(),
                    VarCharColumnType() to callerDeviceId.toString(),
                ),
            explicitStatementType = StatementType.SELECT,
        ) { rs ->
            rs.next()
        }
    }

    private fun createTestMergeMarkerTable() {
        val sql =
            """
            CREATE TABLE public.test_merge_marker (
                id UUID PRIMARY KEY,
                account_id UUID NOT NULL REFERENCES public.accounts (id) ON DELETE CASCADE
            );
            GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE public.test_merge_marker TO $TEST_APP_USER;
            """.trimIndent()
        HikariDataSourceFactory.createMigratorDataSource(PostgresTestHarness.migratorConfig(postgres)).use { ds ->
            ds.connection.use { conn ->
                conn.createStatement().use { stmt ->
                    stmt.execute(sql)
                }
            }
        }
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
                override fun hasCloudData(scope: AccountTransactionScope): Boolean = scope.accountId in accountsWithData

                override fun mergeInto(
                    scope: AccountTransactionScope,
                    targetAccountId: UUID,
                ) {
                    mergedPairs += scope.accountId to targetAccountId
                }
            }
        val fakeVerifier =
            object : OidcTokenVerifier {
                override val provider: IdentityProvider = IdentityProvider.GOOGLE

                override suspend fun verify(
                    idToken: String,
                    expectedNonce: String?,
                ): VerifiedOidcIdentity =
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
                accountAuthService = AccountAuthService(client, accountRepo, deviceRepo, tokenService),
                accountLinkingService =
                    AccountLinkingService(
                        stores = AccountLinkingStores(client, accountRepo, deviceRepo, linkedIdentityRepo),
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
        val extraDevice =
            deviceRepo.register(
                accountId = UUID.fromString(emptySource.accountId),
                refreshTokenHash = "hash-dead-non-caller",
                now = baselineTime,
            )
        val switchRes = postLink(httpClient, json, emptySource.accessToken, "valid-google-token")
        val switchDto = json.decodeFromString<AccountLinkResponse>(switchRes.bodyAsText())
        assertThat(switchDto.outcome).isEqualTo(AccountLinkOutcome.SWITCHED)
        val targetId = UUID.fromString(switchDto.accountId)
        assertThat(deviceRepo.listForAccount(targetId).map { it.id }).doesNotContain(extraDevice.id)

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
