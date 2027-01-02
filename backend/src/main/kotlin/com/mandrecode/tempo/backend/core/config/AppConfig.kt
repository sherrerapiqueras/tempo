package com.mandrecode.tempo.backend.core.config

import java.net.URI
import java.net.URISyntaxException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Target runtime environment for the Tempo backend service.
 */
enum class AppEnvironment(
    val envValue: String,
) {
    LOCAL("local"),
    TESTING("testing"),
    PRODUCTION("production"),
    ;

    val isLocal: Boolean
        get() = this == LOCAL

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
    val authJwtSecret: SecretValue,
    val authJwtPreviousSecret: SecretValue? = null,
    val authTokenPepper: SecretValue,
    val authJwtIssuer: String = DEFAULT_AUTH_JWT_ISSUER,
    val googleOauthClientIds: List<String> = emptyList(),
    val googleWebClientId: String = "",
    val trustedProxyHops: Int = DEFAULT_TRUSTED_PROXY_HOPS,
    val inviteBaseUrl: String = DEFAULT_INVITE_BASE_URL,
    val androidAppLinksPackage: String = DEFAULT_ANDROID_APP_LINKS_PACKAGE,
    val androidAppLinksSha256Fingerprints: List<String> = emptyList(),
    val androidAppLinksDebugSha256Fingerprints: List<String> = emptyList(),
) {
    val readinessTimeout: Duration
        get() = readinessTimeoutMs.milliseconds

    fun toSafeSummary(): String {
        val previousSecretStatus = if (authJwtPreviousSecret != null) SecretValue.REDACTED else "null"
        return "AppConfig(environment=${environment.envValue}, port=$port, logFormat=$logFormat, " +
            "readinessTimeoutMs=$readinessTimeoutMs, databaseUrl=${SecretValue.REDACTED}, " +
            "authJwtSecret=${SecretValue.REDACTED}, authJwtPreviousSecret=$previousSecretStatus, " +
            "authTokenPepper=${SecretValue.REDACTED}, authJwtIssuer=$authJwtIssuer, " +
            "googleOauthClientIdsCount=${googleOauthClientIds.size}, " +
            "googleWebClientIdConfigured=${googleWebClientId.isNotEmpty()}, " +
            "trustedProxyHops=$trustedProxyHops, " +
            "inviteBaseUrl=$inviteBaseUrl, " +
            "androidAppLinksPackage=$androidAppLinksPackage, " +
            "androidAppLinksSha256FingerprintsCount=${androidAppLinksSha256Fingerprints.size}, " +
            "androidAppLinksDebugSha256FingerprintsCount=${androidAppLinksDebugSha256Fingerprints.size})"
    }

    override fun toString(): String = toSafeSummary()

    companion object {
        const val ENV_TEMPO_ENV = "TEMPO_ENV"
        const val ENV_PORT = "PORT"
        const val ENV_DATABASE_URL = "DATABASE_URL"
        const val ENV_LOG_FORMAT = "LOG_FORMAT"
        const val ENV_READINESS_TIMEOUT_MS = "READINESS_TIMEOUT_MS"
        const val ENV_AUTH_JWT_SECRET = "AUTH_JWT_SECRET"
        const val ENV_AUTH_JWT_PREVIOUS_SECRET = "AUTH_JWT_PREVIOUS_SECRET"
        const val ENV_AUTH_TOKEN_PEPPER = "AUTH_TOKEN_PEPPER"
        const val ENV_AUTH_JWT_ISSUER = "AUTH_JWT_ISSUER"
        const val ENV_GOOGLE_OAUTH_CLIENT_IDS = "GOOGLE_OAUTH_CLIENT_IDS"
        const val ENV_GOOGLE_WEB_CLIENT_ID = "GOOGLE_WEB_CLIENT_ID"
        const val ENV_TRUSTED_PROXY_HOPS = "TRUSTED_PROXY_HOPS"
        const val ENV_INVITE_BASE_URL = "INVITE_BASE_URL"
        const val ENV_ANDROID_APP_LINKS_PACKAGE = "ANDROID_APP_LINKS_PACKAGE"
        const val ENV_ANDROID_APP_LINKS_SHA256_FINGERPRINTS = "ANDROID_APP_LINKS_SHA256_FINGERPRINTS"
        const val ENV_ANDROID_APP_LINKS_DEBUG_SHA256_FINGERPRINTS = "ANDROID_APP_LINKS_DEBUG_SHA256_FINGERPRINTS"

        const val DEFAULT_PORT = 8080
        const val MIN_PORT = 1
        const val MAX_PORT = 65535
        const val DEFAULT_READINESS_TIMEOUT_MS = 2000
        const val DEFAULT_TRUSTED_PROXY_HOPS = 1
        const val MIN_SECRET_BYTES = 32
        const val DEFAULT_AUTH_JWT_ISSUER = "tempo-backend"
        const val LOCAL_DEFAULT_DATABASE_URL = "jdbc:postgresql://localhost:5432/tempo"
        const val LOCAL_DEFAULT_AUTH_JWT_SECRET = "tempo-local-dev-jwt-secret-change-in-production-32b"
        const val LOCAL_DEFAULT_AUTH_TOKEN_PEPPER = "tempo-local-dev-token-pepper-change-in-production-32b"
        const val LOCAL_DEFAULT_INVITE_BASE_URL = "http://localhost:8080"
        const val DEFAULT_INVITE_BASE_URL = "https://tempo.mandrecode.com"
        const val DEFAULT_ANDROID_APP_LINKS_PACKAGE = "com.mandrecode.tempo"

        fun fromEnv(env: Map<String, String>): AppConfig {
            val errors = mutableListOf<String>()

            val environment = parseEnvironment(env[ENV_TEMPO_ENV], errors)
            val port = parsePort(env[ENV_PORT], errors)
            val databaseUrl = parseDatabaseUrl(env[ENV_DATABASE_URL], environment, errors)
            val logFormat = parseLogFormat(env[ENV_LOG_FORMAT], environment, errors)
            val readinessTimeoutMs =
                parsePositiveInt(
                    ENV_READINESS_TIMEOUT_MS,
                    env[ENV_READINESS_TIMEOUT_MS],
                    DEFAULT_READINESS_TIMEOUT_MS,
                    errors,
                )
            val trustedProxyHops =
                parsePositiveInt(
                    ENV_TRUSTED_PROXY_HOPS,
                    env[ENV_TRUSTED_PROXY_HOPS],
                    DEFAULT_TRUSTED_PROXY_HOPS,
                    errors,
                )
            val authSecrets = parseAuthSecrets(env, environment, errors)
            val authJwtIssuer =
                env[ENV_AUTH_JWT_ISSUER]?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_AUTH_JWT_ISSUER
            val googleOauthClientIds = parseCommaSeparatedList(env[ENV_GOOGLE_OAUTH_CLIENT_IDS])
            val googleWebClientId = env[ENV_GOOGLE_WEB_CLIENT_ID]?.trim().orEmpty()
            val inviteSettings = parseInviteSettings(env, environment, errors)

            if (errors.isNotEmpty()) {
                throw AppConfigException(errors.toList())
            }

            return AppConfig(
                environment = checkNotNull(environment),
                port = checkNotNull(port),
                databaseUrl = checkNotNull(databaseUrl),
                logFormat = checkNotNull(logFormat),
                readinessTimeoutMs = checkNotNull(readinessTimeoutMs),
                authJwtSecret = checkNotNull(authSecrets.jwtSecret),
                authJwtPreviousSecret = authSecrets.jwtPreviousSecret,
                authTokenPepper = checkNotNull(authSecrets.tokenPepper),
                authJwtIssuer = authJwtIssuer,
                googleOauthClientIds = googleOauthClientIds,
                googleWebClientId = googleWebClientId,
                trustedProxyHops = checkNotNull(trustedProxyHops),
                inviteBaseUrl = checkNotNull(inviteSettings.inviteBaseUrl),
                androidAppLinksPackage = checkNotNull(inviteSettings.androidAppLinksPackage),
                androidAppLinksSha256Fingerprints = inviteSettings.releaseFingerprints,
                androidAppLinksDebugSha256Fingerprints = inviteSettings.debugFingerprints,
            )
        }

        private data class ParsedAuthSecrets(
            val jwtSecret: SecretValue?,
            val jwtPreviousSecret: SecretValue?,
            val tokenPepper: SecretValue?,
        )

        private fun parseAuthSecrets(
            env: Map<String, String>,
            environment: AppEnvironment?,
            errors: MutableList<String>,
        ): ParsedAuthSecrets =
            ParsedAuthSecrets(
                jwtSecret =
                    parseRequiredSecret(
                        key = ENV_AUTH_JWT_SECRET,
                        raw = env[ENV_AUTH_JWT_SECRET],
                        environment = environment,
                        localDefault = LOCAL_DEFAULT_AUTH_JWT_SECRET,
                        errors = errors,
                    ),
                jwtPreviousSecret =
                    parseOptionalSecret(
                        key = ENV_AUTH_JWT_PREVIOUS_SECRET,
                        raw = env[ENV_AUTH_JWT_PREVIOUS_SECRET],
                        errors = errors,
                    ),
                tokenPepper =
                    parseRequiredSecret(
                        key = ENV_AUTH_TOKEN_PEPPER,
                        raw = env[ENV_AUTH_TOKEN_PEPPER],
                        environment = environment,
                        localDefault = LOCAL_DEFAULT_AUTH_TOKEN_PEPPER,
                        errors = errors,
                    ),
            )

        fun localDefaults(): AppConfig = fromEnv(mapOf(ENV_TEMPO_ENV to AppEnvironment.LOCAL.envValue))

        private fun parseEnvironment(
            raw: String?,
            errors: MutableList<String>,
        ): AppEnvironment? {
            if (raw.isNullOrBlank()) {
                return AppEnvironment.PRODUCTION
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
                AppEnvironment.LOCAL -> {
                    SecretValue(LOCAL_DEFAULT_DATABASE_URL)
                }

                AppEnvironment.TESTING, AppEnvironment.PRODUCTION -> {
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
                    AppEnvironment.LOCAL -> LogFormat.PRETTY
                    AppEnvironment.TESTING, AppEnvironment.PRODUCTION -> LogFormat.JSON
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

        private fun parsePositiveInt(
            key: String,
            raw: String?,
            defaultValue: Int,
            errors: MutableList<String>,
        ): Int? =
            if (raw.isNullOrBlank()) {
                defaultValue
            } else {
                val parsed = raw.trim().toIntOrNull()
                if (parsed == null || parsed <= 0) {
                    errors += "$key: invalid value '${raw.trim()}'; expected a positive integer"
                    null
                } else {
                    parsed
                }
            }

        private fun parseRequiredSecret(
            key: String,
            raw: String?,
            environment: AppEnvironment?,
            localDefault: String,
            errors: MutableList<String>,
        ): SecretValue? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isNotEmpty()) {
                return validateSecretLength(key, trimmed, errors)
            }
            return when (environment) {
                AppEnvironment.LOCAL -> {
                    SecretValue(localDefault)
                }

                AppEnvironment.TESTING, AppEnvironment.PRODUCTION -> {
                    errors += "$key: required non-blank value when $ENV_TEMPO_ENV=${environment.envValue}"
                    null
                }

                null -> {
                    null
                }
            }
        }

        private fun parseOptionalSecret(
            key: String,
            raw: String?,
            errors: MutableList<String>,
        ): SecretValue? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) {
                return null
            }
            return validateSecretLength(key, trimmed, errors)
        }

        private fun validateSecretLength(
            key: String,
            trimmed: String,
            errors: MutableList<String>,
        ): SecretValue? =
            if (trimmed.toByteArray(Charsets.UTF_8).size < MIN_SECRET_BYTES) {
                // Never echo the secret value in configuration errors.
                errors += "$key: must be at least $MIN_SECRET_BYTES bytes (UTF-8)"
                null
            } else {
                SecretValue(trimmed)
            }
    }
}

