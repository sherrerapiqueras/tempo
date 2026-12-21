package com.mandrecode.tempo.backend.features.health.routes

import com.mandrecode.tempo.backend.features.health.dto.HealthResponse
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get

fun Route.healthRoutes() {
    get("/health/live") {
        call.respond(HttpStatusCode.OK, HealthResponse(status = "ok"))
    }
}
