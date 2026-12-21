package com.mandrecode.tempo.backend.core.db

import org.flywaydb.core.Flyway
import org.slf4j.LoggerFactory

/**
 * Summary returned after executing Flyway schema migrations.
 */
data class MigrationSummary(
    val migrationsExecuted: Int,
    val targetSchemaVersion: String?,
)

/**
 * Runs versioned PostgreSQL schema migrations via Flyway.
 *
 * Startup auto-migration is strictly gated to [DatabaseEnvironment.DEVELOPMENT]; staging and
 * production apply migrations via a dedicated pre-deploy step (#288).
 */
class DatabaseMigrator(
    private val runner: (MigrationConfig) -> MigrationSummary = ::executeFlywayMigration,
) {
    private val logger = LoggerFactory.getLogger(DatabaseMigrator::class.java)

    /**
     * Executes Flyway migrations unconditionally (intended for CLI/pre-deploy jobs and tests).
     */
    fun migrate(config: MigrationConfig): MigrationSummary {
        logger.info("Running Flyway migrations against {}", redactJdbcUrl(config.jdbcUrl))
        val summary = runner(config)
        logger.info(
            "Flyway migration complete: executed={}, targetVersion={}",
            summary.migrationsExecuted,
            summary.targetSchemaVersion ?: "none",
        )
        return summary
    }

    /**
     * Applies Flyway migrations during service startup ONLY when [environment] is
     * [DatabaseEnvironment.DEVELOPMENT]. Returns `null` without connecting in staging/production.
     */
    fun migrateOnStartupIfDevelopment(
        environment: DatabaseEnvironment,
        config: MigrationConfig?,
    ): MigrationSummary? {
        if (!environment.isDevelopment) {
            logger.info(
                "Skipping startup Flyway auto-migration in environment={} (pre-deploy migrations only)",
                environment,
            )
            return null
        }
        val migrationConfig =
            requireNotNull(config) {
                "MigrationConfig is required to auto-migrate on startup in DEVELOPMENT"
            }
        return migrate(migrationConfig)
    }

    companion object {
        const val DEFAULT_MIGRATION_LOCATION: String = "classpath:db/migration"

        internal fun executeFlywayMigration(config: MigrationConfig): MigrationSummary {
            val flyway =
                Flyway
                    .configure()
                    .dataSource(config.jdbcUrl, config.username, config.password)
                    .locations(*config.locations.toTypedArray())
                    .validateOnMigrate(true)
                    .baselineOnMigrate(false)
                    .cleanDisabled(true)
                    .load()

            val result = flyway.migrate()
            return MigrationSummary(
                migrationsExecuted = result.migrationsExecuted,
                targetSchemaVersion = result.targetSchemaVersion ?: result.initialSchemaVersion,
            )
        }
    }
}
