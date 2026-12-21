package com.mandrecode.tempo.backend.features.health.routes

import com.mandrecode.tempo.backend.core.http.ServiceUnavailableException
import com.mandrecode.tempo.backend.features.health.ReadinessCheck
import com.mandrecode.tempo.backend.features.health.dto.HealthResponse
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.slf4j.LoggerFactory
import kotlin.time.Duration

private val logger = LoggerFactory.getLogger("com.mandrecode.tempo.backend.features.health.routes.HealthRoutes")

fun Route.healthRoutes(
    readinessCheck: ReadinessCheck,
    readinessTimeout: Duration,
) {
    get("/health/live") {
        call.respond(HttpStatusCode.OK, HealthResponse(status = "ok"))
    }

    get("/health/ready") {
        val readyResult = evaluateReadiness(readinessCheck, readinessTimeout)
        if (readyResult == true) {
            call.respond(HttpStatusCode.OK, HealthResponse(status = "ready"))
        } else {
            val detail =
                if (readyResult == null) {
                    logger.warn("Readiness check timed out after {}ms", readinessTimeout.inWholeMilliseconds)
                    "Service readiness check timed out."
                } else {
                    "Service dependencies are not ready."
                }
            throw ServiceUnavailableException(detail = detail)
        }
    }
}

private suspend fun evaluateReadiness(
    readinessCheck: ReadinessCheck,
    readinessTimeout: Duration,
): Boolean? =
    withTimeoutOrNull(readinessTimeout) {
        runCatching { readinessCheck.isReady() }
            .onFailure { throwable ->
                if (throwable is CancellationException) {
                    throw throwable
                }
                logger.warn("Readiness check failed with an exception", throwable)
            }.getOrDefault(false)
    }
