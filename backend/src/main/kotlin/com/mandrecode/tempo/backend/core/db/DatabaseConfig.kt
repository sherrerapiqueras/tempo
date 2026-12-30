package com.mandrecode.tempo.backend.core.db

private const val DEFAULT_LOCAL_JDBC_URL = "jdbc:postgresql://localhost:5432/tempo"
private const val DEFAULT_LOCAL_APP_USER = "tempo_app"
private const val DEFAULT_LOCAL_APP_PASSWORD = "tempo_app_dev"
private const val DEFAULT_LOCAL_MIGRATOR_USER = "tempo_migrator"
private const val DEFAULT_LOCAL_MIGRATOR_PASSWORD = "tempo_migrator_dev"
private const val DEFAULT_MAX_POOL_SIZE = 10
private const val DEFAULT_MINIMUM_IDLE = 0
private const val DEFAULT_CONNECTION_TIMEOUT_MS = 10_000L
private const val DEFAULT_IDLE_TIMEOUT_MS = 60_000L
private const val DEFAULT_MAX_LIFETIME_MS = 1_800_000L
private const val DEFAULT_KEEPALIVE_TIME_MS = 0L
private const val DEFAULT_INITIALIZATION_FAIL_TIMEOUT_MS = -1L
private const val JDBC_POSTGRES_PREFIX = "jdbc:postgresql:"

private val URL_PASSWORD_REGEX = Regex("(?i)(password=)([^&]+)")
private val URL_USERINFO_REGEX = Regex("(jdbc:postgresql://)([^/@:]+):([^/@]+)@")

/**
 * Redacts credentials embedded in a JDBC URL so secrets never appear in logs or exception strings.
 */
internal fun redactJdbcUrl(jdbcUrl: String): String =
    jdbcUrl
        .replace(URL_USERINFO_REGEX, "$1$2:***@")
        .replace(URL_PASSWORD_REGEX, "$1***")

/**
 * Validated configuration for Flyway migrations executed under the privileged `tempo_migrator` role.
 */
data class MigrationConfig(
    val jdbcUrl: String,
    val username: String? = null,
    val password: String? = null,
    val locations: List<String> = listOf(DatabaseMigrator.DEFAULT_MIGRATION_LOCATION),
) {
    init {
        require(jdbcUrl.startsWith(JDBC_POSTGRES_PREFIX)) {
            "Migration JDBC URL must start with '$JDBC_POSTGRES_PREFIX'"
        }
        require(locations.isNotEmpty() && locations.all { it.isNotBlank() }) {
            "Migration locations must contain at least one non-blank path"
        }
    }

    override fun toString(): String =
        "MigrationConfig(jdbcUrl='${redactJdbcUrl(jdbcUrl)}', username=${username ?: "<embedded>"}, " +
            "password=***, locations=$locations)"
}

/**
 * Typed PostgreSQL connection and lifecycle configuration for `:backend`.
 *
 * Separates the restricted runtime role (`tempo_app`, `NOBYPASSRLS`) from the optional privileged
 * migration role (`tempo_migrator`) and ensures secrets are always redacted in [toString].
 */