private val ANDROID_PACKAGE_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
private val SHA256_FINGERPRINT_REGEX = Regex("^([0-9A-Fa-f]{2}:){31}[0-9A-Fa-f]{2}$")

private data class ParsedInviteSettings(
    val inviteBaseUrl: String?,
    val androidAppLinksPackage: String?,
    val releaseFingerprints: List<String>,
    val debugFingerprints: List<String>,
)

private fun parseInviteSettings(
    env: Map<String, String>,
    environment: AppEnvironment?,
    errors: MutableList<String>,
): ParsedInviteSettings =
    ParsedInviteSettings(
        inviteBaseUrl = parseInviteBaseUrl(env[AppConfig.ENV_INVITE_BASE_URL], environment, errors),
        androidAppLinksPackage = parseAndroidPackage(env[AppConfig.ENV_ANDROID_APP_LINKS_PACKAGE], errors),
        releaseFingerprints =
            parseSha256Fingerprints(
                key = AppConfig.ENV_ANDROID_APP_LINKS_SHA256_FINGERPRINTS,
                raw = env[AppConfig.ENV_ANDROID_APP_LINKS_SHA256_FINGERPRINTS],
                errors = errors,
            ),
        debugFingerprints =
            parseSha256Fingerprints(
                key = AppConfig.ENV_ANDROID_APP_LINKS_DEBUG_SHA256_FINGERPRINTS,
                raw = env[AppConfig.ENV_ANDROID_APP_LINKS_DEBUG_SHA256_FINGERPRINTS],
                errors = errors,
            ),
    )

