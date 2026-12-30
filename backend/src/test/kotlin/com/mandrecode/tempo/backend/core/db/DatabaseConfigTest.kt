package com.mandrecode.tempo.backend.core.db

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class DatabaseConfigTest {
    @Test
    fun `fromEnv uses local compose defaults in local`() {
        val config = DatabaseConfig.fromEnv(mapOf("TEMPO_ENV" to "local"))

        assertThat(config.environment).isEqualTo(DatabaseEnvironment.LOCAL)
        assertThat(config.appJdbcUrl).isEqualTo("jdbc:postgresql://localhost:5432/tempo")
        assertThat(config.appUsername).isEqualTo("tempo_app")
        assertThat(config.appPassword).isEqualTo("tempo_app_dev")
        assertThat(config.shouldAutoMigrateOnStartup).isTrue()
        assertThat(config.shouldSeedOnStartup).isTrue()
        assertThat(config.migratorConfig).isNotNull()
        assertThat(config.migratorConfig?.username).isEqualTo("tempo_migrator")
    }

    @Test
    fun `fromEnv respects explicit overrides in local`() {
        val config =
            DatabaseConfig.fromEnv(
                mapOf(
                    "TEMPO_ENV" to "local",
                    "DATABASE_URL" to "jdbc:postgresql://db.local:5433/custom",
                    "DATABASE_APP_USER" to "custom_app",
                    "DATABASE_APP_PASSWORD" to "custom_app_secret",
                    "DATABASE_MIGRATOR_URL" to "jdbc:postgresql://direct.local:5433/custom",
                    "DATABASE_MIGRATOR_USER" to "custom_migrator",
                    "DATABASE_MIGRATOR_PASSWORD" to "custom_migrator_secret",
                    "DATABASE_MAX_POOL_SIZE" to "4",
                    "DATABASE_SEED_LOCAL_DATA" to "false",
                ),
            )

        assertThat(config.appJdbcUrl).isEqualTo("jdbc:postgresql://db.local:5433/custom")
        assertThat(config.appUsername).isEqualTo("custom_app")
        assertThat(config.maximumPoolSize).isEqualTo(4)
        assertThat(config.shouldAutoMigrateOnStartup).isTrue()
        assertThat(config.shouldSeedOnStartup).isFalse()
        assertThat(config.migratorConfig?.jdbcUrl).isEqualTo("jdbc:postgresql://direct.local:5433/custom")
        assertThat(config.migratorConfig?.username).isEqualTo("custom_migrator")
    }

    @Test
    fun `fromEnv requires explicit DATABASE_URL in testing and production and disables local flags`() {
        assertThrows<IllegalArgumentException> {
            DatabaseConfig.fromEnv(mapOf("TEMPO_ENV" to "testing"))
        }
        assertThrows<IllegalArgumentException> {
            DatabaseConfig.fromEnv(mapOf("TEMPO_ENV" to "production"))
        }
        assertThrows<IllegalArgumentException> {
            DatabaseConfig.fromEnv(emptyMap())
        }

        val prodConfig =
            DatabaseConfig.fromEnv(
                mapOf(
                    "TEMPO_ENV" to "production",
                    "DATABASE_URL" to "jdbc:postgresql://ep-pooler.eu-central-1.aws.neon.tech/tempo?sslmode=require",
                    "DATABASE_APP_USER" to "tempo_app",
                    "DATABASE_APP_PASSWORD" to "prod-secret",
                ),
            )

        assertThat(prodConfig.environment).isEqualTo(DatabaseEnvironment.PRODUCTION)
        assertThat(prodConfig.shouldAutoMigrateOnStartup).isFalse()
        assertThat(prodConfig.shouldSeedOnStartup).isFalse()
        assertThat(prodConfig.migratorConfig).isNull()
    }

    @Test
    fun `fromEnv rejects local seeding outside local`() {
        assertThrows<IllegalArgumentException> {
            DatabaseConfig.fromEnv(
                mapOf(
                    "TEMPO_ENV" to "testing",
                    "DATABASE_URL" to "jdbc:postgresql://testing.internal/tempo",
                    "DATABASE_SEED_LOCAL_DATA" to "true",
                ),
            )
        }
        assertThrows<IllegalArgumentException> {
            DatabaseConfig(
                environment = DatabaseEnvironment.PRODUCTION,
                appJdbcUrl = "jdbc:postgresql://prod.internal/tempo",
                seedLocalData = true,
            )
        }
    }

    @Test
    fun `config validation rejects invalid JDBC URLs, pool settings, and booleans`() {
        assertThrows<IllegalArgumentException> {
            DatabaseConfig(
                environment = DatabaseEnvironment.LOCAL,
                appJdbcUrl = "jdbc:h2:mem:test",
            )
        }
        assertThrows<IllegalArgumentException> {
            DatabaseConfig(
                environment = DatabaseEnvironment.LOCAL,
                appJdbcUrl = "jdbc:postgresql://localhost:5432/tempo",
                maximumPoolSize = 0,
            )
        }
        assertThrows<IllegalArgumentException> {
            DatabaseConfig(
                environment = DatabaseEnvironment.LOCAL,
                appJdbcUrl = "jdbc:postgresql://localhost:5432/tempo",
                maximumPoolSize = 2,
                minimumIdle = 5,
            )
        }
        assertThrows<IllegalArgumentException> {
            DatabaseConfig.fromEnv(
                mapOf(
                    "TEMPO_ENV" to "local",
                    "DATABASE_MAX_POOL_SIZE" to "not-a-number",
                ),
            )
        }
        assertThrows<IllegalArgumentException> {
            DatabaseConfig.fromEnv(
                mapOf(
                    "TEMPO_ENV" to "local",
                    "DATABASE_SEED_LOCAL_DATA" to "yes",
                ),
            )
        }
    }

    @Test
    fun `config validation rejects non-positive timeouts, non-positive pool env, and invalid MigrationConfig`() {
        assertThrows<IllegalArgumentException> {
            DatabaseConfig.fromEnv(
                mapOf(
                    "TEMPO_ENV" to "local",
                    "DATABASE_MAX_POOL_SIZE" to "0",
                ),
            )
        }
        assertThrows<IllegalArgumentException> {
            DatabaseConfig(
                environment = DatabaseEnvironment.LOCAL,
                appJdbcUrl = "jdbc:postgresql://localhost:5432/tempo",
                connectionTimeoutMs = 0L,
            )
        }
        assertThrows<IllegalArgumentException> {
            DatabaseConfig(
                environment = DatabaseEnvironment.LOCAL,
                appJdbcUrl = "jdbc:postgresql://localhost:5432/tempo",
                idleTimeoutMs = 0L,
            )
        }
        assertThrows<IllegalArgumentException> {
            DatabaseConfig(
                environment = DatabaseEnvironment.LOCAL,
                appJdbcUrl = "jdbc:postgresql://localhost:5432/tempo",
                maxLifetimeMs = 0L,
            )
        }
        assertThrows<IllegalArgumentException> {
            MigrationConfig(jdbcUrl = "jdbc:h2:mem:test")
        }
        assertThrows<IllegalArgumentException> {
            MigrationConfig(
                jdbcUrl = "jdbc:postgresql://localhost:5432/tempo",
                locations = emptyList(),
            )
        }
    }

    @Test
    fun `config validation handles keepaliveTimeMs and initializationFailTimeoutMs bounds`() {
        assertThrows<IllegalArgumentException> {
            DatabaseConfig(
                environment = DatabaseEnvironment.LOCAL,
                appJdbcUrl = "jdbc:postgresql://localhost:5432/tempo",
                keepaliveTimeMs = -1L,
            )
        }
        assertThrows<IllegalArgumentException> {
            DatabaseConfig(
                environment = DatabaseEnvironment.LOCAL,
                appJdbcUrl = "jdbc:postgresql://localhost:5432/tempo",
                initializationFailTimeoutMs = -2L,
            )
        }
        val overridden =
            DatabaseConfig(
                environment = DatabaseEnvironment.LOCAL,
                appJdbcUrl = "jdbc:postgresql://localhost:5432/tempo",
                keepaliveTimeMs = 60_000L,
                initializationFailTimeoutMs = 0L,
            )
        assertThat(overridden.keepaliveTimeMs).isEqualTo(60_000L)
        assertThat(overridden.initializationFailTimeoutMs).isEqualTo(0L)
    }

    @Test
    fun `fromEnv wires explicit migrator URL in production without enabling auto-migrate`() {
        val prodWithMigrator =
            DatabaseConfig.fromEnv(
                mapOf(
                    "TEMPO_ENV" to "production",
                    "DATABASE_URL" to "jdbc:postgresql://pooler.example/tempo",
                    "DATABASE_MIGRATOR_URL" to "jdbc:postgresql://direct.example/tempo",
                    "DATABASE_MIGRATOR_USER" to "tempo_migrator",
                    "DATABASE_MIGRATOR_PASSWORD" to "mig-secret",
                    "DATABASE_SEED_LOCAL_DATA" to "false",
                ),
            )

        assertThat(prodWithMigrator.shouldAutoMigrateOnStartup).isFalse()
        assertThat(prodWithMigrator.shouldSeedOnStartup).isFalse()
        assertThat(prodWithMigrator.migratorConfig?.jdbcUrl).isEqualTo("jdbc:postgresql://direct.example/tempo")
        assertThat(prodWithMigrator.toString()).doesNotContain("mig-secret")
    }

    @Test
    fun `toString redacts passwords and embedded JDBC credentials`() {
        val config =
            DatabaseConfig(
                environment = DatabaseEnvironment.TESTING,
                appJdbcUrl =
                    "jdbc:postgresql://tempo_app:super-secret-url@db.example/tempo" +
                        "?password=query-secret&sslmode=require",
                appUsername = "tempo_app",
                appPassword = "explicit-app-password",
                migratorConfig =
                    MigrationConfig(
                        jdbcUrl =
                            "jdbc:postgresql://migrator:mig-url-secret@db.example/tempo" +
                                "?password=mig-query-secret",
                        username = "tempo_migrator",
                        password = "explicit-migrator-password",
                    ),
                seedLocalData = false,
            )

        val rendered = config.toString()

        assertThat(rendered).doesNotContain("super-secret-url")
        assertThat(rendered).doesNotContain("query-secret")
        assertThat(rendered).doesNotContain("explicit-app-password")
        assertThat(rendered).doesNotContain("mig-url-secret")
        assertThat(rendered).doesNotContain("mig-query-secret")
        assertThat(rendered).doesNotContain("explicit-migrator-password")
        assertThat(rendered).contains("appPassword=***")
        assertThat(rendered).contains("password=***")
    }

    @Test
    fun `HikariDataSourceFactory configures PgBouncer-safe runtime settings`() {
        val config = DatabaseConfig.fromEnv(mapOf("TEMPO_ENV" to "local"))
        val runtimeHikari = HikariDataSourceFactory.buildRuntimeHikariConfig(config)
        val migratorHikari = HikariDataSourceFactory.buildMigratorHikariConfig(requireNotNull(config.migratorConfig))

        assertThat(runtimeHikari.driverClassName).isEqualTo("org.postgresql.Driver")
        assertThat(runtimeHikari.isAutoCommit).isFalse()
        assertThat(runtimeHikari.transactionIsolation).isEqualTo("TRANSACTION_READ_COMMITTED")
        assertThat(runtimeHikari.dataSourceProperties.getProperty("prepareThreshold")).isEqualTo("0")
        assertThat(runtimeHikari.username).isEqualTo("tempo_app")
        assertThat(runtimeHikari.minimumIdle).isEqualTo(0)
        assertThat(runtimeHikari.idleTimeout).isEqualTo(60_000L)
        assertThat(runtimeHikari.keepaliveTime).isEqualTo(0L)
        assertThat(runtimeHikari.initializationFailTimeout).isEqualTo(-1L)

        assertThat(migratorHikari.driverClassName).isEqualTo("org.postgresql.Driver")
        assertThat(migratorHikari.isAutoCommit).isTrue()
        assertThat(migratorHikari.maximumPoolSize).isEqualTo(2)
        assertThat(migratorHikari.keepaliveTime).isEqualTo(0L)
        assertThat(migratorHikari.username).isEqualTo("tempo_migrator")
    }

    @Test
    fun `createRuntimeDataSource initializes lazily without opening a startup connection`() {
        val config =
            DatabaseConfig(
                environment = DatabaseEnvironment.TESTING,
                appJdbcUrl = "jdbc:postgresql://127.0.0.1:1/tempo",
                connectionTimeoutMs = 500L,
                seedLocalData = false,
            )

        HikariDataSourceFactory.createRuntimeDataSource(config).use { dataSource ->
            assertThat(dataSource.hikariPoolMXBean.totalConnections).isEqualTo(0)
        }
    }
}
