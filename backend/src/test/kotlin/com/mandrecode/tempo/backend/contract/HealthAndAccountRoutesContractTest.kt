package com.mandrecode.tempo.backend.contract

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.http.AccountMergeRequiredException
import com.mandrecode.tempo.backend.core.http.ConflictException
import com.mandrecode.tempo.backend.core.http.FieldError
import com.mandrecode.tempo.backend.core.http.NotFoundException
import com.mandrecode.tempo.backend.core.http.UnauthorizedException
import com.mandrecode.tempo.backend.core.http.ValidationException
import com.mandrecode.tempo.backend.features.accounts.auth.AccountAuthService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLifecycleService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLinkingService
import com.mandrecode.tempo.backend.features.accounts.auth.TokenService
import com.mandrecode.tempo.backend.features.accounts.dto.AccountExportAccountDto
import com.mandrecode.tempo.backend.features.accounts.dto.AccountExportBackupDto
import com.mandrecode.tempo.backend.features.accounts.dto.AccountExportDeviceDto
import com.mandrecode.tempo.backend.features.accounts.dto.AccountExportResponse
import com.mandrecode.tempo.backend.features.accounts.dto.AccountLinkOutcome
import com.mandrecode.tempo.backend.features.accounts.dto.AccountLinkResponse
import com.mandrecode.tempo.backend.features.accounts.dto.AccountSummaryResponse
import com.mandrecode.tempo.backend.features.accounts.dto.AuthTokensResponse
import com.mandrecode.tempo.backend.features.accounts.dto.DeviceListResponse
import com.mandrecode.tempo.backend.features.accounts.dto.DeviceSummaryDto
import com.mandrecode.tempo.backend.features.health.ReadinessCheck
import com.mandrecode.tempo.backend.module
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.mockk.coEvery
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import org.junit.jupiter.api.Test
import java.util.UUID

class HealthAndAccountRoutesContractTest {
    private val validator = BackendContractValidator.validator
    private val config = AppConfig.localDefaults()
    private val tokenService = TokenService.fromConfig(config)
    private val accountId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val deviceId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val missingDeviceId = UUID.fromString("99999999-9999-4999-8999-999999999999")
    private val nowIso = "2026-07-21T10:05:00Z"

    private fun bearer(): String = "Bearer ${tokenService.issueAccessToken(accountId, deviceId).token}"

    private fun tokens(): AuthTokensResponse =
        AuthTokensResponse(
            accountId = accountId.toString(),
            deviceId = deviceId.toString(),
            accessToken = "header.payload.signature",
            refreshToken = "tmp_rt_secret_token",
            tokenType = "Bearer",
            expiresAt = nowIso,
        )

    @Test
    fun `health probes conform on 200 and 503`() =
        testApplication {
            var ready = true
            application {
                module(AppDependencies.default(config = config, readinessCheck = ReadinessCheck { ready }))
            }
            val live = client.get("/health/live")
            assertThat(live.status).isEqualTo(HttpStatusCode.OK)
            validator.assertValidResponse("/health/live", "GET", live.toContractSnapshot())
            val readyOk = client.get("/health/ready")
            assertThat(readyOk.status).isEqualTo(HttpStatusCode.OK)
            validator.assertValidResponse("/health/ready", "GET", readyOk.toContractSnapshot())
            ready = false
            val readyDown = client.get("/health/ready")
            assertThat(readyDown.status).isEqualTo(HttpStatusCode.ServiceUnavailable)
            validator.assertValidResponse("/health/ready", "GET", readyDown.toContractSnapshot())
        }

    @Test
    fun `account auth endpoints conform across 2xx and error statuses`() =
        testApplication {
            configureAccountApp()
            verifyAuthEndpoints()
        }

    @Test
    fun `account linking devices export and delete conform across 2xx and error statuses`() =
        testApplication {
            configureAccountApp()
            verifyLinkingAndLifecycleEndpoints()
        }

    private fun ApplicationTestBuilder.configureAccountApp() {
        val deps =
            AppDependencies.default(
                config = config,
                tokenService = tokenService,
                accountAuthService = mockAuthService(),
                accountLinkingService = mockLinkingService(),
                accountLifecycleService = mockLifecycleService(),
            )
        application { module(deps) }
    }

    private fun mockAuthService(): AccountAuthService =
        mockk<AccountAuthService>().also { auth ->
            coEvery { auth.createAnonymousAccount() } returns tokens()
            coEvery { auth.refreshTokens("ok-rt") } returns tokens()
            coEvery { auth.refreshTokens("bad-rt") } throws UnauthorizedException()
            coEvery { auth.listDevices(any()) } returns
                DeviceListResponse(listOf(DeviceSummaryDto(deviceId.toString(), nowIso, nowIso, isCurrent = true)))
            coEvery { auth.revokeDevice(any(), deviceId) } just runs
            coEvery { auth.revokeDevice(any(), missingDeviceId) } throws NotFoundException()
        }