private fun parseInviteBaseUrl(
    raw: String?,
    environment: AppEnvironment?,
    errors: MutableList<String>,
): String? {
    val trimmed = raw?.trim().orEmpty()
    return if (trimmed.isEmpty()) {
        defaultInviteBaseUrl(environment)
    } else {
        validateInviteBaseUrl(trimmed, environment, errors)
    }
}

private fun defaultInviteBaseUrl(environment: AppEnvironment?): String? =
    when (environment) {
        AppEnvironment.LOCAL -> AppConfig.LOCAL_DEFAULT_INVITE_BASE_URL
        AppEnvironment.TESTING, AppEnvironment.PRODUCTION -> AppConfig.DEFAULT_INVITE_BASE_URL
        null -> null
    }

private fun validateInviteBaseUrl(
    trimmed: String,
    environment: AppEnvironment?,
    errors: MutableList<String>,
): String? {
    val uri =
        try {
            URI(trimmed)
        } catch (_: URISyntaxException) {
            errors += "${AppConfig.ENV_INVITE_BASE_URL}: invalid URI syntax '$trimmed'"
            return null
        }
    val invalidReason = inviteUrlValidationError(uri, environment)
    return if (invalidReason != null) {
        errors += "${AppConfig.ENV_INVITE_BASE_URL}: invalid value '$trimmed'; $invalidReason"
        null
    } else {
        trimmed.trimEnd('/')
    }
}

