package com.mandrecode.tempo.backend

import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.observability.LogFormatEncoder
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import org.slf4j.LoggerFactory

private const val DEFAULT_HOST = "0.0.0.0"

fun main() {
    val config = AppConfig.fromEnv(System.getenv())
    System.setProperty(LogFormatEncoder.SYSTEM_PROPERTY_LOG_FORMAT, config.logFormat.name)
    val logger = LoggerFactory.getLogger("com.mandrecode.tempo.backend.Main")
    logger.info("Starting Tempo backend with {}", config.toSafeSummary())

    val dependencies = AppDependencies.default(config = config)
    embeddedServer(
        factory = Netty,
        port = config.port,
        host = DEFAULT_HOST,
        module = { module(dependencies) },
    ).start(wait = true)
}