data class DatabaseConfig(
    val environment: DatabaseEnvironment,
    val appJdbcUrl: String,
    val appUsername: String? = null,
    val appPassword: String? = null,
    val migratorConfig: MigrationConfig? = null,
    val seedLocalData: Boolean = environment.isLocal,
    val maximumPoolSize: Int = DEFAULT_MAX_POOL_SIZE,
    val minimumIdle: Int = DEFAULT_MINIMUM_IDLE,
    val connectionTimeoutMs: Long = DEFAULT_CONNECTION_TIMEOUT_MS,
    val idleTimeoutMs: Long = DEFAULT_IDLE_TIMEOUT_MS,
    val maxLifetimeMs: Long = DEFAULT_MAX_LIFETIME_MS,
    val keepaliveTimeMs: Long = DEFAULT_KEEPALIVE_TIME_MS,
    val initializationFailTimeoutMs: Long = DEFAULT_INITIALIZATION_FAIL_TIMEOUT_MS,
    val poolName: String = "tempo-app-pool",
) {
    init {
        require(appJdbcUrl.startsWith(JDBC_POSTGRES_PREFIX)) {
            "Runtime DATABASE_URL must start with '$JDBC_POSTGRES_PREFIX'"
        }
        require(maximumPoolSize > 0) {
            "maximumPoolSize must be positive, was $maximumPoolSize"
        }
        require(minimumIdle in 0..maximumPoolSize) {
            "minimumIdle ($minimumIdle) must be between 0 and maximumPoolSize ($maximumPoolSize)"
        }
        require(connectionTimeoutMs > 0) {
            "connectionTimeoutMs must be positive, was $connectionTimeoutMs"
        }
        require(idleTimeoutMs > 0) {
            "idleTimeoutMs must be positive, was $idleTimeoutMs"
        }
        require(maxLifetimeMs > 0) {
            "maxLifetimeMs must be positive, was $maxLifetimeMs"
        }
        require(keepaliveTimeMs >= 0L) {
            "keepaliveTimeMs must be non-negative, was $keepaliveTimeMs"
        }
        require(initializationFailTimeoutMs >= -1L) {
            "initializationFailTimeoutMs must be >= -1, was $initializationFailTimeoutMs"
        }
        require(!seedLocalData || environment.isLocal) {
            "Local seed data cannot be enabled when TEMPO_ENV=$environment"
        }
    }

    val shouldAutoMigrateOnStartup: Boolean
        get() = environment.isLocal

    val shouldSeedOnStartup: Boolean
        get() = environment.isLocal && seedLocalData

    override fun toString(): String =
        "DatabaseConfig(environment=$environment, appJdbcUrl='${redactJdbcUrl(appJdbcUrl)}', " +
            "appUsername=${appUsername ?: "<embedded>"}, appPassword=***, " +
            "migratorConfig=$migratorConfig, seedLocalData=$seedLocalData, " +
            "maximumPoolSize=$maximumPoolSize, minimumIdle=$minimumIdle, " +
            "keepaliveTimeMs=$keepaliveTimeMs, initializationFailTimeoutMs=$initializationFailTimeoutMs, " +
            "poolName='$poolName')"

    companion object {
        const val DATABASE_URL_ENV: String = "DATABASE_URL"
        const val DATABASE_APP_USER_ENV: String = "DATABASE_APP_USER"
        const val DATABASE_APP_PASSWORD_ENV: String = "DATABASE_APP_PASSWORD"
        const val DATABASE_MIGRATOR_URL_ENV: String = "DATABASE_MIGRATOR_URL"
        const val DATABASE_MIGRATOR_USER_ENV: String = "DATABASE_MIGRATOR_USER"
        const val DATABASE_MIGRATOR_PASSWORD_ENV: String = "DATABASE_MIGRATOR_PASSWORD"
        const val DATABASE_MAX_POOL_SIZE_ENV: String = "DATABASE_MAX_POOL_SIZE"
        const val DATABASE_SEED_LOCAL_DATA_ENV: String = "DATABASE_SEED_LOCAL_DATA"

        fun fromEnv(env: Map<String, String>): DatabaseConfig {
            val environment = DatabaseEnvironment.parse(env[DatabaseEnvironment.ENV_KEY])
            val appJdbcUrl = resolveAppJdbcUrl(environment, env)
            val appUsername =
                env[DATABASE_APP_USER_ENV]?.takeIf { it.isNotBlank() }
                    ?: if (environment.isLocal) DEFAULT_LOCAL_APP_USER else null
            val appPassword =
                env[DATABASE_APP_PASSWORD_ENV]?.takeIf { it.isNotBlank() }
                    ?: if (environment.isLocal) DEFAULT_LOCAL_APP_PASSWORD else null
            val maxPoolSize = parseMaxPoolSize(env[DATABASE_MAX_POOL_SIZE_ENV])
            val seedLocalData = parseSeedLocalData(environment, env[DATABASE_SEED_LOCAL_DATA_ENV])
            val migratorConfig = resolveMigratorConfig(environment, env, appJdbcUrl)

            return DatabaseConfig(
                environment = environment,
                appJdbcUrl = appJdbcUrl,
                appUsername = appUsername,
                appPassword = appPassword,
                migratorConfig = migratorConfig,
                seedLocalData = seedLocalData,
                maximumPoolSize = maxPoolSize,
                minimumIdle = minOf(DEFAULT_MINIMUM_IDLE, maxPoolSize),
            )
        }

        private fun resolveAppJdbcUrl(
            environment: DatabaseEnvironment,
            env: Map<String, String>,
        ): String {
            val rawUrl = env[DATABASE_URL_ENV]?.trim()?.takeIf { it.isNotEmpty() }
            if (rawUrl != null) {
                return rawUrl
            }
            require(environment.isLocal) {
                "Missing required $DATABASE_URL_ENV for environment $environment"
            }
            return DEFAULT_LOCAL_JDBC_URL
        }

        private fun resolveMigratorConfig(
            environment: DatabaseEnvironment,
            env: Map<String, String>,
            appJdbcUrl: String,
        ): MigrationConfig? {
            val migratorUrl = env[DATABASE_MIGRATOR_URL_ENV]?.trim()?.takeIf { it.isNotEmpty() }
            val migratorUser = env[DATABASE_MIGRATOR_USER_ENV]?.takeIf { it.isNotBlank() }
            val migratorPassword = env[DATABASE_MIGRATOR_PASSWORD_ENV]?.takeIf { it.isNotBlank() }

            return when {
                environment.isLocal -> {
                    MigrationConfig(
                        jdbcUrl = migratorUrl ?: appJdbcUrl,
                        username = migratorUser ?: DEFAULT_LOCAL_MIGRATOR_USER,
                        password = migratorPassword ?: DEFAULT_LOCAL_MIGRATOR_PASSWORD,
                    )
                }

                migratorUrl != null -> {
                    MigrationConfig(
                        jdbcUrl = migratorUrl,
                        username = migratorUser,
                        password = migratorPassword,
                    )
                }

                else -> {
                    null
                }
            }
        }

        private fun parseMaxPoolSize(raw: String?): Int {
            if (raw.isNullOrBlank()) {
                return DEFAULT_MAX_POOL_SIZE
            }
            val parsed =
                requireNotNull(raw.trim().toIntOrNull()) {
                    "Invalid $DATABASE_MAX_POOL_SIZE_ENV value '$raw': expected a positive integer"
                }
            require(parsed > 0) {
                "Invalid $DATABASE_MAX_POOL_SIZE_ENV value '$raw': expected a positive integer"
            }
            return parsed
        }

        private fun parseSeedLocalData(
            environment: DatabaseEnvironment,
            raw: String?,
        ): Boolean {
            if (raw.isNullOrBlank()) {
                return environment.isLocal
            }
            val parsed =
                when (raw.trim().lowercase()) {
                    "true" -> {
                        true
                    }

                    "false" -> {
                        false
                    }

                    else -> {
                        throw IllegalArgumentException(
                            "Invalid $DATABASE_SEED_LOCAL_DATA_ENV value '$raw': expected 'true' or 'false'",
                        )
                    }
                }
            require(!parsed || environment.isLocal) {
                "$DATABASE_SEED_LOCAL_DATA_ENV=true is forbidden when TEMPO_ENV=$environment"
            }
            return parsed
        }
    }
}
