package com.mandrecode.tempo.backend

import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.db.DatabaseHealthCheck
import com.mandrecode.tempo.backend.features.health.ReadinessCheck
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json

/**
 * Plain manual composition root for the Tempo backend modular monolith.
 *
 * Dependencies and feature services are wired explicitly here and passed into `Application.module`
 * so production startup and `testApplication` suites share the same wiring without a runtime DI
 * framework.
 */
data class AppDependencies(
    val config: AppConfig,
    val json: Json,
    val readinessCheck: ReadinessCheck,
) {
    companion object {
        @OptIn(ExperimentalSerializationApi::class)
        fun defaultJson(): Json =
            Json {
                ignoreUnknownKeys = false
                encodeDefaults = true
                explicitNulls = false
            }

        fun default(
            config: AppConfig = AppConfig.localDefaults(),
            readinessCheck: ReadinessCheck = ReadinessCheck { true },
        ): AppDependencies =
            AppDependencies(
                config = config,
                json = defaultJson(),
                readinessCheck = readinessCheck,
            )

        fun withDatabase(
            config: AppConfig,
            databaseHealthCheck: DatabaseHealthCheck,
        ): AppDependencies =
            default(
                config = config,
                readinessCheck = ReadinessCheck(databaseHealthCheck::isReady),
            )
    }
}
