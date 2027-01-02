package com.mandrecode.tempo.backend.core.config

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.time.Duration.Companion.milliseconds

class AppConfigTest {
    private val validJwtSecret = "test-jwt-secret-with-more-than-thirty-two-bytes-012345"
    private val validPreviousJwtSecret = "previous-jwt-secret-with-more-than-thirty-two-bytes-99"
    private val validPepper = "test-token-pepper-with-more-than-thirty-two-bytes-abcd"

    private fun validNonLocalEnv(vararg extra: Pair<String, String>): Map<String, String> =
        buildMap {
            put(AppConfig.ENV_DATABASE_URL, "jdbc:postgresql://prod-db:5432/tempo")
            put(AppConfig.ENV_AUTH_JWT_SECRET, validJwtSecret)
            put(AppConfig.ENV_AUTH_TOKEN_PEPPER, validPepper)
            extra.forEach { (k, v) -> put(k, v) }
        }

    @Test
    fun `fromEnv uses local defaults when TEMPO_ENV is local`() {
        val config = AppConfig.fromEnv(mapOf(AppConfig.ENV_TEMPO_ENV to "local"))

        assertThat(config.environment).isEqualTo(AppEnvironment.LOCAL)
        assertThat(config.environment.isLocal).isTrue()
        assertThat(config.port).isEqualTo(AppConfig.DEFAULT_PORT)
        assertThat(config.databaseUrl).isEqualTo(SecretValue(AppConfig.LOCAL_DEFAULT_DATABASE_URL))
        assertThat(config.logFormat).isEqualTo(LogFormat.PRETTY)
        assertThat(config.readinessTimeoutMs).isEqualTo(AppConfig.DEFAULT_READINESS_TIMEOUT_MS)
        assertThat(config.readinessTimeout).isEqualTo(2000.milliseconds)
        assertThat(config.authJwtSecret).isEqualTo(SecretValue(AppConfig.LOCAL_DEFAULT_AUTH_JWT_SECRET))
        assertThat(config.authJwtPreviousSecret).isNull()
        assertThat(config.authTokenPepper).isEqualTo(SecretValue(AppConfig.LOCAL_DEFAULT_AUTH_TOKEN_PEPPER))
        assertThat(config.authJwtIssuer).isEqualTo(AppConfig.DEFAULT_AUTH_JWT_ISSUER)
        assertThat(config.googleOauthClientIds).isEmpty()
        assertThat(config.googleWebClientId).isEmpty()
        assertThat(config.trustedProxyHops).isEqualTo(AppConfig.DEFAULT_TRUSTED_PROXY_HOPS)
    }

    @Test
    fun `fromEnv defaults fail-safe to PRODUCTION when TEMPO_ENV is unset or blank`() {
        val missingRequired =
            assertThrows<AppConfigException> {
                AppConfig.fromEnv(emptyMap())
            }
        assertThat(missingRequired.errors).hasSize(3)
        assertThat(missingRequired.errors.any { it.contains(AppConfig.ENV_DATABASE_URL) }).isTrue()
        assertThat(missingRequired.errors.any { it.contains(AppConfig.ENV_AUTH_JWT_SECRET) }).isTrue()
        assertThat(missingRequired.errors.any { it.contains(AppConfig.ENV_AUTH_TOKEN_PEPPER) }).isTrue()

        val prodFallback =
            AppConfig.fromEnv(validNonLocalEnv(AppConfig.ENV_TEMPO_ENV to "   "))
        assertThat(prodFallback.environment).isEqualTo(AppEnvironment.PRODUCTION)
        assertThat(prodFallback.environment.isLocal).isFalse()
        assertThat(prodFallback.logFormat).isEqualTo(LogFormat.JSON)
    }

