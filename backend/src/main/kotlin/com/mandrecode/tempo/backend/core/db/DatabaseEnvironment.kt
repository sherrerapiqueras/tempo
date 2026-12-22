package com.mandrecode.tempo.backend.core.db

/**
 * Deployment environment parsed from `TEMPO_ENV` to gate local-only database behaviors
 * (automatic startup migrations and local fixture seeding).
 *
 * Defaults fail-safe to [PRODUCTION] when `TEMPO_ENV` is unset or blank so startup
 * auto-migration and local seeding can never run accidentally.
 */
enum class DatabaseEnvironment {
    LOCAL,
    TESTING,
    PRODUCTION,
    ;

    val isLocal: Boolean
        get() = this == LOCAL

    companion object {
        const val ENV_KEY: String = "TEMPO_ENV"

        fun parse(rawValue: String?): DatabaseEnvironment {
            if (rawValue.isNullOrBlank()) {
                return PRODUCTION
            }
            return when (rawValue.trim().lowercase()) {
                "local" -> {
                    LOCAL
                }

                "testing" -> {
                    TESTING
                }

                "production" -> {
                    PRODUCTION
                }

                else -> {
                    throw IllegalArgumentException(
                        "Invalid $ENV_KEY value '$rawValue': expected 'local', 'testing', or 'production'",
                    )
                }
            }
        }
    }
}
