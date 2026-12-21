package com.mandrecode.tempo.backend.core.config

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Target runtime environment for the Tempo backend service.
 */
enum class AppEnvironment(
    val envValue: String,
) {
    DEVELOPMENT("development"),
    STAGING("staging"),
    PRODUCTION("production"),
    ;

    val isDevelopment: Boolean
        get() = this == DEVELOPMENT

    companion object {
        fun parse(raw: String): AppEnvironment? {
            val normalized = raw.trim().lowercase()
            return entries.firstOrNull { it.envValue == normalized }
        }
    }
}

/**
 * Console log rendering format.
 */
enum class LogFormat {
    PRETTY,
    JSON,
    ;

    companion object {
        fun parse(raw: String): LogFormat? {
            val normalized = raw.trim().uppercase()
            return entries.firstOrNull { it.name == normalized }
        }
    }
}

/**
 * Wrapper for sensitive configuration values that prevents accidental leakage through [toString]
 * or log interpolation.
 */
class SecretValue(
    val value: String,
) {
    override fun toString(): String = REDACTED

    override fun equals(other: Any?): Boolean = other is SecretValue && value == other.value

    override fun hashCode(): Int = value.hashCode()

    companion object {
        const val REDACTED = "[REDACTED]"
    }
}

/**
 * Thrown at service startup when one or more required or provided configuration keys fail validation.
 */
class AppConfigException(
    val errors: List<String>,
) : IllegalArgumentException(buildMessage(errors)) {
    companion object {
        private fun buildMessage(errors: List<String>): String =
            buildString {
                append("Invalid backend configuration (")
                append(errors.size)
                append(if (errors.size == 1) " error" else " errors")
                append("):")
                errors.forEach { error ->
                    append("\n - ")
                    append(error)
                }
            }
    }
}

/**
 * Validated, immutable runtime configuration for `:backend`.
 */
data class AppConfig(
    val environment: AppEnvironment,
    val port: Int,
    val databaseUrl: SecretValue,
    val logFormat: LogFormat,
    val readinessTimeoutMs: Int,
) {
    val readinessTimeout: Duration
        get() = readinessTimeoutMs.milliseconds

    fun toSafeSummary(): String =
        "AppConfig(environment=${environment.envValue}, port=$port, logFormat=$logFormat, " +
            "readinessTimeoutMs=$readinessTimeoutMs, databaseUrl=${SecretValue.REDACTED})"

    override fun toString(): String = toSafeSummary()

    companion object {
        const val ENV_TEMPO_ENV = "TEMPO_ENV"
        const val ENV_PORT = "PORT"
        const val ENV_DATABASE_URL = "DATABASE_URL"
        const val ENV_LOG_FORMAT = "LOG_FORMAT"
        const val ENV_READINESS_TIMEOUT_MS = "READINESS_TIMEOUT_MS"

        const val DEFAULT_PORT = 8080
        const val MIN_PORT = 1
        const val MAX_PORT = 65535
        const val DEFAULT_READINESS_TIMEOUT_MS = 2000
        const val DEV_DEFAULT_DATABASE_URL = "jdbc:postgresql://localhost:5432/tempo"

        fun fromEnv(env: Map<String, String>): AppConfig {
            val errors = mutableListOf<String>()

            val environment = parseEnvironment(env[ENV_TEMPO_ENV], errors)
            val port = parsePort(env[ENV_PORT], errors)
            val databaseUrl = parseDatabaseUrl(env[ENV_DATABASE_URL], environment, errors)
            val logFormat = parseLogFormat(env[ENV_LOG_FORMAT], environment, errors)
            val readinessTimeoutMs = parseReadinessTimeoutMs(env[ENV_READINESS_TIMEOUT_MS], errors)

            if (errors.isNotEmpty()) {
                throw AppConfigException(errors.toList())
            }

            return AppConfig(
                environment = checkNotNull(environment),
                port = checkNotNull(port),
                databaseUrl = checkNotNull(databaseUrl),
                logFormat = checkNotNull(logFormat),
                readinessTimeoutMs = checkNotNull(readinessTimeoutMs),
            )
        }

        fun devDefaults(): AppConfig = fromEnv(mapOf(ENV_TEMPO_ENV to AppEnvironment.DEVELOPMENT.envValue))

        private fun parseEnvironment(
            raw: String?,
            errors: MutableList<String>,
        ): AppEnvironment? {
            if (raw.isNullOrBlank()) {
                return AppEnvironment.DEVELOPMENT
            }
            val parsed = AppEnvironment.parse(raw)
            if (parsed == null) {
                val allowed = AppEnvironment.entries.joinToString(", ") { it.envValue }
                errors += "$ENV_TEMPO_ENV: invalid value '${raw.trim()}'; expected one of [$allowed]"
            }
            return parsed
        }

        private fun parsePort(
            raw: String?,
            errors: MutableList<String>,
        ): Int? =
            if (raw.isNullOrBlank()) {
                DEFAULT_PORT
            } else {
                val parsed = raw.trim().toIntOrNull()
                if (parsed == null || parsed !in MIN_PORT..MAX_PORT) {
                    errors += "$ENV_PORT: invalid value '${raw.trim()}'; expected integer in $MIN_PORT..$MAX_PORT"
                    null
                } else {
                    parsed
                }
            }

        private fun parseDatabaseUrl(
            raw: String?,
            environment: AppEnvironment?,
            errors: MutableList<String>,
        ): SecretValue? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isNotEmpty()) {
                return SecretValue(trimmed)
            }
            return when (environment) {
                AppEnvironment.DEVELOPMENT -> {
                    SecretValue(DEV_DEFAULT_DATABASE_URL)
                }

                AppEnvironment.STAGING, AppEnvironment.PRODUCTION -> {
                    errors += "$ENV_DATABASE_URL: required non-blank value when $ENV_TEMPO_ENV=${environment.envValue}"
                    null
                }

                null -> {
                    null
                }
            }
        }

        private fun parseLogFormat(
            raw: String?,
            environment: AppEnvironment?,
            errors: MutableList<String>,
        ): LogFormat? {
            if (raw.isNullOrBlank()) {
                return when (environment) {
                    AppEnvironment.DEVELOPMENT -> LogFormat.PRETTY
                    AppEnvironment.STAGING, AppEnvironment.PRODUCTION -> LogFormat.JSON
                    null -> null
                }
            }
            val parsed = LogFormat.parse(raw)
            if (parsed == null) {
                val allowed = LogFormat.entries.joinToString(", ") { it.name }
                errors += "$ENV_LOG_FORMAT: invalid value '${raw.trim()}'; expected one of [$allowed]"
            }
            return parsed
        }

        private fun parseReadinessTimeoutMs(
            raw: String?,
            errors: MutableList<String>,
        ): Int? =
            if (raw.isNullOrBlank()) {
                DEFAULT_READINESS_TIMEOUT_MS
            } else {
                val parsed = raw.trim().toIntOrNull()
                if (parsed == null || parsed <= 0) {
                    errors += "$ENV_READINESS_TIMEOUT_MS: invalid value '${raw.trim()}'; expected a positive integer"
                    null
                } else {
                    parsed
                }
            }
    }
}
