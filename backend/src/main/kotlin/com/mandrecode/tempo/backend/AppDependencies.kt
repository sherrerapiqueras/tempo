package com.mandrecode.tempo.backend

import kotlinx.serialization.json.Json

/**
 * Plain manual composition root for the Tempo backend modular monolith.
 *
 * Dependencies and feature services are wired explicitly here and passed into [Application.module]
 * so production startup and `testApplication` suites share the same wiring without a runtime DI
 * framework.
 */
data class AppDependencies(
    val json: Json,
) {
    companion object {
        fun default(): AppDependencies =
            AppDependencies(
                json =
                    Json {
                        ignoreUnknownKeys = false
                        encodeDefaults = true
                    },
            )
    }
}
