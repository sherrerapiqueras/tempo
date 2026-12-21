package com.mandrecode.tempo.backend

import com.mandrecode.tempo.backend.core.http.configureRouting
import com.mandrecode.tempo.backend.core.http.installCorePlugins
import io.ktor.server.application.Application

private const val DEFAULT_PORT = 8080
private const val MIN_PORT = 1
private const val MAX_PORT = 65535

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
