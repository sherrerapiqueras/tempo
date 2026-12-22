package com.mandrecode.tempo.backend.core.db

import com.zaxxer.hikari.HikariDataSource
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.SQLException

internal const val POSTGRES_IMAGE = "postgres:17-alpine"
internal const val TEST_DB_NAME = "tempo_test"
internal const val TEST_MIGRATOR_USER = "tempo_migrator"
internal const val TEST_MIGRATOR_PASSWORD = "tempo_migrator_test"
internal const val TEST_APP_USER = "tempo_app"
internal const val TEST_APP_PASSWORD = "tempo_app_test"
internal const val PG_INSUFFICIENT_PRIVILEGE_STATE = "42501"

/**
 * Shared Testcontainers PostgreSQL 17 helper provisioning the exact role separation used in
 * local dev and production (`tempo_migrator` owner vs restricted `tempo_app` with `NOBYPASSRLS`).
 */
internal object PostgresTestHarness {
    fun createContainer(): PostgreSQLContainer =
        PostgreSQLContainer(POSTGRES_IMAGE)
            .withDatabaseName(TEST_DB_NAME)
            .withUsername(TEST_MIGRATOR_USER)
            .withPassword(TEST_MIGRATOR_PASSWORD)

    fun migratorConfig(container: PostgreSQLContainer): MigrationConfig =
        MigrationConfig(
            jdbcUrl = container.jdbcUrl,
            username = container.username,
            password = container.password,
        )

    fun appDatabaseConfig(
        container: PostgreSQLContainer,
        environment: DatabaseEnvironment = DatabaseEnvironment.PRODUCTION,
        maximumPoolSize: Int = 4,
        seedLocalData: Boolean = false,
    ): DatabaseConfig =
        DatabaseConfig(
            environment = environment,
            appJdbcUrl = container.jdbcUrl,
            appUsername = TEST_APP_USER,
            appPassword = TEST_APP_PASSWORD,
            migratorConfig = migratorConfig(container),
            seedLocalData = seedLocalData,
            maximumPoolSize = maximumPoolSize,
            minimumIdle = 1,
            poolName = "tempo-test-app-pool",
        )

    /**
     * Provisions the restricted `tempo_app` role (`NOBYPASSRLS`) using the migrator connection,
     * mirroring `docker/postgres/init/01-init-roles.sql`.
     */
    fun provisionRestrictedAppRole(container: PostgreSQLContainer) {
        val initRoleSql =
            """
            DO $$
            BEGIN
                IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = '$TEST_APP_USER') THEN
                    CREATE ROLE $TEST_APP_USER
                        LOGIN
                        NOSUPERUSER
                        NOCREATEDB
                        NOCREATEROLE
                        NOINHERIT
                        NOREPLICATION
                        NOBYPASSRLS
                        PASSWORD '$TEST_APP_PASSWORD';
                END IF;
                EXECUTE format('GRANT CONNECT ON DATABASE %I TO $TEST_APP_USER', current_database());
            END
            $$;
            REVOKE CREATE ON SCHEMA public FROM PUBLIC;
            GRANT USAGE ON SCHEMA public TO $TEST_APP_USER;
            """.trimIndent()

        HikariDataSourceFactory.createMigratorDataSource(migratorConfig(container)).use { ds ->
            ds.connection.use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute(initRoleSql)
                }
            }
        }
    }

    fun provisionAndMigrate(container: PostgreSQLContainer): MigrationSummary {
        provisionRestrictedAppRole(container)
        return DatabaseMigrator().migrate(migratorConfig(container))
    }

    fun createAppClient(
        container: PostgreSQLContainer,
        maximumPoolSize: Int = 4,
    ): PostgresDatabaseClient {
        val config =
            appDatabaseConfig(
                container = container,
                environment = DatabaseEnvironment.PRODUCTION,
                maximumPoolSize = maximumPoolSize,
                seedLocalData = false,
            )
        val dataSource: HikariDataSource = HikariDataSourceFactory.createRuntimeDataSource(config)
        return PostgresDatabaseClient(dataSource = dataSource)
    }

    fun extractSqlState(error: Throwable): String? {
        var current: Throwable? = error
        while (current != null) {
            if (current is SQLException && current.sqlState != null) {
                return current.sqlState
            }
            current = current.cause
        }
        return null
    }
}