    @Test
    fun `fromEnv parses case-insensitive local, testing, and production environments`() {
        val local = AppConfig.fromEnv(mapOf(AppConfig.ENV_TEMPO_ENV to "  LoCaL  "))
        assertThat(local.environment).isEqualTo(AppEnvironment.LOCAL)
        assertThat(local.logFormat).isEqualTo(LogFormat.PRETTY)

        val testing =
            AppConfig.fromEnv(
                validNonLocalEnv(
                    AppConfig.ENV_TEMPO_ENV to "TESTING",
                    AppConfig.ENV_DATABASE_URL to "jdbc:postgresql://testing-db:5432/tempo",
                    AppConfig.ENV_AUTH_JWT_PREVIOUS_SECRET to validPreviousJwtSecret,
                ),
            )
        assertThat(testing.environment).isEqualTo(AppEnvironment.TESTING)
        assertThat(testing.environment.isLocal).isFalse()
        assertThat(testing.logFormat).isEqualTo(LogFormat.JSON)
        assertThat(testing.databaseUrl.value).isEqualTo("jdbc:postgresql://testing-db:5432/tempo")
        assertThat(testing.authJwtPreviousSecret).isEqualTo(SecretValue(validPreviousJwtSecret))

        val prod =
            AppConfig.fromEnv(
                validNonLocalEnv(
                    AppConfig.ENV_TEMPO_ENV to "production",
                    AppConfig.ENV_PORT to " 9090 ",
                    AppConfig.ENV_LOG_FORMAT to "pretty",
                    AppConfig.ENV_READINESS_TIMEOUT_MS to " 750 ",
                    AppConfig.ENV_AUTH_JWT_ISSUER to "  custom-issuer  ",
                    AppConfig.ENV_TRUSTED_PROXY_HOPS to " 3 ",
                ),
            )
        assertThat(prod.environment).isEqualTo(AppEnvironment.PRODUCTION)
        assertThat(prod.port).isEqualTo(9090)
        assertThat(prod.logFormat).isEqualTo(LogFormat.PRETTY)
        assertThat(prod.readinessTimeoutMs).isEqualTo(750)
        assertThat(prod.readinessTimeout).isEqualTo(750.milliseconds)
        assertThat(prod.authJwtIssuer).isEqualTo("custom-issuer")
        assertThat(prod.trustedProxyHops).isEqualTo(3)
        assertThat(prod.authJwtPreviousSecret).isNull()
    }

    @Test
    fun `fromEnv accepts port boundary values 1 and 65535 and readiness timeout 1`() {
        val low =
            AppConfig.fromEnv(
                mapOf(
                    AppConfig.ENV_TEMPO_ENV to "local",
                    AppConfig.ENV_PORT to "1",
                    AppConfig.ENV_READINESS_TIMEOUT_MS to "1",
                ),
            )
        assertThat(low.port).isEqualTo(1)
        assertThat(low.readinessTimeoutMs).isEqualTo(1)

        val high =
            AppConfig.fromEnv(
                mapOf(
                    AppConfig.ENV_TEMPO_ENV to "local",
                    AppConfig.ENV_PORT to "65535",
                ),
            )
        assertThat(high.port).isEqualTo(65535)
    }

    @Test
    fun `fromEnv requires explicit non-blank DATABASE_URL and auth secrets in testing and production`() {
        for (envName in listOf("testing", "production")) {
            val missing =
                assertThrows<AppConfigException> {
                    AppConfig.fromEnv(mapOf(AppConfig.ENV_TEMPO_ENV to envName))
                }
            assertThat(missing.errors).hasSize(3)
            assertThat(missing.errors.any { it.contains(AppConfig.ENV_DATABASE_URL) }).isTrue()
            assertThat(missing.errors.any { it.contains(AppConfig.ENV_AUTH_JWT_SECRET) }).isTrue()
            assertThat(missing.errors.any { it.contains(AppConfig.ENV_AUTH_TOKEN_PEPPER) }).isTrue()

            val blank =
                assertThrows<AppConfigException> {
                    AppConfig.fromEnv(
                        mapOf(
                            AppConfig.ENV_TEMPO_ENV to envName,
                            AppConfig.ENV_DATABASE_URL to "   ",
                            AppConfig.ENV_AUTH_JWT_SECRET to "  ",
                            AppConfig.ENV_AUTH_TOKEN_PEPPER to "\t",
                        ),
                    )
                }
            assertThat(blank.errors).hasSize(3)
            assertThat(blank.errors.any { it.contains(AppConfig.ENV_DATABASE_URL) }).isTrue()
            assertThat(blank.errors.any { it.contains(AppConfig.ENV_AUTH_JWT_SECRET) }).isTrue()
            assertThat(blank.errors.any { it.contains(AppConfig.ENV_AUTH_TOKEN_PEPPER) }).isTrue()
        }
    }

