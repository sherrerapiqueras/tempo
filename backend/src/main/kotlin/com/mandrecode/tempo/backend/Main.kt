package com.mandrecode.tempo.backend

import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty

private const val DEFAULT_HOST = "0.0.0.0"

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
