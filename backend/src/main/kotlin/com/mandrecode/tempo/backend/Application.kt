package com.mandrecode.tempo.backend

import com.mandrecode.tempo.backend.core.http.configureRouting
import com.mandrecode.tempo.backend.core.http.installCorePlugins
import io.ktor.server.application.Application

fun Application.module(dependencies: AppDependencies = AppDependencies.default()) {
    installCorePlugins(dependencies)
    configureRouting(dependencies)
}
