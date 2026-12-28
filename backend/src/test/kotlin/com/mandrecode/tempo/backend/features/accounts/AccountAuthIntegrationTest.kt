package com.mandrecode.tempo.backend.features.accounts

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.db.DatabaseHealthCheck
import com.mandrecode.tempo.backend.core.db.PostgresDatabaseClient
import com.mandrecode.tempo.backend.core.db.PostgresTestHarness
import com.mandrecode.tempo.backend.features.accounts.auth.AccountAuthService
import com.mandrecode.tempo.backend.features.accounts.auth.TokenService
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresAccountRepository
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresDeviceRepository
import com.mandrecode.tempo.backend.features.accounts.dto.AuthTokensResponse
import com.mandrecode.tempo.backend.features.accounts.dto.DeviceListResponse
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
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.util.UUID
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@Tag("integration")
@Testcontainers
class AccountAuthIntegrationTest {
    @Container
    private val postgres: PostgreSQLContainer = PostgresTestHarness.createContainer()

    private lateinit var client: PostgresDatabaseClient
    private lateinit var accountRepository: PostgresAccountRepository
    private lateinit var deviceRepository: PostgresDeviceRepository

    @BeforeEach
    fun setUp() {
        PostgresTestHarness.provisionAndMigrate(postgres)
        client = PostgresTestHarness.createAppClient(postgres)
        accountRepository = PostgresAccountRepository(client)
        deviceRepository = PostgresDeviceRepository(client)
    }

    @AfterEach
    fun tearDown() {
        if (::client.isInitialized) {
            client.close()
        }
    }

    @Test
    fun `account creation and cross-tenant refresh prefix stay isolated under tempo_app RLS`() =
        testApplication {
            val now = Instant.parse("2026-06-01T10:00:00Z")
            val dependencies = buildDependencies { now }
            application { module(dependencies) }

            val accountA = createAccount(this@testApplication.client, dependencies.json)
            val accountB = createAccount(this@testApplication.client, dependencies.json)
            val accountAId = UUID.fromString(accountA.accountId)
            val deviceAId = UUID.fromString(accountA.deviceId)
            val deviceBId = UUID.fromString(accountB.deviceId)

            val persistedInitial = checkNotNull(deviceRepository.findById(accountAId, deviceAId))
            assertThat(persistedInitial.refreshTokenHash).isNotEqualTo(accountA.refreshToken)
            assertThat(persistedInitial.previousRefreshTokenHash).isNull()
            assertThat(persistedInitial.previousRefreshTokenExpiresAt).isNull()

            val entropy = accountA.refreshToken.substringAfterLast('_')
            val forgedPrefix = "tmp_rt_${accountA.accountId}_${accountB.deviceId}_$entropy"
            val forgedResp = postRefresh(this@testApplication.client, dependencies.json, forgedPrefix)
            assertThat(forgedResp.status).isEqualTo(HttpStatusCode.Unauthorized)
            assertThat(deviceRepository.findById(UUID.fromString(accountB.accountId), deviceBId)).isNotNull()

            val devicesResp =
                this@testApplication.client.get("/v1/account/devices") {
                    header(HttpHeaders.Authorization, "Bearer ${accountA.accessToken}")
                }
            assertThat(devicesResp.status).isEqualTo(HttpStatusCode.OK)
            val listed = dependencies.json.decodeFromString<DeviceListResponse>(devicesResp.bodyAsText()).devices
            assertThat(listed.map { it.id }).containsExactly(accountA.deviceId)

            val foreignDeleteResp =
                this@testApplication.client.delete("/v1/account/devices/${accountB.deviceId}") {
                    header(HttpHeaders.Authorization, "Bearer ${accountA.accessToken}")
                }
            assertThat(foreignDeleteResp.status).isEqualTo(HttpStatusCode.NotFound)
        }

