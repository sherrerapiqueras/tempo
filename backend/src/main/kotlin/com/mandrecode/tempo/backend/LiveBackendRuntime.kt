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
    override fun register(hook: Thread) {
        Runtime.getRuntime().addShutdownHook(hook)
    }

    override fun unregister(hook: Thread) {
        try {
            Runtime.getRuntime().removeShutdownHook(hook)
        } catch (ex: IllegalStateException) {
            // Expected when the JVM is already executing shutdown hooks.
            LoggerFactory
                .getLogger(JvmShutdownHookRegistrar::class.java)
                .debug("Skipping shutdown hook removal: {}", ex.message)
        }
    }
}

/**
 * Holds the live database-backed backend runtime dependencies and enforces synchronized,
 * idempotent cleanup of [databaseResources] across Ktor shutdown, pre-start JVM shutdown hooks,
 * and startup failures.
 */
class LiveBackendRuntime internal constructor(
    val config: AppConfig,
    val databaseConfig: DatabaseConfig,
    val dependencies: AppDependencies,
    val databaseResources: DatabaseResources,
) : AutoCloseable {
    @Volatile
    private var closed = false
    private val preStartHookDetached = AtomicBoolean(false)

    @Volatile
    private var preStartHookCleanup: (() -> Unit)? = null

    val isClosed: Boolean
        get() = closed

    /**
     * Unregisters the pre-start JVM shutdown hook once Ktor begins running so Ktor's own graceful
     * shutdown hook drains in-flight requests before `ApplicationStopped` calls [close].
     */
    fun detachPreStartShutdownHook() {
        val cleanup = preStartHookCleanup ?: return
        if (preStartHookDetached.compareAndSet(false, true)) {
            cleanup()
        }
    }

    @Synchronized
    override fun close() {
        if (!closed) {
            closed = true
            LoggerFactory
                .getLogger(LiveBackendRuntime::class.java)
                .info("Closing backend database resources")
            databaseResources.close()
        }
    }

    companion object {
        fun create(
            env: Map<String, String>,
            initializeDatabase: (DatabaseConfig) -> DatabaseResources = { DatabaseBootstrap.initialize(it) },
            buildDependencies: (AppConfig, DatabaseResources) -> AppDependencies = ::defaultBuildDependencies,
        ): LiveBackendRuntime {
            val config = AppConfig.fromEnv(env)
            val databaseConfig = DatabaseConfig.fromEnv(env)
            System.setProperty(LogFormatEncoder.SYSTEM_PROPERTY_LOG_FORMAT, config.logFormat.name)
            // Resolve logger only after setting LOG_FORMAT so LogFormatEncoder reads it cleanly.
            val logger = LoggerFactory.getLogger(LiveBackendRuntime::class.java)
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
            runCatching {
                shutdownHookRegistrar.register(hook)
            }.onFailure { primary ->
                runCatching { runtime.close() }.onFailure(primary::addSuppressed)
            }.getOrThrow()
            runtime.preStartHookCleanup = { shutdownHookRegistrar.unregister(hook) }

            val primary = runCatching { startServer(runtime) }.exceptionOrNull()
            val unregisterFailure = runCatching { runtime.detachPreStartShutdownHook() }.exceptionOrNull()
            val closeFailure = runCatching { runtime.close() }.exceptionOrNull()

            val toThrow = primary ?: unregisterFailure ?: closeFailure
            if (toThrow != null) {
                if (toThrow !== unregisterFailure && unregisterFailure != null) {
                    toThrow.addSuppressed(unregisterFailure)
                }
                if (toThrow !== closeFailure && closeFailure != null) {
                    toThrow.addSuppressed(closeFailure)
                }
                throw toThrow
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
