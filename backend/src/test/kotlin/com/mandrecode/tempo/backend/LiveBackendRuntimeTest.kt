package com.mandrecode.tempo.backend

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.core.config.AppConfigException
import com.mandrecode.tempo.backend.core.db.DatabaseClient
import com.mandrecode.tempo.backend.core.db.DatabaseHealthCheck
import com.mandrecode.tempo.backend.core.db.DatabaseResources
import com.mandrecode.tempo.backend.core.observability.LogFormatEncoder
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.slf4j.LoggerFactory
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class LiveBackendRuntimeTest {
    private var previousLogFormat: String? = null

    @BeforeEach
    fun saveLogFormat() {
        previousLogFormat = System.getProperty(LogFormatEncoder.SYSTEM_PROPERTY_LOG_FORMAT)
    }

    @AfterEach
    fun restoreLogFormat() {
        val saved = previousLogFormat
        if (saved == null) {
            System.clearProperty(LogFormatEncoder.SYSTEM_PROPERTY_LOG_FORMAT)
        } else {
            System.setProperty(LogFormatEncoder.SYSTEM_PROPERTY_LOG_FORMAT, saved)
        }
    }

    @Test
    fun `create wires live account services and delegates readiness to DatabaseHealthCheck`() =
        runTest {
            val client = mockk<DatabaseClient>(relaxed = true)
            coEvery { client.isHealthy() } returnsMany listOf(true, false)
            val healthCheck = DatabaseHealthCheck(client)
            val resources =
                DatabaseResources(
                    client = client,
                    healthCheck = healthCheck,
                    migrationSummary = null,
                    seededLocalData = false,
                )

            val runtime =
                LiveBackendRuntime.create(
                    env = mapOf("TEMPO_ENV" to "local"),
                    initializeDatabase = { resources },
                )

            assertThat(runtime.dependencies.accountAuthService).isNotNull()
            assertThat(runtime.dependencies.accountLinkingService).isNotNull()
            assertThat(runtime.dependencies.accountLifecycleService).isNotNull()
            assertThat(runtime.dependencies.readinessCheck.isReady()).isTrue()
            assertThat(runtime.dependencies.readinessCheck.isReady()).isFalse()
            assertThat(System.getProperty(LogFormatEncoder.SYSTEM_PROPERTY_LOG_FORMAT)).isEqualTo("PRETTY")
            coVerify(exactly = 2) { client.isHealthy() }

            runtime.close()
            assertThat(runtime.isClosed).isTrue()
            verify(exactly = 1) { client.close() }
        }

    @Test
    fun `create logs only redacted summaries without secrets`() {
        val logger = LoggerFactory.getLogger(LiveBackendRuntime::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)

        val dbPassword = "super-secret-db-password-123"
        val queryPassword = "super-secret-query-password-456"
        val migratorPassword = "super-secret-migrator-password-789"
        val jwtSecret = "super-secret-jwt-key-at-least-32-bytes-long!"
        val previousJwtSecret = "super-secret-prev-jwt-at-least-32-bytes-long!"
        val tokenPepper = "super-secret-token-pepper-at-least-32-bytes!"

        try {
            val client = mockk<DatabaseClient>(relaxed = true)
            val resources =
                DatabaseResources(
                    client = client,
                    healthCheck = DatabaseHealthCheck(client),
                    migrationSummary = null,
                    seededLocalData = false,
                )
            val runtime =
                LiveBackendRuntime.create(
                    env =
                        mapOf(
                            "TEMPO_ENV" to "production",
                            "DATABASE_URL" to
                                "jdbc:postgresql://tempo_app:$dbPassword@db.example/tempo?password=$queryPassword",
                            "DATABASE_APP_PASSWORD" to dbPassword,
                            "DATABASE_MIGRATOR_URL" to
                                "jdbc:postgresql://tempo_migrator:$migratorPassword@db.example/tempo",
                            "DATABASE_MIGRATOR_PASSWORD" to migratorPassword,
                            "AUTH_JWT_SECRET" to jwtSecret,
                            "AUTH_JWT_PREVIOUS_SECRET" to previousJwtSecret,
                            "AUTH_TOKEN_PEPPER" to tokenPepper,
                        ),
                    initializeDatabase = { resources },
                )
            runtime.close()

            val logged = appender.list.joinToString("\n") { it.formattedMessage }
            assertThat(logged).contains("AppConfig(")
            assertThat(logged).contains("DatabaseConfig(")
            assertThat(logged).contains("[REDACTED]")
            assertThat(logged).contains("appPassword=***")
            assertThat(logged).contains("password=***")
            assertThat(logged).doesNotContain(dbPassword)
            assertThat(logged).doesNotContain(queryPassword)
            assertThat(logged).doesNotContain(migratorPassword)
            assertThat(logged).doesNotContain(jwtSecret)
            assertThat(logged).doesNotContain(previousJwtSecret)
            assertThat(logged).doesNotContain(tokenPepper)
            assertThat(System.getProperty(LogFormatEncoder.SYSTEM_PROPERTY_LOG_FORMAT)).isEqualTo("JSON")
        } finally {
            logger.detachAppender(appender)
        }
    }

    @Test
    fun `create fails fast on invalid config before initializing database`() {
        var initialized = false
        assertThrows<AppConfigException> {
            LiveBackendRuntime.create(
                env = emptyMap(),
                initializeDatabase = {
                    initialized = true
                    error("should not initialize")
                },
            )
        }
        assertThat(initialized).isFalse()

        assertThrows<IllegalArgumentException> {
            LiveBackendRuntime.create(
                env =
                    mapOf(
                        "TEMPO_ENV" to "testing",
                        "DATABASE_URL" to "postgresql://invalid-scheme/tempo",
                        "AUTH_JWT_SECRET" to "a-valid-testing-jwt-secret-with-32-bytes!",
                        "AUTH_TOKEN_PEPPER" to "a-valid-testing-token-pepper-32-bytes!!",
                    ),
                initializeDatabase = {
                    initialized = true
                    error("should not initialize")
                },
            )
        }
        assertThat(initialized).isFalse()
    }

    @Test
    fun `create closes DatabaseResources when dependency wiring fails and preserves primary error`() {
        val client = mockk<DatabaseClient>(relaxed = true)
        every { client.close() } throws IllegalStateException("close failed")
        val resources =
            DatabaseResources(
                client = client,
                healthCheck = DatabaseHealthCheck(client),
                migrationSummary = null,
                seededLocalData = false,
            )

        val thrown =
            assertThrows<IllegalStateException> {
                LiveBackendRuntime.create(
                    env = mapOf("TEMPO_ENV" to "local"),
                    initializeDatabase = { resources },
                    buildDependencies = { _, _ -> throw IllegalStateException("wiring failed") },
                )
            }

        assertThat(thrown.message).isEqualTo("wiring failed")
        assertThat(thrown.suppressed.map { it.message }).containsExactly("close failed")
        verify(exactly = 1) { client.close() }
    }

    @Test
    fun `close is idempotent across repeated and concurrent invocations`() {
        val closeCalls = AtomicInteger(0)
        val client = mockk<DatabaseClient>()
        every { client.close() } answers {
            closeCalls.incrementAndGet()
        }
        val resources =
            DatabaseResources(
                client = client,
                healthCheck = DatabaseHealthCheck(client),
                migrationSummary = null,
                seededLocalData = false,
            )
        val runtime =
            LiveBackendRuntime.create(
                env = mapOf("TEMPO_ENV" to "local"),
                initializeDatabase = { resources },
            )

        val threads = 8
        val startGate = CountDownLatch(1)
        val doneGate = CountDownLatch(threads)
        val executor = Executors.newFixedThreadPool(threads)
        try {
            repeat(threads) {
                executor.submit {
                    try {
                        startGate.await()
                        runtime.close()
                    } finally {
                        doneGate.countDown()
                    }
                }
            }
            startGate.countDown()
            assertThat(doneGate.await(5, TimeUnit.SECONDS)).isTrue()
        } finally {
            executor.shutdownNow()
        }

        runtime.close()
        assertThat(runtime.isClosed).isTrue()
        assertThat(closeCalls.get()).isEqualTo(1)
    }

    @Test
    fun `run registers and unregisters shutdown hook and closes resources once on normal exit`() {
        val closeCalls = AtomicInteger(0)
        val client = mockk<DatabaseClient>()
        every { client.close() } answers {
            closeCalls.incrementAndGet()
        }
        val resources =
            DatabaseResources(
                client = client,
                healthCheck = DatabaseHealthCheck(client),
                migrationSummary = null,
                seededLocalData = false,
            )
        val registrar = RecordingShutdownHookRegistrar()
        var capturedRuntime: LiveBackendRuntime? = null

        LiveBackendRuntime.run(
            env = mapOf("TEMPO_ENV" to "local"),
            initializeDatabase = { resources },
            shutdownHookRegistrar = registrar,
        ) { runtime ->
            capturedRuntime = runtime
            assertThat(registrar.registered).hasSize(1)
            assertThat(runtime.isClosed).isFalse()
            // Simulate JVM shutdown hook racing with server exit.
            registrar.registered.single().run()
        }

        assertThat(registrar.unregistered).isEqualTo(registrar.registered)
        assertThat(capturedRuntime?.isClosed).isTrue()
        assertThat(closeCalls.get()).isEqualTo(1)
    }

    @Test
    fun `run closes DatabaseResources and unregisters hook when server startup fails`() {
        val client = mockk<DatabaseClient>(relaxed = true)
        every { client.close() } throws IllegalStateException("close failure during startup abort")
        val resources =
            DatabaseResources(
                client = client,
                healthCheck = DatabaseHealthCheck(client),
                migrationSummary = null,
                seededLocalData = false,
            )
        val registrar =
            RecordingShutdownHookRegistrar(
                unregisterError = IllegalStateException("unregister failure"),
            )

        val thrown =
            assertThrows<IllegalStateException> {
                LiveBackendRuntime.run(
                    env = mapOf("TEMPO_ENV" to "local"),
                    initializeDatabase = { resources },
                    shutdownHookRegistrar = registrar,
                ) {
                    throw IllegalStateException("bind failed")
                }
            }

        assertThat(thrown.message).isEqualTo("bind failed")
        assertThat(thrown.suppressed.map { it.message })
            .containsExactly("unregister failure", "close failure during startup abort")
            .inOrder()
        assertThat(registrar.registered).hasSize(1)
        verify(exactly = 1) { client.close() }
    }

    @Test
    fun `run closes resources when shutdown hook registration throws`() {
        val client = mockk<DatabaseClient>(relaxed = true)
        every { client.close() } throws IllegalStateException("close failure")
        val resources =
            DatabaseResources(
                client = client,
                healthCheck = DatabaseHealthCheck(client),
                migrationSummary = null,
                seededLocalData = false,
            )
        val registrar =
            RecordingShutdownHookRegistrar(
                registerError = IllegalStateException("shutdown in progress"),
            )

        val thrown =
            assertThrows<IllegalStateException> {
                LiveBackendRuntime.run(
                    env = mapOf("TEMPO_ENV" to "local"),
                    initializeDatabase = { resources },
                    shutdownHookRegistrar = registrar,
                ) {
                    error("server should not start")
                }
            }

        assertThat(thrown.message).isEqualTo("shutdown in progress")
        assertThat(thrown.suppressed.map { it.message }).containsExactly("close failure")
        verify(exactly = 1) { client.close() }
    }

    @Test
    fun `run preserves unregister error on normal exit even if close also fails`() {
        val client = mockk<DatabaseClient>(relaxed = true)
        every { client.close() } throws IllegalStateException("close failure")
        val resources =
            DatabaseResources(
                client = client,
                healthCheck = DatabaseHealthCheck(client),
                migrationSummary = null,
                seededLocalData = false,
            )
        val registrar =
            RecordingShutdownHookRegistrar(
                unregisterError = IllegalStateException("unregister failure"),
            )

        val thrown =
            assertThrows<IllegalStateException> {
                LiveBackendRuntime.run(
                    env = mapOf("TEMPO_ENV" to "local"),
                    initializeDatabase = { resources },
                    shutdownHookRegistrar = registrar,
                ) { runtime ->
                    assertThat(registrar.registered).hasSize(1)
                    // Simulate ApplicationStarting handing shutdown over to Ktor.
                    runtime.detachPreStartShutdownHook()
                }
            }

        assertThat(thrown.message).isEqualTo("unregister failure")
        assertThat(thrown.suppressed.map { it.message }).containsExactly("close failure")
    }

    @Test
    fun `JvmShutdownHookRegistrar registers and unregisters thread without throwing`() {
        val hook = Thread({}, "tempo-backend-test-hook")
        JvmShutdownHookRegistrar.register(hook)
        JvmShutdownHookRegistrar.unregister(hook)
    }

    private class RecordingShutdownHookRegistrar(
        private val registerError: RuntimeException? = null,
        private val unregisterError: RuntimeException? = null,
    ) : ShutdownHookRegistrar {
        val registered = mutableListOf<Thread>()
        val unregistered = mutableListOf<Thread>()

        override fun register(hook: Thread) {
            registerError?.let { throw it }
            registered += hook
        }

        override fun unregister(hook: Thread) {
            unregistered += hook
            unregisterError?.let { throw it }
        }
    }
}
