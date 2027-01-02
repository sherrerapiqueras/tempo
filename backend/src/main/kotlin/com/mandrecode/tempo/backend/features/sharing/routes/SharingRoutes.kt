package com.mandrecode.tempo.backend.features.sharing.routes

import com.mandrecode.tempo.backend.core.http.InvalidRequestException
import com.mandrecode.tempo.backend.core.http.ServiceUnavailableException
import com.mandrecode.tempo.backend.core.http.UnauthorizedException
import com.mandrecode.tempo.backend.core.http.enforceRateLimit
import com.mandrecode.tempo.backend.features.accounts.auth.DevicePrincipal
import com.mandrecode.tempo.backend.features.accounts.routes.AUTH_SCHEME_BEARER
import com.mandrecode.tempo.backend.features.sharing.application.SharingRateLimiters
import com.mandrecode.tempo.backend.features.sharing.application.SharingService
import com.mandrecode.tempo.backend.features.sharing.dto.ShareCategoryRequestDto
import com.mandrecode.tempo.backend.features.sharing.dto.UpdateMemberRoleRequestDto
import com.mandrecode.tempo.backend.features.sync.domain.service.SyncPatchValidator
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
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import java.util.UUID

private const val SHARING_SERVICE_UNAVAILABLE_DETAIL = "Sharing service is not configured."

fun Route.sharingRoutes(
    sharingService: SharingService?,
    rateLimiters: SharingRateLimiters,
) {
    authenticate(AUTH_SCHEME_BEARER) {
        post("/v1/categories/{categoryUid}/share") {
            val principal = call.requireSharingPrincipal()
            enforceRateLimit(rateLimiters.write, principal.accountId.toString())
            val service = requireSharingService(sharingService)
            val categoryUid = call.requireUuidParam("categoryUid")
            val request = call.receive<ShareCategoryRequestDto>()
            val response = service.shareCategory(principal, categoryUid, request)
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.respond(HttpStatusCode.OK, response)
        }

        delete("/v1/categories/{categoryUid}/share") {
            val principal = call.requireSharingPrincipal()
            enforceRateLimit(rateLimiters.write, principal.accountId.toString())
            val service = requireSharingService(sharingService)
            val categoryUid = call.requireUuidParam("categoryUid")
            service.unshareCategory(principal, categoryUid)
            call.respond(HttpStatusCode.NoContent)
        }

        get("/v1/categories/{categoryUid}/members") {
            val principal = call.requireSharingPrincipal()
            enforceRateLimit(rateLimiters.read, principal.accountId.toString())
            val service = requireSharingService(sharingService)
            val categoryUid = call.requireUuidParam("categoryUid")
            val response = service.listMembers(principal, categoryUid)
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.respond(HttpStatusCode.OK, response)
        }

        patch("/v1/categories/{categoryUid}/members/{accountId}") {
            val principal = call.requireSharingPrincipal()
            enforceRateLimit(rateLimiters.write, principal.accountId.toString())
            val service = requireSharingService(sharingService)
            val categoryUid = call.requireUuidParam("categoryUid")
            val targetAccountId = call.requireUuidParam("accountId")
            val request = call.receive<UpdateMemberRoleRequestDto>()
            val response = service.updateMemberRole(principal, categoryUid, targetAccountId, request)
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.respond(HttpStatusCode.OK, response)
        }

        delete("/v1/categories/{categoryUid}/members/{accountId}") {
            val principal = call.requireSharingPrincipal()
            enforceRateLimit(rateLimiters.write, principal.accountId.toString())
            val service = requireSharingService(sharingService)
            val categoryUid = call.requireUuidParam("categoryUid")
            val targetAccountId = call.requireUuidParam("accountId")
            service.removeMember(principal, categoryUid, targetAccountId)
            call.respond(HttpStatusCode.NoContent)
        }

        post("/v1/categories/{categoryUid}/leave") {
            val principal = call.requireSharingPrincipal()
            enforceRateLimit(rateLimiters.write, principal.accountId.toString())
            val service = requireSharingService(sharingService)
            val categoryUid = call.requireUuidParam("categoryUid")
            service.leaveCategory(principal, categoryUid)
            call.respond(HttpStatusCode.NoContent)
        }
    }
}

internal fun ApplicationCall.requireUuidParam(name: String): UUID {
    val raw = parameters[name]
    return raw?.let(SyncPatchValidator::parseUuid)
        ?: throw InvalidRequestException("Path parameter '$name' must be a valid UUID.")
}

private fun requireSharingService(service: SharingService?): SharingService =
    service ?: throw ServiceUnavailableException(SHARING_SERVICE_UNAVAILABLE_DETAIL)

private fun ApplicationCall.requireSharingPrincipal(): DevicePrincipal =
    principal<DevicePrincipal>()
        ?: throw UnauthorizedException()
