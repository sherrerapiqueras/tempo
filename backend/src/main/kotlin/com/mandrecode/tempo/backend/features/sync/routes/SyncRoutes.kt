package com.mandrecode.tempo.backend.features.sync.routes

import com.mandrecode.tempo.backend.core.http.InvalidRequestException
import com.mandrecode.tempo.backend.core.http.ServiceUnavailableException
import com.mandrecode.tempo.backend.core.http.UnauthorizedException
import com.mandrecode.tempo.backend.core.http.enforceRateLimit
import com.mandrecode.tempo.backend.features.accounts.auth.DevicePrincipal
import com.mandrecode.tempo.backend.features.accounts.routes.AUTH_SCHEME_BEARER
import com.mandrecode.tempo.backend.features.sync.application.SyncRateLimiters
import com.mandrecode.tempo.backend.features.sync.application.SyncService
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.principal
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.utils.io.readBuffer
import kotlinx.io.readByteArray

private const val SYNC_SERVICE_UNAVAILABLE_DETAIL = "Sync service is not configured."

private data class PullQueryParams(
    val cursor: String?,
    val limit: Int,
    val fullResync: Boolean,
)

fun Route.syncRoutes(
    syncService: SyncService?,
    rateLimiters: SyncRateLimiters,
) {
    authenticate(AUTH_SCHEME_BEARER) {
        get("/v1/sync/pull") {
            val principal = call.requireSyncPrincipal()
            enforceRateLimit(rateLimiters.syncPull, principal.accountId.toString())
            val service = requireSyncService(syncService)
            val params = parsePullQueryParams(call.request.queryParameters)
            val response =
                service.pull(
                    principal = principal,
                    cursorRaw = params.cursor,
                    limit = params.limit,
                    fullResync = params.fullResync,
                )
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.respond(HttpStatusCode.OK, response)
        }

        post("/v1/sync/push") {
            val principal = call.requireSyncPrincipal()
            enforceRateLimit(rateLimiters.syncPush, principal.accountId.toString())
            val service = requireSyncService(syncService)
            val rawBody = call.readBoundedBytes(SyncConstants.MAX_PUSH_BODY_BYTES)
            val response = service.push(principal = principal, rawBodyBytes = rawBody)
            call.response.header(HttpHeaders.CacheControl, "no-store")
            call.respond(HttpStatusCode.OK, response)
        }
    }
}

private fun parsePullQueryParams(params: Parameters): PullQueryParams {
    val cursorRaw = params["cursor"]
    val maxCursor = SyncConstants.MAX_CURSOR_LENGTH
    if (cursorRaw != null && (cursorRaw.isEmpty() || cursorRaw.length > maxCursor)) {
        throw InvalidRequestException("Query parameter 'cursor' must be 1..$maxCursor chars.")
    }
    val limitRaw = params["limit"]
    val limit =
        if (limitRaw == null) {
            SyncConstants.DEFAULT_PULL_LIMIT
        } else {
            limitRaw.toIntOrNull()
                ?: throw InvalidRequestException("Query parameter 'limit' must be an integer.")
        }
    val fullResync = parseBooleanQueryParam(params["fullResync"])
    return PullQueryParams(cursor = cursorRaw, limit = limit, fullResync = fullResync)
}

private fun parseBooleanQueryParam(raw: String?): Boolean =
    when (raw?.lowercase()) {
        null, "false" -> false
        "true" -> true
        else -> throw InvalidRequestException("Query parameter 'fullResync' must be true or false.")
    }

private suspend fun ApplicationCall.readBoundedBytes(maxBytes: Int): ByteArray {
    val contentLength = request.headers[HttpHeaders.ContentLength]?.toLongOrNull()
    if (contentLength != null && contentLength > maxBytes.toLong()) {
        throw InvalidRequestException("Request body exceeds the maximum size of $maxBytes bytes.")
    }
    val bytes = receiveChannel().readBuffer((maxBytes + 1).toLong()).readByteArray()
    if (bytes.size > maxBytes) {
        throw InvalidRequestException("Request body exceeds the maximum size of $maxBytes bytes.")
    }
    return bytes
}

private fun requireSyncService(syncService: SyncService?): SyncService =
    syncService ?: throw ServiceUnavailableException(SYNC_SERVICE_UNAVAILABLE_DETAIL)

private fun ApplicationCall.requireSyncPrincipal(): DevicePrincipal {
    val principal = principal<DevicePrincipal>()
    return principal ?: throw UnauthorizedException()
}
