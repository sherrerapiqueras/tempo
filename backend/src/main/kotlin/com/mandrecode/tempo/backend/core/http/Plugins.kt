package com.mandrecode.tempo.backend.core.http

import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.features.health.routes.healthRoutes
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.routing.routing
import org.slf4j.event.Level

fun Application.installCorePlugins(dependencies: AppDependencies) {
    install(CallLogging) {
        level = Level.INFO
        // Log path without query parameters so tokens or invite codes in URLs are never logged.
        format { call ->
            val status = call.response.status()
            val method = call.request.httpMethod.value
            val path = call.request.path()
            "$status: $method $path"
        }
    }
    install(ContentNegotiation) {
        json(dependencies.json)
    }
}

fun Application.configureRouting() {
    routing {
        healthRoutes()
    }
}
