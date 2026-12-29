package com.mandrecode.tempo.backend.features.accounts.routes

import com.mandrecode.tempo.backend.core.http.AccountRateLimiters
import com.mandrecode.tempo.backend.core.http.InvalidRequestException
import com.mandrecode.tempo.backend.core.http.ServiceUnavailableException
import com.mandrecode.tempo.backend.core.http.UnauthorizedException
import com.mandrecode.tempo.backend.core.http.clientIpRateLimitKey
import com.mandrecode.tempo.backend.core.http.enforceRateLimit
import com.mandrecode.tempo.backend.features.accounts.auth.AccountAuthService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLifecycleService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLinkingService
import com.mandrecode.tempo.backend.features.accounts.auth.DevicePrincipal
import com.mandrecode.tempo.backend.features.accounts.dto.AccountExportResponse
import com.mandrecode.tempo.backend.features.accounts.dto.AccountLinkRequest
import com.mandrecode.tempo.backend.features.accounts.dto.RefreshTokenRequest
import com.mandrecode.tempo.backend.features.accounts.dto.SignInRequest
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.principal
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import java.util.UUID

const val AUTH_SCHEME_BEARER = "auth-bearer"

private const val DEVICE_ID_PARAM = "deviceId"
private const val ACCOUNT_SERVICE_UNAVAILABLE_DETAIL = "Account service is not configured."
private const val INVALID_DEVICE_ID_DETAIL = "The deviceId path parameter must be a valid UUID."

fun Route.accountRoutes(
    accountAuthService: AccountAuthService?,
    accountLinkingService: AccountLinkingService?,
    accountLifecycleService: AccountLifecycleService?,
    rateLimiters: AccountRateLimiters,
) {
    post("/v1/accounts") {
        val ipKey = call.clientIpRateLimitKey(rateLimiters.ipHasher)
        enforceRateLimit(rateLimiters.accountCreate, ipKey)
        val service = requireAuthService(accountAuthService)
        val response = service.createAnonymousAccount()
        call.respondNoStore(HttpStatusCode.Created, response)
    }

    post("/v1/auth/refresh") {
        val ipKey = call.clientIpRateLimitKey(rateLimiters.ipHasher)
        enforceRateLimit(rateLimiters.tokenRefresh, ipKey)
        val service = requireAuthService(accountAuthService)
        val request = call.receive<RefreshTokenRequest>()
        val response = service.refreshTokens(request.refreshToken)
        call.respondNoStore(HttpStatusCode.OK, response)
    }

    post("/v1/auth/sign-in") {
        val ipKey = call.clientIpRateLimitKey(rateLimiters.ipHasher)
        enforceRateLimit(rateLimiters.authSignIn, ipKey)
        val service = requireLinkingService(accountLinkingService)
        val request = call.receive<SignInRequest>()
        val response =
            service.signIn(
                providerRaw = request.provider,
                idToken = request.idToken,
                nonce = request.nonce,
            )
        call.respondNoStore(HttpStatusCode.OK, response)
    }

    authenticate(AUTH_SCHEME_BEARER) {
        authenticatedAccountRoutes(
            accountAuthService = accountAuthService,
            accountLinkingService = accountLinkingService,
            accountLifecycleService = accountLifecycleService,
            rateLimiters = rateLimiters,
        )
    }
}

private fun Route.authenticatedAccountRoutes(
    accountAuthService: AccountAuthService?,
    accountLinkingService: AccountLinkingService?,
    accountLifecycleService: AccountLifecycleService?,
    rateLimiters: AccountRateLimiters,
) {
    get("/v1/account") {
        val principal = call.requireDevicePrincipal()
        enforceRateLimit(rateLimiters.accountSummary, principal.accountId.toString())
        val service = requireLinkingService(accountLinkingService)
        val response = service.getAccountSummary(principal)
        call.respondNoStore(HttpStatusCode.OK, response)
    }

    get("/v1/account/export") {
        val principal = call.requireDevicePrincipal()
        enforceRateLimit(rateLimiters.accountExport, principal.accountId.toString())
        val service = requireLifecycleService(accountLifecycleService)
        val response = service.exportAccount(principal)
        call.response.header(
            HttpHeaders.ContentDisposition,
            "attachment; filename=\"${AccountExportResponse.EXPORT_FILENAME}\"",
        )
        call.response.header("X-Content-Type-Options", "nosniff")
        call.respondNoStore(HttpStatusCode.OK, response)
    }

    delete("/v1/account") {
        val principal = call.requireDevicePrincipal()
        enforceRateLimit(rateLimiters.accountDelete, principal.accountId.toString())
        val service = requireLifecycleService(accountLifecycleService)
        service.deleteAccount(principal)
        call.respond(HttpStatusCode.NoContent)
    }

    post("/v1/account/link") {
        val principal = call.requireDevicePrincipal()
        enforceRateLimit(rateLimiters.accountLink, principal.accountId.toString())
        val service = requireLinkingService(accountLinkingService)
        val request = call.receive<AccountLinkRequest>()
        val response =
            service.linkIdentity(
                principal = principal,
                providerRaw = request.provider,
                idToken = request.idToken,
                confirmMerge = request.confirmMerge,
                nonce = request.nonce,
            )
        call.respondNoStore(HttpStatusCode.OK, response)
    }

    get("/v1/account/devices") {
        val principal = call.requireDevicePrincipal()
        enforceRateLimit(rateLimiters.deviceList, principal.accountId.toString())
        val service = requireAuthService(accountAuthService)
        val response = service.listDevices(principal)
        call.respondNoStore(HttpStatusCode.OK, response)
    }

    delete("/v1/account/devices/{$DEVICE_ID_PARAM}") {
        val principal = call.requireDevicePrincipal()
        enforceRateLimit(rateLimiters.deviceRevoke, principal.accountId.toString())
        val service = requireAuthService(accountAuthService)
        val targetDeviceId = parseDeviceIdOrThrow(call.parameters[DEVICE_ID_PARAM])
        service.revokeDevice(principal = principal, targetDeviceId = targetDeviceId)
        call.respond(HttpStatusCode.NoContent)
    }
}

private fun requireAuthService(accountAuthService: AccountAuthService?): AccountAuthService =
    accountAuthService ?: throw ServiceUnavailableException(ACCOUNT_SERVICE_UNAVAILABLE_DETAIL)

private fun requireLinkingService(accountLinkingService: AccountLinkingService?): AccountLinkingService =
    accountLinkingService ?: throw ServiceUnavailableException(ACCOUNT_SERVICE_UNAVAILABLE_DETAIL)

private fun requireLifecycleService(accountLifecycleService: AccountLifecycleService?): AccountLifecycleService =
    accountLifecycleService ?: throw ServiceUnavailableException(ACCOUNT_SERVICE_UNAVAILABLE_DETAIL)

private suspend inline fun <reified T : Any> ApplicationCall.respondNoStore(
    status: HttpStatusCode,
    message: T,
) {
    response.header(HttpHeaders.CacheControl, "no-store")
    respond(status, message)
}

private fun ApplicationCall.requireDevicePrincipal(): DevicePrincipal {
    val principal = principal<DevicePrincipal>()
    return principal ?: throw UnauthorizedException()
}

private fun parseDeviceIdOrThrow(raw: String?): UUID {
    if (raw.isNullOrBlank()) {
        throw InvalidRequestException(INVALID_DEVICE_ID_DETAIL)
    }
    return try {
        UUID.fromString(raw)
    } catch (ex: IllegalArgumentException) {
        throw InvalidRequestException(detail = INVALID_DEVICE_ID_DETAIL, cause = ex)
    }
}
