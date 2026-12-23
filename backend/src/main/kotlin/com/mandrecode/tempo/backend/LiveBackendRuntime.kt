package com.mandrecode.tempo.backend

import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.db.DatabaseBootstrap
import com.mandrecode.tempo.backend.core.db.DatabaseConfig
import com.mandrecode.tempo.backend.core.db.DatabaseResources
import com.mandrecode.tempo.backend.core.observability.LogFormatEncoder
import org.slf4j.LoggerFactory
import java.util.concurrent.atomic.AtomicBoolean

private const val SHUTDOWN_HOOK_NAME = "tempo-backend-shutdown"

/**
 * Abstraction for registering and removing the JVM shutdown hook so lifecycle tests can verify
 * cleanup without mutating global JVM shutdown state.
 */
interface ShutdownHookRegistrar {
    fun register(hook: Thread)

    fun unregister(hook: Thread)
}

internal object JvmShutdownHookRegistrar : ShutdownHookRegistrar {
    private val logger = LoggerFactory.getLogger(JvmShutdownHookRegistrar::class.java)

    override fun register(hook: Thread) {
        Runtime.getRuntime().addShutdownHook(hook)
    }

    override fun unregister(hook: Thread) {
        try {
            Runtime.getRuntime().removeShutdownHook(hook)
        } catch (ex: IllegalStateException) {
            // Expected when the JVM is already executing shutdown hooks.
            logger.debug("Skipping shutdown hook removal: {}", ex.message)
        }
    }
}

/**
 * Holds the live database-backed backend runtime dependencies and enforces idempotent cleanup of
 * [databaseResources] across Ktor shutdown, JVM shutdown hooks, and startup failures.
 */
class LiveBackendRuntime internal constructor(
    val config: AppConfig,
    val databaseConfig: DatabaseConfig,
    val dependencies: AppDependencies,
    val databaseResources: DatabaseResources,
) : AutoCloseable {
    private val logger = LoggerFactory.getLogger(LiveBackendRuntime::class.java)
    private val closed = AtomicBoolean(false)

    val isClosed: Boolean
        get() = closed.get()

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            logger.info("Closing backend database resources")
            databaseResources.close()
        }
    }

    companion object {
        private val logger = LoggerFactory.getLogger(LiveBackendRuntime::class.java)

        fun create(
            env: Map<String, String>,
            initializeDatabase: (DatabaseConfig) -> DatabaseResources = { DatabaseBootstrap.initialize(it) },
            buildDependencies: (AppConfig, DatabaseResources) -> AppDependencies = ::defaultBuildDependencies,
        ): LiveBackendRuntime {
            val config = AppConfig.fromEnv(env)
            val databaseConfig = DatabaseConfig.fromEnv(env)
            System.setProperty(LogFormatEncoder.SYSTEM_PROPERTY_LOG_FORMAT, config.logFormat.name)
            logger.info("Starting Tempo backend with {}", config.toSafeSummary())
            logger.info("Initializing PostgreSQL with {}", databaseConfig)

            val databaseResources = initializeDatabase(databaseConfig)
            val dependencies =
                runCatching {
                    buildDependencies(config, databaseResources)
                }.onFailure { primary ->
                    runCatching { databaseResources.close() }.onFailure(primary::addSuppressed)
                }.getOrThrow()

            return LiveBackendRuntime(
                config = config,
                databaseConfig = databaseConfig,
                dependencies = dependencies,
                databaseResources = databaseResources,
            )
        }

        fun run(
            env: Map<String, String>,
            initializeDatabase: (DatabaseConfig) -> DatabaseResources = { DatabaseBootstrap.initialize(it) },
            buildDependencies: (AppConfig, DatabaseResources) -> AppDependencies = ::defaultBuildDependencies,
            shutdownHookRegistrar: ShutdownHookRegistrar = JvmShutdownHookRegistrar,
            startServer: (LiveBackendRuntime) -> Unit,
        ) {
            val runtime =
                create(
                    env = env,
                    initializeDatabase = initializeDatabase,
                    buildDependencies = buildDependencies,
                )
            val hook = Thread({ runtime.close() }, SHUTDOWN_HOOK_NAME)
            shutdownHookRegistrar.register(hook)

            val result = runCatching { startServer(runtime) }
            val primary = result.exceptionOrNull()
            if (primary != null) {
                runCatching { shutdownHookRegistrar.unregister(hook) }.onFailure(primary::addSuppressed)
                runCatching { runtime.close() }.onFailure(primary::addSuppressed)
                throw primary
            }
            try {
                shutdownHookRegistrar.unregister(hook)
            } finally {
                runtime.close()
            }
        }

        private fun defaultBuildDependencies(
            config: AppConfig,
            resources: DatabaseResources,
        ): AppDependencies =
            AppDependencies.withDatabase(
                config = config,
                databaseClient = resources.client,
                databaseHealthCheck = resources.healthCheck,
            )
    }
}
