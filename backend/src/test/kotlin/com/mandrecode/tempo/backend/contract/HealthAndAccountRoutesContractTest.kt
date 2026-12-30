package com.mandrecode.tempo.backend.contract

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
            validator.assertValidResponse("/health/live", "GET", client.get("/health/live").toContractSnapshot())
            validator.assertValidResponse("/health/ready", "GET", client.get("/health/ready").toContractSnapshot())
            ready = false
            validator.assertValidResponse("/health/ready", "GET", client.get("/health/ready").toContractSnapshot())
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
        validator.assertValidResponse("/v1/accounts", "POST", client.post("/v1/accounts").toContractSnapshot())
        listOf("ok-rt", "bad-rt").forEach { rt ->
            val res =
                client.post("/v1/auth/refresh") {
                    contentType(ContentType.Application.Json)
                    setBody("""{"refreshToken":"$rt"}""")
                }
            validator.assertValidResponse("/v1/auth/refresh", "POST", res.toContractSnapshot())
        }
        listOf("ok", "missing", "invalid").forEach { token ->
            val res =
                client.post("/v1/auth/sign-in") {
                    contentType(ContentType.Application.Json)
                    setBody("""{"provider":"google","idToken":"$token"}""")
                }
            validator.assertValidResponse("/v1/auth/sign-in", "POST", res.toContractSnapshot())
        }
    }

    private suspend fun ApplicationTestBuilder.verifyLinkingAndLifecycleEndpoints() {
        validator.assertValidResponse(
            "/v1/account",
            "GET",
            client.get("/v1/account") { header(HttpHeaders.Authorization, bearer()) }.toContractSnapshot(),
        )
        listOf("new" to false, "merge" to false, "conflict" to false, "switch" to true).forEach { (tok, confirm) ->
            val res =
                client.post("/v1/account/link") {
                    header(HttpHeaders.Authorization, bearer())
                    contentType(ContentType.Application.Json)
                    setBody("""{"provider":"google","idToken":"$tok","confirmMerge":$confirm}""")
                }
            validator.assertValidResponse("/v1/account/link", "POST", res.toContractSnapshot())
        }
        validator.assertValidResponse(
            "/v1/account/devices",
            "GET",
            client.get("/v1/account/devices") { header(HttpHeaders.Authorization, bearer()) }.toContractSnapshot(),
        )
        listOf(deviceId.toString(), "not-a-uuid", missingDeviceId.toString()).forEach { id ->
            val res = client.delete("/v1/account/devices/$id") { header(HttpHeaders.Authorization, bearer()) }
            validator.assertValidResponse("/v1/account/devices/{deviceId}", "DELETE", res.toContractSnapshot())
        }
        validator.assertValidResponse(
            "/v1/account/export",
            "GET",
            client.get("/v1/account/export") { header(HttpHeaders.Authorization, bearer()) }.toContractSnapshot(),
        )
        validator.assertValidResponse(
            "/v1/account",
            "DELETE",
            client.delete("/v1/account") { header(HttpHeaders.Authorization, bearer()) }.toContractSnapshot(),
        )
    }
}
