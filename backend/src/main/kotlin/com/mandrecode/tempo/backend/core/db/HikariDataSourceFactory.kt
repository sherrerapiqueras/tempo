package com.mandrecode.tempo.backend.core.db

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource

private const val POSTGRES_DRIVER_CLASS = "org.postgresql.Driver"
private const val READ_COMMITTED_ISOLATION = "TRANSACTION_READ_COMMITTED"
private const val MIGRATOR_MAX_POOL_SIZE = 2
private const val MIGRATOR_CONNECTION_TIMEOUT_MS = 10_000L

/**
 * Creates HikariCP [HikariDataSource] pools configured for PostgreSQL, Neon PgBouncer transaction
 * pooling (`isAutoCommit = false`, `prepareThreshold = 0`), and Neon scale-to-zero defaults
 * (`minimumIdle = 0`, `keepaliveTime = 0`, `idleTimeout = 60s`, `initializationFailTimeout = -1`).
 */
object HikariDataSourceFactory {
    fun createRuntimeDataSource(config: DatabaseConfig): HikariDataSource {
        val hikariConfig = buildRuntimeHikariConfig(config)
        return HikariDataSource(hikariConfig)
    }

    fun createMigratorDataSource(config: MigrationConfig): HikariDataSource {
        val hikariConfig = buildMigratorHikariConfig(config)
        return HikariDataSource(hikariConfig)
    }

    internal fun buildRuntimeHikariConfig(config: DatabaseConfig): HikariConfig =
        HikariConfig().apply {
            driverClassName = POSTGRES_DRIVER_CLASS
            jdbcUrl = config.appJdbcUrl
            config.appUsername?.let { username = it }
            config.appPassword?.let { password = it }
            poolName = config.poolName
            maximumPoolSize = config.maximumPoolSize
            minimumIdle = config.minimumIdle
            connectionTimeout = config.connectionTimeoutMs
            idleTimeout = config.idleTimeoutMs
            maxLifetime = config.maxLifetimeMs
            keepaliveTime = config.keepaliveTimeMs
            initializationFailTimeout = config.initializationFailTimeoutMs
            isAutoCommit = false
            transactionIsolation = READ_COMMITTED_ISOLATION
            // PgBouncer transaction pooling best practice: avoid session-bound server prepared statements.
            addDataSourceProperty("prepareThreshold", "0")
            addDataSourceProperty("reWriteBatchedInserts", "true")
        }

    internal fun buildMigratorHikariConfig(config: MigrationConfig): HikariConfig =
        HikariConfig().apply {
            driverClassName = POSTGRES_DRIVER_CLASS
            jdbcUrl = config.jdbcUrl
            config.username?.let { username = it }
            config.password?.let { password = it }
            poolName = "tempo-migrator-pool"
            maximumPoolSize = MIGRATOR_MAX_POOL_SIZE
            minimumIdle = 0
            keepaliveTime = 0L
            connectionTimeout = MIGRATOR_CONNECTION_TIMEOUT_MS
            isAutoCommit = true
            transactionIsolation = READ_COMMITTED_ISOLATION
        }
}