    @Test
    fun `fromEnv rejects short auth secrets without echoing secret material`() {
        val shortJwt = "too-short-jwt-secret"
        val shortPrevious = "too-short-prev-secret"
        val shortPepper = "too-short-pepper"

        val exception =
            assertThrows<AppConfigException> {
                AppConfig.fromEnv(
                    mapOf(
                        AppConfig.ENV_TEMPO_ENV to "local",
                        AppConfig.ENV_AUTH_JWT_SECRET to shortJwt,
                        AppConfig.ENV_AUTH_JWT_PREVIOUS_SECRET to shortPrevious,
                        AppConfig.ENV_AUTH_TOKEN_PEPPER to shortPepper,
                    ),
                )
            }

        assertThat(exception.errors).hasSize(3)
        assertThat(exception.errors.any { it.contains(AppConfig.ENV_AUTH_JWT_SECRET) }).isTrue()
        assertThat(exception.errors.any { it.contains(AppConfig.ENV_AUTH_JWT_PREVIOUS_SECRET) }).isTrue()
        assertThat(exception.errors.any { it.contains(AppConfig.ENV_AUTH_TOKEN_PEPPER) }).isTrue()
        assertThat(exception.message).doesNotContain(shortJwt)
        assertThat(exception.message).doesNotContain(shortPrevious)
        assertThat(exception.message).doesNotContain(shortPepper)
    }

    @Test
    fun `fromEnv treats blank AUTH_JWT_PREVIOUS_SECRET as null and blank AUTH_JWT_ISSUER as default`() {
        val config =
            AppConfig.fromEnv(
                validNonLocalEnv(
                    AppConfig.ENV_TEMPO_ENV to "production",
                    AppConfig.ENV_AUTH_JWT_PREVIOUS_SECRET to "   ",
                    AppConfig.ENV_AUTH_JWT_ISSUER to "   ",
                ),
            )
        assertThat(config.authJwtPreviousSecret).isNull()
        assertThat(config.authJwtIssuer).isEqualTo(AppConfig.DEFAULT_AUTH_JWT_ISSUER)
        assertThat(config.googleOauthClientIds).isEmpty()
        assertThat(config.googleWebClientId).isEmpty()
    }

    @Test
    fun `fromEnv fails fast on unknown TEMPO_ENV including legacy names while still validating other explicit keys`() {
        for (legacyEnv in listOf("development", "staging")) {
            val legacyException =
                assertThrows<AppConfigException> {
                    AppConfig.fromEnv(mapOf(AppConfig.ENV_TEMPO_ENV to legacyEnv))
                }
            assertThat(legacyException.errors).hasSize(1)
            assertThat(legacyException.errors.single()).contains(AppConfig.ENV_TEMPO_ENV)
        }

        val exception =
            assertThrows<AppConfigException> {
                AppConfig.fromEnv(
                    mapOf(
                        AppConfig.ENV_TEMPO_ENV to "qa",
                        AppConfig.ENV_PORT to "not-a-number",
                        AppConfig.ENV_LOG_FORMAT to "YAML",
                        AppConfig.ENV_READINESS_TIMEOUT_MS to "-5",
                    ),
                )
            }

        assertThat(exception.errors).hasSize(4)
        assertThat(exception.message).contains(AppConfig.ENV_TEMPO_ENV)
        assertThat(exception.message).contains(AppConfig.ENV_PORT)
        assertThat(exception.message).contains(AppConfig.ENV_LOG_FORMAT)
        assertThat(exception.message).contains(AppConfig.ENV_READINESS_TIMEOUT_MS)
    }

