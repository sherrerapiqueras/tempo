package com.mandrecode.tempo.backend

import com.mandrecode.tempo.backend.core.http.configureRouting
import com.mandrecode.tempo.backend.core.http.installCorePlugins
import io.ktor.server.application.Application
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty

private const val DEFAULT_PORT = 8080
private const val DEFAULT_HOST = "0.0.0.0"
private const val MIN_PORT = 1
private const val MAX_PORT = 65535

fun main() {
    val port = resolvePort(System.getenv("PORT"))
    val dependencies = AppDependencies.default()
    embeddedServer(
        factory = Netty,
        port = port,
        host = DEFAULT_HOST,
        module = { module(dependencies) },
    ).start(wait = true)
}

internal fun resolvePort(rawPort: String?): Int {
    if (rawPort.isNullOrBlank()) {
        return DEFAULT_PORT
    }
    val parsed =
        requireNotNull(rawPort.trim().toIntOrNull()) {
            "Invalid PORT value '$rawPort': expected an integer between $MIN_PORT and $MAX_PORT"
        }
    require(parsed in MIN_PORT..MAX_PORT) {
        "Invalid PORT value '$rawPort': expected an integer between $MIN_PORT and $MAX_PORT"
    }
    return parsed
}

fun Application.module(dependencies: AppDependencies = AppDependencies.default()) {
    installCorePlugins(dependencies)
    configureRouting()
}