private fun inviteUrlValidationError(
    uri: URI,
    environment: AppEnvironment?,
): String? {
    val scheme = uri.scheme?.lowercase()
    val allowedSchemes = if (environment == AppEnvironment.LOCAL) setOf("http", "https") else setOf("https")
    return when {
        scheme == null || scheme !in allowedSchemes -> "must use ${allowedSchemes.joinToString(" or ")}"

        uri.host.isNullOrBlank() -> "must include a valid host"

        uri.rawUserInfo != null -> "must not contain userinfo"

        uri.rawPath
            .orEmpty()
            .trim('/')
            .isNotEmpty() -> "must not contain a path"

        uri.rawQuery != null -> "must not contain a query string"

        uri.rawFragment != null -> "must not contain a fragment"

        else -> null
    }
}

private fun parseAndroidPackage(
    raw: String?,
    errors: MutableList<String>,
): String? {
    val trimmed = raw?.trim().orEmpty()
    return when {
        trimmed.isEmpty() -> {
            AppConfig.DEFAULT_ANDROID_APP_LINKS_PACKAGE
        }

        ANDROID_PACKAGE_REGEX.matches(trimmed) -> {
            trimmed
        }

        else -> {
            errors += "${AppConfig.ENV_ANDROID_APP_LINKS_PACKAGE}: invalid Android package name '$trimmed'"
            null
        }
    }
}

private fun parseSha256Fingerprints(
    key: String,
    raw: String?,
    errors: MutableList<String>,
): List<String> {
    val entries = parseCommaSeparatedList(raw)
    val invalid = entries.filterNot { SHA256_FINGERPRINT_REGEX.matches(it) }
    if (invalid.isNotEmpty()) {
        errors += "$key: invalid SHA-256 certificate fingerprint(s); expected colon-delimited 32-byte hex"
        return emptyList()
    }
    return entries.map { it.uppercase() }.distinct()
}

private fun parseCommaSeparatedList(raw: String?): List<String> =
    raw
        ?.split(',')
        ?.map { it.trim() }
        ?.filter { it.isNotEmpty() }
        ?.distinct()
        .orEmpty()