    @Test
    fun `fromEnv collects every missing and invalid key in a single AppConfigException`() {
        val exception =
            assertThrows<AppConfigException> {
                AppConfig.fromEnv(
                    mapOf(
                        AppConfig.ENV_TEMPO_ENV to "production",
                        AppConfig.ENV_PORT to "65536",
                        AppConfig.ENV_LOG_FORMAT to "XML",
                        AppConfig.ENV_READINESS_TIMEOUT_MS to "0",
                    ),
                )
            }

        assertThat(exception.errors).hasSize(6)
        assertThat(exception.errors.any { it.contains(AppConfig.ENV_PORT) }).isTrue()
        assertThat(exception.errors.any { it.contains(AppConfig.ENV_DATABASE_URL) }).isTrue()
        assertThat(exception.errors.any { it.contains(AppConfig.ENV_LOG_FORMAT) }).isTrue()
        assertThat(exception.errors.any { it.contains(AppConfig.ENV_READINESS_TIMEOUT_MS) }).isTrue()
        assertThat(exception.errors.any { it.contains(AppConfig.ENV_AUTH_JWT_SECRET) }).isTrue()
        assertThat(exception.errors.any { it.contains(AppConfig.ENV_AUTH_TOKEN_PEPPER) }).isTrue()
        assertThat(exception.message).contains("6 errors")
    }

    @Test
    fun `fromEnv rejects invalid port and readiness timeout values`() {
        for (badPort in listOf("0", "-1", "65536", "abc")) {
            val exception =
                assertThrows<AppConfigException> {
                    AppConfig.fromEnv(
                        mapOf(
                            AppConfig.ENV_TEMPO_ENV to "local",
                            AppConfig.ENV_PORT to badPort,
                        ),
                    )
                }
            assertThat(exception.errors).hasSize(1)
            assertThat(exception.errors.single()).contains(AppConfig.ENV_PORT)
        }

        for (badTimeout in listOf("0", "-10", "not-a-number")) {
            val exception =
                assertThrows<AppConfigException> {
                    AppConfig.fromEnv(
                        mapOf(
                            AppConfig.ENV_TEMPO_ENV to "local",
                            AppConfig.ENV_READINESS_TIMEOUT_MS to badTimeout,
                        ),
                    )
                }
            assertThat(exception.errors).hasSize(1)
            assertThat(exception.errors.single()).contains(AppConfig.ENV_READINESS_TIMEOUT_MS)
        }

        for (badHops in listOf("0", "-2", "abc")) {
            val exception =
                assertThrows<AppConfigException> {
                    AppConfig.fromEnv(
                        mapOf(
                            AppConfig.ENV_TEMPO_ENV to "local",
                            AppConfig.ENV_TRUSTED_PROXY_HOPS to badHops,
                        ),
                    )
                }
            assertThat(exception.errors).hasSize(1)
            assertThat(exception.errors.single()).contains(AppConfig.ENV_TRUSTED_PROXY_HOPS)
        }
    }

    @Test
    fun `all secrets are redacted in SecretValue, AppConfig toString, and toSafeSummary`() {
        val secretUrl = "jdbc:postgresql://user:super-secret-pass-9876@prod-host.eu:5432/tempo_prod"
        val config =
            AppConfig.fromEnv(
                mapOf(
                    AppConfig.ENV_TEMPO_ENV to "production",
                    AppConfig.ENV_DATABASE_URL to secretUrl,
                    AppConfig.ENV_AUTH_JWT_SECRET to validJwtSecret,
                    AppConfig.ENV_AUTH_JWT_PREVIOUS_SECRET to validPreviousJwtSecret,
                    AppConfig.ENV_AUTH_TOKEN_PEPPER to validPepper,
                ),
            )

        assertThat(config.databaseUrl.toString()).isEqualTo(SecretValue.REDACTED)
        assertThat(config.authJwtSecret.toString()).isEqualTo(SecretValue.REDACTED)
        assertThat(config.authJwtPreviousSecret.toString()).isEqualTo(SecretValue.REDACTED)
        assertThat(config.authTokenPepper.toString()).isEqualTo(SecretValue.REDACTED)

        val safeSummary = config.toSafeSummary()
        val renderedToString = config.toString()

        assertThat(renderedToString).isEqualTo(safeSummary)
        assertThat(safeSummary).contains("environment=production")
        assertThat(safeSummary).contains("port=8080")
        assertThat(safeSummary).contains("logFormat=JSON")
        assertThat(safeSummary).contains("readinessTimeoutMs=2000")
        assertThat(safeSummary).contains("trustedProxyHops=1")
        assertThat(safeSummary).contains("databaseUrl=${SecretValue.REDACTED}")
        assertThat(safeSummary).contains("authJwtSecret=${SecretValue.REDACTED}")
        assertThat(safeSummary).contains("authJwtPreviousSecret=${SecretValue.REDACTED}")
        assertThat(safeSummary).contains("authTokenPepper=${SecretValue.REDACTED}")
        assertThat(safeSummary).doesNotContain("super-secret-pass-9876")
        assertThat(safeSummary).doesNotContain(secretUrl)
        assertThat(safeSummary).doesNotContain(validJwtSecret)
        assertThat(safeSummary).doesNotContain(validPreviousJwtSecret)
        assertThat(safeSummary).doesNotContain(validPepper)

        val withoutPrevious = AppConfig.localDefaults()
        assertThat(withoutPrevious.toSafeSummary()).contains("authJwtPreviousSecret=null")
    }

