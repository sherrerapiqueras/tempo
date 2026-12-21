package com.mandrecode.tempo.backend.core.db

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.core.observability.LogFormatEncoder
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.slf4j.LoggerFactory

class MigrationCliTest {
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
    fun `runMigrations executes migrator with DATABASE_MIGRATION_URL in staging and sets JSON logs`() {
        var capturedConfig: MigrationConfig? = null
        val migrator =
            DatabaseMigrator { config ->
                capturedConfig = config
                MigrationSummary(migrationsExecuted = 1, targetSchemaVersion = "1")
            }

        val summary =
            MigrationCli.runMigrations(
                env =
                    mapOf(
                        "TEMPO_ENV" to "staging",
                        "DATABASE_MIGRATION_URL" to
                            "jdbc:postgresql://ep-direct.eu-central-1.aws.neon.tech/tempo?sslmode=require",
                    ),
                migrator = migrator,
            )

        assertThat(summary).isEqualTo(MigrationSummary(migrationsExecuted = 1, targetSchemaVersion = "1"))
        assertThat(capturedConfig?.jdbcUrl)
            .isEqualTo("jdbc:postgresql://ep-direct.eu-central-1.aws.neon.tech/tempo?sslmode=require")
        assertThat(capturedConfig?.username).isNull()
        assertThat(capturedConfig?.password).isNull()
        assertThat(System.getProperty(LogFormatEncoder.SYSTEM_PROPERTY_LOG_FORMAT)).isEqualTo("JSON")
    }

    @Test
    fun `runMigrations sets PRETTY logs in development and supports explicit credentials`() {
        var capturedConfig: MigrationConfig? = null
        val migrator =
            DatabaseMigrator { config ->
                capturedConfig = config
                MigrationSummary(migrationsExecuted = 0, targetSchemaVersion = "1")
            }

        val summary =
            MigrationCli.runMigrations(
                env =
                    mapOf(
                        "TEMPO_ENV" to "development",
                        "DATABASE_MIGRATION_URL" to "jdbc:postgresql://localhost:5432/tempo",
                        "DATABASE_MIGRATION_USER" to "tempo_migrator",
                        "DATABASE_MIGRATION_PASSWORD" to "dev-secret",
                    ),
                migrator = migrator,
            )

        assertThat(summary.migrationsExecuted).isEqualTo(0)
        assertThat(capturedConfig?.username).isEqualTo("tempo_migrator")
        assertThat(capturedConfig?.password).isEqualTo("dev-secret")
        assertThat(System.getProperty(LogFormatEncoder.SYSTEM_PROPERTY_LOG_FORMAT)).isEqualTo("PRETTY")
    }

    @Test
    fun `runMigrations falls back to DATABASE_MIGRATOR_* variables and prefers DATABASE_MIGRATION_*`() {
        val captured = mutableListOf<MigrationConfig>()
        val migrator =
            DatabaseMigrator { config ->
                captured += config
                MigrationSummary(migrationsExecuted = 1, targetSchemaVersion = "1")
            }

        MigrationCli.runMigrations(
            env =
                mapOf(
                    "TEMPO_ENV" to "production",
                    "DATABASE_MIGRATOR_URL" to "jdbc:postgresql://fallback.example/tempo?sslmode=require",
                    "DATABASE_MIGRATOR_USER" to "fallback_user",
                    "DATABASE_MIGRATOR_PASSWORD" to "fallback_pass",
                    "LOG_FORMAT" to "pretty",
                ),
            migrator = migrator,
        )

        MigrationCli.runMigrations(
            env =
                mapOf(
                    "TEMPO_ENV" to "production",
                    "DATABASE_MIGRATION_URL" to "jdbc:postgresql://primary.example/tempo?sslmode=require",
                    "DATABASE_MIGRATION_USER" to "primary_user",
                    "DATABASE_MIGRATION_PASSWORD" to "primary_pass",
                    "DATABASE_MIGRATOR_URL" to "jdbc:postgresql://fallback.example/tempo?sslmode=require",
                    "DATABASE_MIGRATOR_USER" to "fallback_user",
                    "DATABASE_MIGRATOR_PASSWORD" to "fallback_pass",
                ),
            migrator = migrator,
        )

        assertThat(captured).hasSize(2)
        assertThat(captured[0].jdbcUrl).isEqualTo("jdbc:postgresql://fallback.example/tempo?sslmode=require")
        assertThat(captured[0].username).isEqualTo("fallback_user")
        assertThat(captured[0].password).isEqualTo("fallback_pass")
        assertThat(captured[1].jdbcUrl).isEqualTo("jdbc:postgresql://primary.example/tempo?sslmode=require")
        assertThat(captured[1].username).isEqualTo("primary_user")
        assertThat(captured[1].password).isEqualTo("primary_pass")
    }