    @Test
    fun `refresh rotation sets grace window, permits benign retry, and revokes on replay after expiry`() =
        testApplication {
            var now = Instant.parse("2026-06-01T10:00:00Z")
            val dependencies = buildDependencies { now }
            application { module(dependencies) }

            val accountA = createAccount(this@testApplication.client, dependencies.json)
            val accountAId = UUID.fromString(accountA.accountId)
            val deviceAId = UUID.fromString(accountA.deviceId)
            val persistedInitial = checkNotNull(deviceRepository.findById(accountAId, deviceAId))

            now += 1.minutes
            val rotatedResp = postRefresh(this@testApplication.client, dependencies.json, accountA.refreshToken)
            assertThat(rotatedResp.status).isEqualTo(HttpStatusCode.OK)
            val rotated = dependencies.json.decodeFromString<AuthTokensResponse>(rotatedResp.bodyAsText())
            val afterFirstRotate = checkNotNull(deviceRepository.findById(accountAId, deviceAId))
            assertThat(afterFirstRotate.previousRefreshTokenHash).isEqualTo(persistedInitial.refreshTokenHash)
            assertThat(afterFirstRotate.previousRefreshTokenExpiresAt).isEqualTo(now + 5.minutes)
            assertThat(afterFirstRotate.lastSeenAt).isEqualTo(now)

            // Benign retry inside grace window issues R3 and moves superseded R2 hash into expired previous slot.
            now += 3.minutes
            val graceResp = postRefresh(this@testApplication.client, dependencies.json, accountA.refreshToken)
            assertThat(graceResp.status).isEqualTo(HttpStatusCode.OK)
            val graceTokens = dependencies.json.decodeFromString<AuthTokensResponse>(graceResp.bodyAsText())
            val afterGraceRetry = checkNotNull(deviceRepository.findById(accountAId, deviceAId))
            assertThat(afterGraceRetry.previousRefreshTokenHash).isEqualTo(afterFirstRotate.refreshTokenHash)
            assertThat(afterGraceRetry.previousRefreshTokenExpiresAt)
                .isEqualTo(Instant.fromEpochMilliseconds(0))
            assertThat(afterGraceRetry.refreshTokenHash).isNotEqualTo(afterFirstRotate.refreshTokenHash)
            assertThat(afterGraceRetry.lastSeenAt).isEqualTo(now)

            // Benign client continuing with R3 rotates normally.
            now += 1.minutes
            val continuedResp = postRefresh(this@testApplication.client, dependencies.json, graceTokens.refreshToken)
            assertThat(continuedResp.status).isEqualTo(HttpStatusCode.OK)

            // Post-grace replay of R3 revokes the device.
            now += 6.minutes
            val replayResp = postRefresh(this@testApplication.client, dependencies.json, graceTokens.refreshToken)
            assertThat(replayResp.status).isEqualTo(HttpStatusCode.Unauthorized)
            assertThat(deviceRepository.findById(accountAId, deviceAId)).isNull()

            val postRevokeList =
                this@testApplication.client.get("/v1/account/devices") {
                    header(HttpHeaders.Authorization, "Bearer ${rotated.accessToken}")
                }
            assertThat(postRevokeList.status).isEqualTo(HttpStatusCode.Unauthorized)
        }

    @Test
    fun `grace-window replay fork revokes device when legitimate client presents superseded R2`() =
        testApplication {
            var now = Instant.parse("2026-06-01T10:00:00Z")
            val dependencies = buildDependencies { now }
            application { module(dependencies) }

            val accountA = createAccount(this@testApplication.client, dependencies.json)
            val accountAId = UUID.fromString(accountA.accountId)
            val deviceAId = UUID.fromString(accountA.deviceId)
            val r1 = accountA.refreshToken

            // Legitimate client refreshes R1 -> R2.
            now += 1.minutes
            val r2Resp = postRefresh(this@testApplication.client, dependencies.json, r1)
            assertThat(r2Resp.status).isEqualTo(HttpStatusCode.OK)
            val r2 = dependencies.json.decodeFromString<AuthTokensResponse>(r2Resp.bodyAsText()).refreshToken

            // Attacker replays R1 within grace window -> receives R3, while H(R2) moves to expired previous slot.
            now += 2.minutes
            val r3Resp = postRefresh(this@testApplication.client, dependencies.json, r1)
            assertThat(r3Resp.status).isEqualTo(HttpStatusCode.OK)
            val r3 = dependencies.json.decodeFromString<AuthTokensResponse>(r3Resp.bodyAsText()).refreshToken

            // Second replay of R1 inside grace window fails without issuing R4.
            assertThat(postRefresh(this@testApplication.client, dependencies.json, r1).status)
                .isEqualTo(HttpStatusCode.Unauthorized)
            assertThat(deviceRepository.findById(accountAId, deviceAId)).isNotNull()

            // Legitimate client presents R2 -> hits expired previous hash -> revokes device and kills attacker's R3.
            now += 1.minutes
            val clientR2Resp = postRefresh(this@testApplication.client, dependencies.json, r2)
            assertThat(clientR2Resp.status).isEqualTo(HttpStatusCode.Unauthorized)
            assertThat(deviceRepository.findById(accountAId, deviceAId)).isNull()

            val attackerR3Resp = postRefresh(this@testApplication.client, dependencies.json, r3)
            assertThat(attackerR3Resp.status).isEqualTo(HttpStatusCode.Unauthorized)
        }

    private fun buildDependencies(clock: () -> Instant): AppDependencies {
        val config = AppConfig.localDefaults()
        val tokenService = TokenService.fromConfig(config, clock = clock)
        val authService =
            AccountAuthService(
                databaseClient = client,
                accountRepository = accountRepository,
                deviceRepository = deviceRepository,
                tokenService = tokenService,
                clock = clock,
            )
        return AppDependencies.default(
            config = config,
            readinessCheck = { DatabaseHealthCheck(client).isReady() },
            tokenService = tokenService,
            accountAuthService = authService,
        )
    }

    private suspend fun createAccount(
        httpClient: HttpClient,
        json: Json,
    ): AuthTokensResponse {
        val response = httpClient.post("/v1/accounts")
        assertThat(response.status).isEqualTo(HttpStatusCode.Created)
        return json.decodeFromString(response.bodyAsText())
    }

    private suspend fun postRefresh(
        httpClient: HttpClient,
        json: Json,
        refreshToken: String,
    ): HttpResponse =
        httpClient.post("/v1/auth/refresh") {
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(RefreshTokenRequest.serializer(), RefreshTokenRequest(refreshToken)))
        }
}
