package com.mandrecode.tempo.backend.core.db

/**
 * Deployment environment parsed from `TEMPO_ENV` to gate local-only database behaviors
 * (automatic startup migrations and development fixture seeding).
 *
 * Defaults fail-safe to [PRODUCTION] when `TEMPO_ENV` is unset or blank so startup
 * auto-migration and dev seeding can never run accidentally.
 */
enum class DatabaseEnvironment {
    DEVELOPMENT,
    STAGING,
    PRODUCTION,
    ;

    val isDevelopment: Boolean
        get() = this == DEVELOPMENT

    companion object {
        const val ENV_KEY: String = "TEMPO_ENV"

        fun parse(rawValue: String?): DatabaseEnvironment {
            if (rawValue.isNullOrBlank()) {
                return PRODUCTION
            }
            return when (rawValue.trim().lowercase()) {
                "development" -> {
                    DEVELOPMENT
                }

                "staging" -> {
                    STAGING
                }

                "production" -> {
                    PRODUCTION
                }

                else -> {
                    throw IllegalArgumentException(
                        "Invalid $ENV_KEY value '$rawValue': expected 'development', 'staging', or 'production'",
                    )
                }
            }
        }
    }
}