    @Test
    fun `fromEnv parses GOOGLE_OAUTH_CLIENT_IDS comma-separated list with trimming and deduplication`() {
        val config =
            AppConfig.fromEnv(
                mapOf(
                    AppConfig.ENV_TEMPO_ENV to "local",
                    AppConfig.ENV_GOOGLE_OAUTH_CLIENT_IDS to
                        " client-a.apps.googleusercontent.com , , client-b.apps.googleusercontent.com , " +
                        "client-a.apps.googleusercontent.com ",
                ),
            )
        assertThat(config.googleOauthClientIds)
            .containsExactly(
                "client-a.apps.googleusercontent.com",
                "client-b.apps.googleusercontent.com",
            ).inOrder()
        assertThat(config.toSafeSummary()).contains("googleOauthClientIdsCount=2")

        val blank =
            AppConfig.fromEnv(
                mapOf(
                    AppConfig.ENV_TEMPO_ENV to "local",
                    AppConfig.ENV_GOOGLE_OAUTH_CLIENT_IDS to "  ,  ",
                ),
            )
        assertThat(blank.googleOauthClientIds).isEmpty()
    }

    @Test
    fun `fromEnv parses optional GOOGLE_WEB_CLIENT_ID with trimming and safe summary flag`() {
        val configured =
            AppConfig.fromEnv(
                mapOf(
                    AppConfig.ENV_TEMPO_ENV to "local",
                    AppConfig.ENV_GOOGLE_WEB_CLIENT_ID to "  web-client.apps.googleusercontent.com  ",
                ),
            )
        assertThat(configured.googleWebClientId).isEqualTo("web-client.apps.googleusercontent.com")
        assertThat(configured.toSafeSummary()).contains("googleWebClientIdConfigured=true")
        assertThat(configured.toSafeSummary()).doesNotContain("web-client.apps.googleusercontent.com")

        val blank =
            AppConfig.fromEnv(
                mapOf(
                    AppConfig.ENV_TEMPO_ENV to "local",
                    AppConfig.ENV_GOOGLE_WEB_CLIENT_ID to "   ",
                ),
            )
        assertThat(blank.googleWebClientId).isEmpty()
        assertThat(blank.toSafeSummary()).contains("googleWebClientIdConfigured=false")
    }

