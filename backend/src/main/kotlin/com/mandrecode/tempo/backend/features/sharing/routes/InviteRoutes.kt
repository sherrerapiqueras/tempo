package com.mandrecode.tempo.backend.features.sharing.routes

import com.mandrecode.tempo.backend.core.http.ServiceUnavailableException
import com.mandrecode.tempo.backend.core.http.UnauthorizedException
import com.mandrecode.tempo.backend.core.http.clientIpRateLimitKey
import com.mandrecode.tempo.backend.core.http.enforceRateLimit
import com.mandrecode.tempo.backend.features.accounts.auth.DevicePrincipal
import com.mandrecode.tempo.backend.features.accounts.routes.AUTH_SCHEME_BEARER
import com.mandrecode.tempo.backend.features.sharing.application.InviteRateLimiters
import com.mandrecode.tempo.backend.features.sharing.application.InviteService
import com.mandrecode.tempo.backend.features.sharing.dto.CreateCategoryInviteRequestDto
import com.mandrecode.tempo.backend.features.sharing.dto.InviteTokenRequestDto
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

private const val INVITE_SERVICE_UNAVAILABLE_DETAIL = "Invite service is not configured."

fun Route.inviteRoutes(
    inviteService: InviteService?,
    rateLimiters: InviteRateLimiters,
) {
    post("/v1/invites/preview") {
        enforceRateLimit(rateLimiters.preview, call.clientIpRateLimitKey(rateLimiters.ipHasher))
        val service = requireInviteService(inviteService)
        val request = call.receive<InviteTokenRequestDto>()
        val response = service.previewInvite(request)
        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.respond(HttpStatusCode.OK, response)
    }

    authenticate(AUTH_SCHEME_BEARER) {
        post("/v1/categories/{categoryUid}/invites") {
            val principal = call.requireInvitePrincipal()
            enforceRateLimit(rateLimiters.write, principal.accountId.toString())
            val service = requireInviteService(inviteService)
            val categoryUid = call.requireUuidParam("categoryUid")
            val request = call.receive<CreateCategoryInviteRequestDto>()
            val response = service.createInvite(principal, categoryUid, request)
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.respond(HttpStatusCode.Created, response)
        }

        get("/v1/categories/{categoryUid}/invites") {
            val principal = call.requireInvitePrincipal()
            enforceRateLimit(rateLimiters.read, principal.accountId.toString())
            val service = requireInviteService(inviteService)
            val categoryUid = call.requireUuidParam("categoryUid")
            val response = service.listInvites(principal, categoryUid)
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.respond(HttpStatusCode.OK, response)
        }

        delete("/v1/categories/{categoryUid}/invites/{inviteId}") {
            val principal = call.requireInvitePrincipal()
            enforceRateLimit(rateLimiters.write, principal.accountId.toString())
            val service = requireInviteService(inviteService)
            val categoryUid = call.requireUuidParam("categoryUid")
            val inviteId = call.requireUuidParam("inviteId")
            service.revokeInvite(principal, categoryUid, inviteId)
            call.respond(HttpStatusCode.NoContent)
        }

        post("/v1/invites/redeem") {
            val principal = call.requireInvitePrincipal()
            enforceRateLimit(rateLimiters.redeemAccount, principal.accountId.toString())
            enforceRateLimit(rateLimiters.redeemIp, call.clientIpRateLimitKey(rateLimiters.ipHasher))
            val service = requireInviteService(inviteService)
            val request = call.receive<InviteTokenRequestDto>()
            val response = service.redeemInvite(principal, request)
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.respond(HttpStatusCode.OK, response)
        }
    }
}

private fun requireInviteService(service: InviteService?): InviteService =
    service ?: throw ServiceUnavailableException(INVITE_SERVICE_UNAVAILABLE_DETAIL)

private fun ApplicationCall.requireInvitePrincipal(): DevicePrincipal =
    principal<DevicePrincipal>()
        ?: throw UnauthorizedException()
