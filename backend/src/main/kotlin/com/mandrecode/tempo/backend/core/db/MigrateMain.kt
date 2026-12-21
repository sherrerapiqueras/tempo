package com.mandrecode.tempo.backend.core.db

import com.mandrecode.tempo.backend.core.config.LogFormat
import com.mandrecode.tempo.backend.core.observability.LogFormatEncoder
import org.flywaydb.core.api.FlywayException
import org.slf4j.LoggerFactory
import java.sql.SQLException
import kotlin.system.exitProcess

private const val JDBC_POSTGRES_PREFIX = "jdbc:postgresql:"
private const val NEON_POOLER_HOST_MARKER = "-pooler."
private const val EXIT_FAILURE = 1

/**
 * Pre-deploy Flyway migration CLI logic executed before new staging or production revisions go live.
 *
 * Reads [DATABASE_MIGRATION_URL_ENV] (with optional fallback to [DatabaseConfig.DATABASE_MIGRATOR_URL_ENV])
 * and [DatabaseEnvironment.ENV_KEY], validates inputs fail-fast without leaking secrets, and delegates to
 * [DatabaseMigrator.migrate] (which enforces `validateOnMigrate = true`, `baselineOnMigrate = false`,
 * and `cleanDisabled = true`).
 */
object MigrationCli {
    const val DATABASE_MIGRATION_URL_ENV: String = "DATABASE_MIGRATION_URL"
    const val DATABASE_MIGRATION_USER_ENV: String = "DATABASE_MIGRATION_USER"
    const val DATABASE_MIGRATION_PASSWORD_ENV: String = "DATABASE_MIGRATION_PASSWORD"
    const val LOG_FORMAT_ENV: String = "LOG_FORMAT"

    fun runMigrations(
        env: Map<String, String>,
        migrator: DatabaseMigrator = DatabaseMigrator(),
    ): MigrationSummary {
        val environment = DatabaseEnvironment.parse(env[DatabaseEnvironment.ENV_KEY])
        val logFormat = resolveLogFormat(env[LOG_FORMAT_ENV], environment)
        System.setProperty(LogFormatEncoder.SYSTEM_PROPERTY_LOG_FORMAT, logFormat.name)

        val logger = LoggerFactory.getLogger(MigrationCli::class.java)
        val migrationConfig = buildMigrationConfig(env, environment)

        if (migrationConfig.jdbcUrl.contains(NEON_POOLER_HOST_MARKER, ignoreCase = true)) {
            logger.warn(
                "Migration URL appears to target a Neon PgBouncer pooler endpoint ({}); " +
                    "use the direct unpooled Neon connection string for Flyway advisory locks",
                redactJdbcUrl(migrationConfig.jdbcUrl),
            )
        }

        logger.info(
            "Starting pre-deploy Flyway migrations for environment={} target={}",
            environment,
            redactJdbcUrl(migrationConfig.jdbcUrl),
        )

        return migrator.migrate(migrationConfig)
    }

    internal fun buildMigrationConfig(
        env: Map<String, String>,
        environment: DatabaseEnvironment,
    ): MigrationConfig {
        val rawUrl =
            env[DATABASE_MIGRATION_URL_ENV]?.trim()?.takeIf { it.isNotEmpty() }
                ?: env[DatabaseConfig.DATABASE_MIGRATOR_URL_ENV]?.trim()?.takeIf { it.isNotEmpty() }

        require(!rawUrl.isNullOrEmpty()) {
            "Missing required $DATABASE_MIGRATION_URL_ENV for pre-deploy migrations " +
                "(${DatabaseEnvironment.ENV_KEY}=$environment)"
        }
        require(rawUrl.startsWith(JDBC_POSTGRES_PREFIX)) {
            "Invalid $DATABASE_MIGRATION_URL_ENV: must start with '$JDBC_POSTGRES_PREFIX'"
        }

        val username =
            env[DATABASE_MIGRATION_USER_ENV]?.takeIf { it.isNotBlank() }
                ?: env[DatabaseConfig.DATABASE_MIGRATOR_USER_ENV]?.takeIf { it.isNotBlank() }
        val password =
            env[DATABASE_MIGRATION_PASSWORD_ENV]?.takeIf { it.isNotBlank() }
                ?: env[DatabaseConfig.DATABASE_MIGRATOR_PASSWORD_ENV]?.takeIf { it.isNotBlank() }

        return MigrationConfig(
            jdbcUrl = rawUrl,
            username = username,
            password = password,
        )
    }

    internal fun resolveLogFormat(
        rawLogFormat: String?,
        environment: DatabaseEnvironment,
    ): LogFormat {
        if (rawLogFormat.isNullOrBlank()) {
            return if (environment.isDevelopment) LogFormat.PRETTY else LogFormat.JSON
        }
        return requireNotNull(LogFormat.parse(rawLogFormat)) {
            val allowed = LogFormat.entries.joinToString(", ") { it.name }
            "Invalid $LOG_FORMAT_ENV value '${rawLogFormat.trim()}': expected one of [$allowed]"
        }
    }
}

fun main() {
    val logger = LoggerFactory.getLogger("com.mandrecode.tempo.backend.core.db.MigrateMain")
    try {
        val summary = MigrationCli.runMigrations(System.getenv())
        logger.info(
            "Pre-deploy Flyway migrations finished cleanly: executed={}, targetVersion={}",
            summary.migrationsExecuted,
            summary.targetSchemaVersion ?: "none",
        )
    } catch (ex: IllegalArgumentException) {
        logger.error("Pre-deploy migration configuration error: {}", redactJdbcUrl(ex.message.orEmpty()))
        exitProcess(EXIT_FAILURE)
    } catch (ex: FlywayException) {
        logger.error("Pre-deploy Flyway migration failed: {}", redactJdbcUrl(ex.message.orEmpty()))
        exitProcess(EXIT_FAILURE)
    } catch (ex: SQLException) {
        logger.error("Pre-deploy migration database error: {}", redactJdbcUrl(ex.message.orEmpty()))
        exitProcess(EXIT_FAILURE)
    }
}
