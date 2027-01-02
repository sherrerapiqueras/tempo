package com.mandrecode.tempo.backend.core.http

import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.observability.CorrelationId
import com.mandrecode.tempo.backend.features.accounts.auth.DevicePrincipal
import com.mandrecode.tempo.backend.features.accounts.routes.AUTH_SCHEME_BEARER
import com.mandrecode.tempo.backend.features.accounts.routes.accountDeletionWebRoutes
import com.mandrecode.tempo.backend.features.accounts.routes.accountRoutes
import com.mandrecode.tempo.backend.features.health.routes.healthRoutes
import com.mandrecode.tempo.backend.features.sharing.routes.inviteRoutes
import com.mandrecode.tempo.backend.features.sharing.routes.inviteWebRoutes
import com.mandrecode.tempo.backend.features.sharing.routes.sharingRoutes
import com.mandrecode.tempo.backend.features.sync.routes.syncRoutes
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.bearer
import io.ktor.server.plugins.callid.CallId
import io.ktor.server.plugins.callid.callId
import io.ktor.server.plugins.callid.callIdMdc
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.calllogging.processingTimeMillis
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.routing.routing
import org.slf4j.event.Level

fun Application.installCorePlugins(dependencies: AppDependencies) {
    install(CallId) {
        retrieve { call ->
            CorrelationId.sanitizeOrNull(call.request.headers[CorrelationId.HEADER_NAME])
        }
        generate {
            CorrelationId.generate()
        }
        verify { callId ->
            CorrelationId.isValid(callId)
        }
        replyToHeader(CorrelationId.HEADER_NAME)
    }

    install(CallLogging) {
        level = Level.INFO
        callIdMdc(CorrelationId.MDC_KEY)
        // Log method, path without query parameters, status, duration, and correlationId only.
        // Never log query strings, request/response bodies, tokens, credentials, or user content.
        format { call ->
            formatHttpCallLog(
                method = call.request.httpMethod.value,
                path = call.request.path(),
                statusCode = call.response.status()?.value,
                durationMs = call.processingTimeMillis(),
                correlationId = call.callId,
            )
        }
    }

    install(ContentNegotiation) {
        json(dependencies.json)
    }

    install(Authentication) {
        bearer(AUTH_SCHEME_BEARER) {
            authenticate { credential ->
                dependencies.tokenService
                    .verifyAccessToken(credential.token)
                    ?.let { claims ->
                        DevicePrincipal(
                            accountId = claims.accountId,
                            deviceId = claims.deviceId,
                        )
                    }
            }
        }
    }

    installErrorHandling(dependencies.json)
}

internal fun formatHttpCallLog(
    method: String,
    path: String,
    statusCode: Int?,
    durationMs: Long,
    correlationId: String?,
): String = "$method $path -> ${statusCode ?: 0} (${durationMs}ms) ${CorrelationId.MDC_KEY}=${correlationId ?: "none"}"

fun Application.configureRouting(dependencies: AppDependencies) {
    routing {
        healthRoutes(
            readinessCheck = dependencies.readinessCheck,
            readinessTimeout = dependencies.config.readinessTimeout,
        )
        accountRoutes(
            accountAuthService = dependencies.accountAuthService,
            accountLinkingService = dependencies.accountLinkingService,
            accountLifecycleService = dependencies.accountLifecycleService,
            rateLimiters = dependencies.rateLimiters,
        )
        accountDeletionWebRoutes(
            accountLifecycleService = dependencies.accountLifecycleService,
            googleWebClientId = dependencies.config.googleWebClientId,
            isLocalEnvironment = dependencies.config.environment.isLocal,
            authTokenPepper = dependencies.config.authTokenPepper,
            rateLimiters = dependencies.rateLimiters,
        )
        syncRoutes(
            syncService = dependencies.syncService,
            rateLimiters = dependencies.syncRateLimiters,
        )
        sharingRoutes(
            sharingService = dependencies.sharingService,
            rateLimiters = dependencies.sharingRateLimiters,
        )
        inviteRoutes(
            inviteService = dependencies.inviteService,
            rateLimiters = dependencies.inviteRateLimiters,
        )
        inviteWebRoutes(
            config = dependencies.config,
            rateLimiters = dependencies.inviteRateLimiters,
        )
    }
}
