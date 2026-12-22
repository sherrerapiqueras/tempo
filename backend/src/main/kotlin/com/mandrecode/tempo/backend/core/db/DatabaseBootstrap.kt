package com.mandrecode.tempo.backend.core.db

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/**
 * Managed persistence resources initialized during service startup.
 */
data class DatabaseResources(
    val client: DatabaseClient,
    val healthCheck: DatabaseHealthCheck,
    val migrationSummary: MigrationSummary?,
    val seededLocalData: Boolean,
) : AutoCloseable {
    override fun close() {
        client.close()
    }
}

/**
 * Coordinates startup database lifecycle:
 * 1. Auto-applies Flyway migrations ONLY when `TEMPO_ENV=local`.
 * 2. Applies idempotent local fixture data ONLY when `TEMPO_ENV=local` and seeding is enabled.
 * 3. Creates the restricted `tempo_app` HikariCP pool, [PostgresDatabaseClient], and
 *    [DatabaseHealthCheck].
 */
object DatabaseBootstrap {
    fun initialize(
        config: DatabaseConfig,
        migrator: DatabaseMigrator = DatabaseMigrator(),
        seedLoader: DevSeedLoader = DevSeedLoader(),
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): DatabaseResources {
        val migrationSummary =
            migrator.migrateOnStartupIfLocal(
                environment = config.environment,
                config = config.migratorConfig,
            )

        val seededLocalData =
            if (config.shouldSeedOnStartup) {
                val migratorConfig =
                    requireNotNull(config.migratorConfig) {
                        "MigrationConfig is required to apply local seed fixtures"
                    }
                HikariDataSourceFactory.createMigratorDataSource(migratorConfig).use { migratorDs ->
                    seedLoader.seedOnStartupIfLocal(
                        environment = config.environment,
                        enabled = config.seedLocalData,
                        dataSource = migratorDs,
                    )
                }
            } else {
                false
            }

        val runtimeDataSource = HikariDataSourceFactory.createRuntimeDataSource(config)
        val client =
            runCatching {
                PostgresDatabaseClient(
                    dataSource = runtimeDataSource,
                    ioDispatcher = ioDispatcher,
                )
            }.onFailure {
                runtimeDataSource.close()
            }.getOrThrow()
        val healthCheck = DatabaseHealthCheck(databaseClient = client)

        return DatabaseResources(
            client = client,
            healthCheck = healthCheck,
            migrationSummary = migrationSummary,
            seededLocalData = seededLocalData,
        )
    }
}