    private fun mockLinkingService(): AccountLinkingService =
        mockk<AccountLinkingService>().also { linking ->
            coEvery { linking.signIn("google", "ok", null) } returns tokens()
            coEvery { linking.signIn("google", "missing", null) } throws NotFoundException()
            coEvery { linking.signIn("google", "invalid", null) } throws
                ValidationException(listOf(FieldError("idToken", "Invalid token.")))
            coEvery { linking.getAccountSummary(any()) } returns
                AccountSummaryResponse(accountId.toString(), nowIso, listOf("google"), 1)
            coEvery { linking.linkIdentity(any(), "google", "new", false, null) } returns
                AccountLinkResponse(AccountLinkOutcome.LINKED, accountId.toString(), listOf("google"))
            coEvery { linking.linkIdentity(any(), "google", "merge", false, null) } throws
                AccountMergeRequiredException()
            coEvery { linking.linkIdentity(any(), "google", "conflict", false, null) } throws ConflictException()
            coEvery { linking.linkIdentity(any(), "google", "switch", true, null) } returns
                AccountLinkResponse(
                    outcome = AccountLinkOutcome.SWITCHED,
                    accountId = accountId.toString(),
                    linkedProviders = listOf("google"),
                    deviceId = deviceId.toString(),
                    accessToken = "acc",
                    refreshToken = "ref",
                    tokenType = "Bearer",
                    expiresAt = nowIso,
                )
        }

    private fun mockLifecycleService(): AccountLifecycleService =
        mockk<AccountLifecycleService>().also { lifecycle ->
            coEvery { lifecycle.exportAccount(any()) } returns
                AccountExportResponse(
                    exportedAt = nowIso,
                    account = AccountExportAccountDto(accountId.toString(), nowIso, listOf("google")),
                    devices = listOf(AccountExportDeviceDto(deviceId.toString(), nowIso, nowIso)),
                    backup = AccountExportBackupDto(exportedAt = "2026-07-21T10:05:00"),
                )
            coEvery { lifecycle.deleteAccount(any()) } just runs
        }

    private suspend fun ApplicationTestBuilder.verifyAuthEndpoints() {
        val created = client.post("/v1/accounts")
        assertThat(created.status).isEqualTo(HttpStatusCode.Created)
        validator.assertValidResponse("/v1/accounts", "POST", created.toContractSnapshot())
        listOf(
            "ok-rt" to HttpStatusCode.OK,
            "bad-rt" to HttpStatusCode.Unauthorized,
        ).forEach { (rt, expectedStatus) ->
            val res =
                client.post("/v1/auth/refresh") {
                    contentType(ContentType.Application.Json)
                    setBody("""{"refreshToken":"$rt"}""")
                }
            assertThat(res.status).isEqualTo(expectedStatus)
            validator.assertValidResponse("/v1/auth/refresh", "POST", res.toContractSnapshot())
        }
        listOf(
            "ok" to HttpStatusCode.OK,
            "missing" to HttpStatusCode.NotFound,
            "invalid" to HttpStatusCode.UnprocessableEntity,
        ).forEach { (token, expectedStatus) ->
            val res =
                client.post("/v1/auth/sign-in") {
                    contentType(ContentType.Application.Json)
                    setBody("""{"provider":"google","idToken":"$token"}""")
                }
            assertThat(res.status).isEqualTo(expectedStatus)
            validator.assertValidResponse("/v1/auth/sign-in", "POST", res.toContractSnapshot())
        }
    }

    private suspend fun ApplicationTestBuilder.verifyLinkingAndLifecycleEndpoints() {
        val account = client.get("/v1/account") { header(HttpHeaders.Authorization, bearer()) }
        assertThat(account.status).isEqualTo(HttpStatusCode.OK)
        validator.assertValidResponse("/v1/account", "GET", account.toContractSnapshot())
        listOf(
            Triple("new", false, HttpStatusCode.OK),
            Triple("merge", false, HttpStatusCode.Conflict),
            Triple("conflict", false, HttpStatusCode.Conflict),
            Triple("switch", true, HttpStatusCode.OK),
        ).forEach { (tok, confirm, expectedStatus) ->
            val res =
                client.post("/v1/account/link") {
                    header(HttpHeaders.Authorization, bearer())
                    contentType(ContentType.Application.Json)
                    setBody("""{"provider":"google","idToken":"$tok","confirmMerge":$confirm}""")
                }
            assertThat(res.status).isEqualTo(expectedStatus)
            validator.assertValidResponse("/v1/account/link", "POST", res.toContractSnapshot())
        }
        val devices = client.get("/v1/account/devices") { header(HttpHeaders.Authorization, bearer()) }
        assertThat(devices.status).isEqualTo(HttpStatusCode.OK)
        validator.assertValidResponse("/v1/account/devices", "GET", devices.toContractSnapshot())
        listOf(
            deviceId.toString() to HttpStatusCode.NoContent,
            "not-a-uuid" to HttpStatusCode.BadRequest,
            missingDeviceId.toString() to HttpStatusCode.NotFound,
        ).forEach { (id, expectedStatus) ->
            val res = client.delete("/v1/account/devices/$id") { header(HttpHeaders.Authorization, bearer()) }
            assertThat(res.status).isEqualTo(expectedStatus)
            validator.assertValidResponse("/v1/account/devices/{deviceId}", "DELETE", res.toContractSnapshot())
        }
        val export = client.get("/v1/account/export") { header(HttpHeaders.Authorization, bearer()) }
        assertThat(export.status).isEqualTo(HttpStatusCode.OK)
        validator.assertValidResponse("/v1/account/export", "GET", export.toContractSnapshot())
        val deleted = client.delete("/v1/account") { header(HttpHeaders.Authorization, bearer()) }
        assertThat(deleted.status).isEqualTo(HttpStatusCode.NoContent)
        validator.assertValidResponse("/v1/account", "DELETE", deleted.toContractSnapshot())
    }
}
