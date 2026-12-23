package com.mandrecode.tempo.backend.features.accounts.routes

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.core.http.AccountRateLimiters
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.ProblemDetails
import com.mandrecode.tempo.backend.core.http.RollingWindowRateLimiter
import com.mandrecode.tempo.backend.core.observability.CorrelationId
import com.mandrecode.tempo.backend.features.accounts.auth.AccountAuthService
import com.mandrecode.tempo.backend.features.accounts.auth.TokenService
import com.mandrecode.tempo.backend.features.accounts.domain.model.Account
import com.mandrecode.tempo.backend.features.accounts.domain.model.Device
import com.mandrecode.tempo.backend.features.accounts.domain.repository.AccountRepository
import com.mandrecode.tempo.backend.features.accounts.domain.repository.CreatedAccountWithDevice
import com.mandrecode.tempo.backend.features.accounts.domain.repository.DeviceRepository
import com.mandrecode.tempo.backend.features.accounts.domain.repository.RefreshRotationCommand
import com.mandrecode.tempo.backend.features.accounts.domain.repository.RefreshRotationResult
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
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.util.UUID
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class AccountRoutesTest {
    private val config = AppConfig.localDefaults()

    private class InMemoryAccountsAndDevices :
        AccountRepository,
        DeviceRepository {
        val accounts = mutableMapOf<UUID, Account>()
        val devices = mutableMapOf<UUID, Device>()

        override suspend fun create(
            id: UUID,
            now: Instant,
        ): Account = Account(id = id, createdAt = now, updatedAt = now).also { accounts[id] = it }

        override suspend fun createWithInitialDevice(
            accountId: UUID,
            deviceId: UUID,
            refreshTokenHash: String,
            now: Instant,
        ): CreatedAccountWithDevice {
            val account = create(accountId, now)
            val device = register(accountId, refreshTokenHash, deviceId, now)
            return CreatedAccountWithDevice(account, device)
        }

        override suspend fun findById(accountId: UUID): Account? = accounts[accountId]

        override suspend fun delete(accountId: UUID): Boolean = deleteWithCleanup(accountId) {}

        override suspend fun deleteWithCleanup(
            accountId: UUID,
            cleanup: (AccountTransactionScope) -> Unit,
        ): Boolean {
            devices.entries.removeIf { it.value.accountId == accountId }
            return accounts.remove(accountId) != null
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

        override suspend fun listForAccount(accountId: UUID): List<Device> =
            devices.values.filter { it.accountId == accountId }.sortedBy { it.createdAt }

        override suspend fun updateRefreshTokenAndLastSeen(
            accountId: UUID,
            deviceId: UUID,
            refreshTokenHash: String,
            lastSeenAt: Instant,
        ): Device? {
            val current = findById(accountId, deviceId) ?: return null
            return current
                .copy(
                    refreshTokenHash = refreshTokenHash,
                    lastSeenAt = lastSeenAt,
                    updatedAt = lastSeenAt,
                ).also { devices[deviceId] = it }
        }

        override suspend fun rotateRefreshToken(command: RefreshRotationCommand): RefreshRotationResult {
            val existing =
                findById(command.accountId, command.deviceId)
                    ?: return RefreshRotationResult.NotFoundOrMismatch
            return when {
                command.matchesPresentedHash(existing.refreshTokenHash) -> {
                    val updated =
                        existing.copy(
                            refreshTokenHash = command.newRefreshTokenHash,
                            previousRefreshTokenHash = existing.refreshTokenHash,
                            previousRefreshTokenExpiresAt = command.graceWindowExpiresAt,
                            lastSeenAt = command.now,
                            updatedAt = command.now,
                        )
                    devices[existing.id] = updated
                    RefreshRotationResult.Rotated(updated)
                }

                existing.previousRefreshTokenHash != null &&
                    command.matchesPresentedHash(existing.previousRefreshTokenHash) -> {
                    val expiry = existing.previousRefreshTokenExpiresAt
                    if (expiry != null && command.now < expiry) {
                        val updated =
                            existing.copy(
                                refreshTokenHash = command.newRefreshTokenHash,
                                lastSeenAt = command.now,
                                updatedAt = command.now,
                            )
                        devices[existing.id] = updated
                        RefreshRotationResult.Rotated(updated)
                    } else {
                        devices.remove(existing.id)
                        RefreshRotationResult.ReusedRevoked
                    }
                }

                else -> {
                    RefreshRotationResult.NotFoundOrMismatch
                }
            }
        }

        override suspend fun delete(
            accountId: UUID,
            deviceId: UUID,
        ): Boolean {
            val existing = findById(accountId, deviceId) ?: return false
            devices.remove(existing.id)
            return true
        }
    }

    private fun testDependencies(
        clock: () -> Instant = { Instant.parse("2026-06-01T12:00:00Z") },
        rateLimiters: AccountRateLimiters = AccountRateLimiters.defaults(),
        includeAuthService: Boolean = true,
    ): Pair<AppDependencies, InMemoryAccountsAndDevices> {
        val store = InMemoryAccountsAndDevices()
        val tokenService = TokenService.fromConfig(config, clock = clock)
        val authService =
            if (includeAuthService) {
                AccountAuthService(
                    accountRepository = store,
                    deviceRepository = store,
                    tokenService = tokenService,
                    clock = clock,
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
            )
        return deps to store
    }

    @Test
    fun `POST accounts creates account and device, stores only hashed token, and returns 201 OpenSpec schema`() =
        testApplication {
            val now = Instant.parse("2026-06-01T12:00:00Z")
            val (deps, store) = testDependencies(clock = { now })
            application { module(deps) }

            val rootLogger = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
            val appender = ListAppender<ILoggingEvent>().apply { start() }
            rootLogger.addAppender(appender)
            try {
                val rawClientIp = "203.0.113.42"
                val response =
                    client.post("/v1/accounts") {
                        header(HttpHeaders.XForwardedFor, "$rawClientIp, 10.0.0.1")
                        header(CorrelationId.HEADER_NAME, "acct-create-1")
                    }

                assertThat(response.status).isEqualTo(HttpStatusCode.Created)
                val auth = deps.json.decodeFromString<AuthTokensResponse>(response.bodyAsText())
                assertThat(auth.tokenType).isEqualTo("Bearer")
                assertThat(auth.expiresAt).isEqualTo((now + 15.minutes).toString())
                assertThat(auth.refreshToken).startsWith("tmp_rt_${auth.accountId}_${auth.deviceId}_")
                assertThat(auth.toString()).doesNotContain(auth.accessToken)
                assertThat(auth.toString()).doesNotContain(auth.refreshToken)

                val storedDevice = checkNotNull(store.devices[UUID.fromString(auth.deviceId)])
                assertThat(storedDevice.refreshTokenHash).isNotEqualTo(auth.refreshToken)
                assertThat(storedDevice.previousRefreshTokenHash).isNull()

                for (event in appender.list) {
                    assertThat(event.formattedMessage).doesNotContain(rawClientIp)
                    assertThat(event.formattedMessage).doesNotContain(auth.accessToken)
                    assertThat(event.formattedMessage).doesNotContain(auth.refreshToken)
                    assertThat(event.formattedMessage).doesNotContain(storedDevice.refreshTokenHash)
                }
            } finally {
                rootLogger.detachAppender(appender)
                appender.stop()
            }
        }

    @Test
    fun `POST auth refresh handles rotation, 5m grace retry, post-grace revocation, and malformed tokens`() =
        testApplication {
            var now = Instant.parse("2026-06-01T12:00:00Z")
            val (deps, store) = testDependencies(clock = { now })
            application { module(deps) }

            val created = createAccount(client, deps.json)
            val malformed = postRefresh(client, deps.json, "bad")
            assertThat(malformed.status).isEqualTo(HttpStatusCode.Unauthorized)
            assertThat(deps.json.decodeFromString<ProblemDetails>(malformed.bodyAsText()).code)
                .isEqualTo(ErrorCode.UNAUTHORIZED)

            now += 1.minutes
            val rotated1 = postRefresh(client, deps.json, created.refreshToken)
            assertThat(rotated1.status).isEqualTo(HttpStatusCode.OK)
            val tokens1 = deps.json.decodeFromString<AuthTokensResponse>(rotated1.bodyAsText())
            assertThat(tokens1.refreshToken).isNotEqualTo(created.refreshToken)

            now += 4.minutes
            val graceRetry = postRefresh(client, deps.json, created.refreshToken)
            assertThat(graceRetry.status).isEqualTo(HttpStatusCode.OK)
            val tokens2 = deps.json.decodeFromString<AuthTokensResponse>(graceRetry.bodyAsText())
            assertThat(tokens2.refreshToken).isNotEqualTo(tokens1.refreshToken)

            val storedAfterGrace = checkNotNull(store.devices[UUID.fromString(created.deviceId)])
            assertThat(storedAfterGrace.previousRefreshTokenExpiresAt)
                .isEqualTo(Instant.parse("2026-06-01T12:06:00Z"))

            now += 1.minutes
            assertThat(postRefresh(client, deps.json, created.refreshToken).status)
                .isEqualTo(HttpStatusCode.Unauthorized)
            assertThat(store.devices[UUID.fromString(created.deviceId)]).isNull()
            assertThat(postRefresh(client, deps.json, tokens2.refreshToken).status)
                .isEqualTo(HttpStatusCode.Unauthorized)
        }

    @Test
    fun `GET and DELETE account devices enforce JWT auth, device existence, UUID validation, and ownership`() =
        testApplication {
            val now = Instant.parse("2026-06-01T12:00:00Z")
            val (deps, store) = testDependencies(clock = { now })
            application { module(deps) }

            val unauth = client.get("/v1/account/devices")
            assertThat(unauth.status).isEqualTo(HttpStatusCode.Unauthorized)
            assertThat(unauth.contentType()?.withoutParameters()).isEqualTo(ContentType.Application.ProblemJson)
            assertThat(deps.json.decodeFromString<ProblemDetails>(unauth.bodyAsText()).code)
                .isEqualTo(ErrorCode.UNAUTHORIZED)

            val accountA = createAccount(client, deps.json)
            val accountB = createAccount(client, deps.json)
            val secondDeviceId = UUID.randomUUID()
            store.register(UUID.fromString(accountA.accountId), "hash-device-2", secondDeviceId, now + 10.seconds)

            val listResponse = getDevices(client, accountA.accessToken)
            assertThat(listResponse.status).isEqualTo(HttpStatusCode.OK)
            val listBody = listResponse.bodyAsText()
            assertThat(listBody).doesNotContain("refreshTokenHash")
            assertThat(listBody).doesNotContain("hash-device-2")
            val devices = deps.json.decodeFromString<DeviceListResponse>(listBody).devices
            assertThat(devices).hasSize(2)
            assertThat(devices.first { it.id == accountA.deviceId }.isCurrent).isTrue()
            assertThat(devices.first { it.id == secondDeviceId.toString() }.isCurrent).isFalse()

            val invalidUuid = deleteDevice(client, accountA.accessToken, "not-a-uuid")
            assertThat(invalidUuid.status).isEqualTo(HttpStatusCode.BadRequest)
            assertThat(deps.json.decodeFromString<ProblemDetails>(invalidUuid.bodyAsText()).code)
                .isEqualTo(ErrorCode.INVALID_REQUEST)

            assertThat(deleteDevice(client, accountA.accessToken, accountB.deviceId).status)
                .isEqualTo(HttpStatusCode.NotFound)
            assertThat(deleteDevice(client, accountA.accessToken, secondDeviceId.toString()).status)
                .isEqualTo(HttpStatusCode.NoContent)
            assertThat(deleteDevice(client, accountA.accessToken, accountA.deviceId).status)
                .isEqualTo(HttpStatusCode.NoContent)
            assertThat(getDevices(client, accountA.accessToken).status)
                .isEqualTo(HttpStatusCode.Unauthorized)
        }

    @Test
    fun `rate limiters enforce 429 ProblemDetails and Retry-After on create, refresh, and delete`() =
        testApplication {
            val now = Instant.parse("2026-06-01T12:00:00Z")
            val tightLimiters =
                AccountRateLimiters(
                    accountCreate = RollingWindowRateLimiter(1, 60.seconds, nowProvider = { now }),
                    tokenRefresh = RollingWindowRateLimiter(1, 60.seconds, nowProvider = { now }),
                    deviceRevoke = RollingWindowRateLimiter(1, 60.seconds, nowProvider = { now }),
                )
            val (deps, _) = testDependencies(clock = { now }, rateLimiters = tightLimiters)
            application { module(deps) }

            val createOk = client.post("/v1/accounts") { header(HttpHeaders.XForwardedFor, "198.51.100.1") }
            assertThat(createOk.status).isEqualTo(HttpStatusCode.Created)
            val auth = deps.json.decodeFromString<AuthTokensResponse>(createOk.bodyAsText())

            val createLimited =
                client.post("/v1/accounts") {
                    header(HttpHeaders.XForwardedFor, "198.51.100.1")
                    header(CorrelationId.HEADER_NAME, "rl-create-1")
                }
            assertThat(createLimited.status).isEqualTo(HttpStatusCode.TooManyRequests)
            assertThat(createLimited.headers[HttpHeaders.RetryAfter]).isEqualTo("60")
            val createProblem = deps.json.decodeFromString<ProblemDetails>(createLimited.bodyAsText())
            assertThat(createProblem.code).isEqualTo(ErrorCode.RATE_LIMITED)
            assertThat(createProblem.retryable).isTrue()
            assertThat(createProblem.correlationId).isEqualTo("rl-create-1")

            assertThat(postRefresh(client, deps.json, auth.refreshToken, "198.51.100.1").status)
                .isEqualTo(HttpStatusCode.OK)
            assertThat(postRefresh(client, deps.json, auth.refreshToken, "198.51.100.1").status)
                .isEqualTo(HttpStatusCode.TooManyRequests)

            assertThat(deleteDevice(client, auth.accessToken, UUID.randomUUID().toString(), "198.51.100.2").status)
                .isEqualTo(HttpStatusCode.NotFound)
            assertThat(deleteDevice(client, auth.accessToken, UUID.randomUUID().toString(), "198.51.100.3").status)
                .isEqualTo(HttpStatusCode.TooManyRequests)
        }

    @Test
    fun `unconfigured accountAuthService returns 503 ProblemDetails`() =
        testApplication {
            val (deps, _) = testDependencies(includeAuthService = false)
            application { module(deps) }

            val response = client.post("/v1/accounts")
            assertThat(response.status).isEqualTo(HttpStatusCode.ServiceUnavailable)
            assertThat(deps.json.decodeFromString<ProblemDetails>(response.bodyAsText()).code)
                .isEqualTo(ErrorCode.SERVICE_UNAVAILABLE)
        }

    @Test
    fun `AppDependencies withDatabase wires AccountAuthService alongside readiness check`() {
        val dbClient = io.mockk.mockk<com.mandrecode.tempo.backend.core.db.DatabaseClient>(relaxed = true)
        val healthCheck =
            com.mandrecode.tempo.backend.core.db
                .DatabaseHealthCheck(dbClient)
        val wired =
            AppDependencies.withDatabase(
                config = config,
                databaseClient = dbClient,
                databaseHealthCheck = healthCheck,
            )
        assertThat(wired.accountAuthService).isNotNull()
    }

    private suspend fun createAccount(
        httpClient: HttpClient,
        json: Json,
    ): AuthTokensResponse = json.decodeFromString(httpClient.post("/v1/accounts").bodyAsText())

    private suspend fun postRefresh(
        httpClient: HttpClient,
        json: Json,
        refreshToken: String,
        forwardedFor: String? = null,
    ): HttpResponse =
        httpClient.post("/v1/auth/refresh") {
            forwardedFor?.let { header(HttpHeaders.XForwardedFor, it) }
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(RefreshTokenRequest.serializer(), RefreshTokenRequest(refreshToken)))
        }

    private suspend fun getDevices(
        httpClient: HttpClient,
        accessToken: String,
    ): HttpResponse =
        httpClient.get("/v1/account/devices") {
            header(HttpHeaders.Authorization, "Bearer $accessToken")
        }

    private suspend fun deleteDevice(
        httpClient: HttpClient,
        accessToken: String,
        deviceId: String,
        forwardedFor: String? = null,
    ): HttpResponse =
        httpClient.delete("/v1/account/devices/$deviceId") {
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            forwardedFor?.let { header(HttpHeaders.XForwardedFor, it) }
        }
}