    @Test
    fun `runMigrations fails fast when URL is missing, blank, or non-PostgreSQL without leaking secrets`() {
        var invocations = 0
        val migrator =
            DatabaseMigrator {
                invocations += 1
                MigrationSummary(0, null)
            }

        val missing =
            assertThrows<IllegalArgumentException> {
                MigrationCli.runMigrations(env = emptyMap(), migrator = migrator)
            }
        assertThat(missing.message).contains("DATABASE_MIGRATION_URL")
        assertThat(missing.message).contains("PRODUCTION")

        assertThrows<IllegalArgumentException> {
            MigrationCli.runMigrations(
                env =
                    mapOf(
                        "TEMPO_ENV" to "staging",
                        "DATABASE_MIGRATION_URL" to "   ",
                    ),
                migrator = migrator,
            )
        }

        val invalidScheme =
            assertThrows<IllegalArgumentException> {
                MigrationCli.runMigrations(
                    env =
                        mapOf(
                            "TEMPO_ENV" to "staging",
                            "DATABASE_MIGRATION_URL" to
                                "postgresql://tempo_migrator:super-secret-pass@db.example/tempo",
                        ),
                    migrator = migrator,
                )
            }
        assertThat(invalidScheme.message).contains("jdbc:postgresql:")
        assertThat(invalidScheme.message).doesNotContain("super-secret-pass")

        assertThrows<IllegalArgumentException> {
            MigrationCli.runMigrations(
                env =
                    mapOf(
                        "TEMPO_ENV" to "qa",
                        "DATABASE_MIGRATION_URL" to "jdbc:postgresql://localhost:5432/tempo",
                    ),
                migrator = migrator,
            )
        }

        assertThrows<IllegalArgumentException> {
            MigrationCli.runMigrations(
                env =
                    mapOf(
                        "TEMPO_ENV" to "staging",
                        "LOG_FORMAT" to "XML",
                        "DATABASE_MIGRATION_URL" to "jdbc:postgresql://localhost:5432/tempo",
                    ),
                migrator = migrator,
            )
        }

        assertThat(invocations).isEqualTo(0)
    }

    @Test
    fun `runMigrations logs a redacted warning when targeting a Neon pooler host`() {
        val logger = LoggerFactory.getLogger(MigrationCli::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)

        try {
            val migrator = DatabaseMigrator { MigrationSummary(migrationsExecuted = 0, targetSchemaVersion = "1") }
            val poolerUrl =
                "jdbc:postgresql://tempo_migrator:top-secret-pw@" +
                    "ep-test-pooler.eu-central-1.aws.neon.tech/tempo" +
                    "?password=query-secret&sslmode=require"
            MigrationCli.runMigrations(
                env =
                    mapOf(
                        "TEMPO_ENV" to "staging",
                        "DATABASE_MIGRATION_URL" to poolerUrl,
                    ),
                migrator = migrator,
            )

            val warningMessages =
                appender.list
                    .filter { it.level == Level.WARN }
                    .map { it.formattedMessage }

            assertThat(warningMessages).hasSize(1)
            assertThat(warningMessages.first()).contains("direct unpooled Neon connection string")
            assertThat(warningMessages.first()).doesNotContain("top-secret-pw")
            assertThat(warningMessages.first()).doesNotContain("query-secret")
        } finally {
            logger.detachAppender(appender)
        }
    }
}
