package com.mandrecode.tempo.backend

import io.ktor.server.application.ApplicationStarting
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty

private const val DEFAULT_HOST = "0.0.0.0"

fun main() {
    LiveBackendRuntime.run(env = System.getenv()) { runtime ->
        embeddedServer(
            factory = Netty,
            port = runtime.config.port,
            host = DEFAULT_HOST,
            module = {
                monitor.subscribe(ApplicationStarting) {
                    // Hand shutdown ownership to Ktor so in-flight requests drain before pool close.
                    runtime.detachPreStartShutdownHook()
                }
                monitor.subscribe(ApplicationStopped) {
                    runtime.close()
                }
                module(runtime.dependencies)
            },
        ).start(wait = true)
    }
}