    @Test
    fun `fromEnv parses invite link and App Links defaults and valid values`() {
        val local = AppConfig.fromEnv(mapOf(AppConfig.ENV_TEMPO_ENV to "local"))
        assertThat(local.inviteBaseUrl).isEqualTo(AppConfig.LOCAL_DEFAULT_INVITE_BASE_URL)
        assertThat(local.androidAppLinksPackage).isEqualTo(AppConfig.DEFAULT_ANDROID_APP_LINKS_PACKAGE)
        assertThat(local.androidAppLinksSha256Fingerprints).isEmpty()
        assertThat(local.androidAppLinksDebugSha256Fingerprints).isEmpty()

        val fpLower = "aa:bb:cc:dd:ee:ff:00:11:22:33:44:55:66:77:88:99:aa:bb:cc:dd:ee:ff:00:11:22:33:44:55:66:77:88:99"
        val fpUpper = fpLower.uppercase()
        val fpDebug = "11:22:33:44:55:66:77:88:99:00:11:22:33:44:55:66:77:88:99:00:11:22:33:44:55:66:77:88:99:00:11:22"
        val prod =
            AppConfig.fromEnv(
                validNonLocalEnv(
                    AppConfig.ENV_TEMPO_ENV to "production",
                    AppConfig.ENV_INVITE_BASE_URL to "https://share.tempo.example///",
                    AppConfig.ENV_ANDROID_APP_LINKS_PACKAGE to "com.example.tempo",
                    AppConfig.ENV_ANDROID_APP_LINKS_SHA256_FINGERPRINTS to " $fpLower , $fpUpper ",
                    AppConfig.ENV_ANDROID_APP_LINKS_DEBUG_SHA256_FINGERPRINTS to fpDebug,
                ),
            )
        assertThat(prod.inviteBaseUrl).isEqualTo("https://share.tempo.example")
        assertThat(prod.androidAppLinksPackage).isEqualTo("com.example.tempo")
        assertThat(prod.androidAppLinksSha256Fingerprints).containsExactly(fpUpper)
        assertThat(prod.androidAppLinksDebugSha256Fingerprints).containsExactly(fpDebug)
        assertThat(prod.toSafeSummary()).contains("inviteBaseUrl=https://share.tempo.example")
        assertThat(prod.toSafeSummary()).contains("androidAppLinksPackage=com.example.tempo")
        assertThat(prod.toSafeSummary()).contains("androidAppLinksSha256FingerprintsCount=1")
        assertThat(prod.toSafeSummary()).contains("androidAppLinksDebugSha256FingerprintsCount=1")

        val testingDefaults = AppConfig.fromEnv(validNonLocalEnv(AppConfig.ENV_TEMPO_ENV to "testing"))
        assertThat(testingDefaults.inviteBaseUrl).isEqualTo(AppConfig.DEFAULT_INVITE_BASE_URL)
    }

    @Test
    fun `fromEnv rejects invalid INVITE_BASE_URL, package name, and SHA-256 fingerprints`() {
        val badUrls =
            listOf(
                "http://tempo.mandrecode.com",
                "https://tempo.mandrecode.com/invite",
                "https://tempo.mandrecode.com/sub/path",
                "https://tempo.mandrecode.com?foo=bar",
                "https://tempo.mandrecode.com#frag",
                "https://user:pass@tempo.mandrecode.com",
                "not a uri",
            )
        for (badUrl in badUrls) {
            val ex =
                assertThrows<AppConfigException> {
                    AppConfig.fromEnv(
                        validNonLocalEnv(
                            AppConfig.ENV_TEMPO_ENV to "production",
                            AppConfig.ENV_INVITE_BASE_URL to badUrl,
                        ),
                    )
                }
            assertThat(ex.errors.any { it.contains(AppConfig.ENV_INVITE_BASE_URL) }).isTrue()
        }

        val badPackageAndFingerprints =
            assertThrows<AppConfigException> {
                AppConfig.fromEnv(
                    validNonLocalEnv(
                        AppConfig.ENV_TEMPO_ENV to "testing",
                        AppConfig.ENV_ANDROID_APP_LINKS_PACKAGE to "invalidpackage",
                        AppConfig.ENV_ANDROID_APP_LINKS_SHA256_FINGERPRINTS to "AA:BB:CC",
                        AppConfig.ENV_ANDROID_APP_LINKS_DEBUG_SHA256_FINGERPRINTS to "not-hex",
                    ),
                )
            }
        assertThat(badPackageAndFingerprints.errors).hasSize(3)
        assertThat(badPackageAndFingerprints.errors.any { it.contains(AppConfig.ENV_ANDROID_APP_LINKS_PACKAGE) })
            .isTrue()
        assertThat(
            badPackageAndFingerprints.errors.any { it.contains(AppConfig.ENV_ANDROID_APP_LINKS_SHA256_FINGERPRINTS) },
        ).isTrue()
        assertThat(
            badPackageAndFingerprints.errors.any {
                it.contains(AppConfig.ENV_ANDROID_APP_LINKS_DEBUG_SHA256_FINGERPRINTS)
            },
        ).isTrue()
    }

    @Test
    fun `SecretValue implements value equality and hashCode without exposing secret`() {
        val first = SecretValue("secret-a")
        val second = SecretValue("secret-a")
        val third = SecretValue("secret-b")

        assertThat(first).isEqualTo(second)
        assertThat(first.hashCode()).isEqualTo(second.hashCode())
        assertThat(first).isNotEqualTo(third)
        assertThat(first.equals("secret-a")).isFalse()
        assertThat(first.toString()).isEqualTo(SecretValue.REDACTED)
    }
}
