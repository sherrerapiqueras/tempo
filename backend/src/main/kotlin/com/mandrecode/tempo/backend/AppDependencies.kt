package com.mandrecode.tempo.backend

import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.db.DatabaseClient
import com.mandrecode.tempo.backend.core.db.DatabaseHealthCheck
import com.mandrecode.tempo.backend.core.http.AccountRateLimiters
import com.mandrecode.tempo.backend.core.observability.BackendMetrics
import com.mandrecode.tempo.backend.core.observability.StructuredLogBackendMetrics
import com.mandrecode.tempo.backend.features.accounts.auth.AccountAuthService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLinkingService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLinkingStores
import com.mandrecode.tempo.backend.features.accounts.auth.AccountMergeParticipant
import com.mandrecode.tempo.backend.features.accounts.auth.AppleIdTokenVerifier
import com.mandrecode.tempo.backend.features.accounts.auth.GoogleIdTokenVerifier
import com.mandrecode.tempo.backend.features.accounts.auth.TokenService
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresAccountRepository
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresDeviceRepository
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresLinkedIdentityRepository
import com.mandrecode.tempo.backend.features.accounts.domain.model.IdentityProvider
import com.mandrecode.tempo.backend.features.health.ReadinessCheck
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json

/**
 * Plain manual composition root for the Tempo backend modular monolith.
 *
 * Dependencies and feature services are wired explicitly here and passed into `Application.module`
 * so production startup and `testApplication` suites share the same wiring without a runtime DI
 * framework.
 */
data class AppDependencies(
    val config: AppConfig,
    val json: Json,
    val readinessCheck: ReadinessCheck,
    val metrics: BackendMetrics = StructuredLogBackendMetrics(),
    val tokenService: TokenService = TokenService.fromConfig(config),
    val rateLimiters: AccountRateLimiters = AccountRateLimiters.defaults(trustedProxyHops = config.trustedProxyHops),
    val accountAuthService: AccountAuthService? = null,
    val accountLinkingService: AccountLinkingService? = null,
) {
    companion object {
        @OptIn(ExperimentalSerializationApi::class)
        fun defaultJson(): Json =
            Json {
                ignoreUnknownKeys = false
                encodeDefaults = true
                explicitNulls = false
            }

        fun default(
            config: AppConfig = AppConfig.localDefaults(),
            readinessCheck: ReadinessCheck = ReadinessCheck { true },
            metrics: BackendMetrics = StructuredLogBackendMetrics(),
            tokenService: TokenService = TokenService.fromConfig(config),
            rateLimiters: AccountRateLimiters =
                AccountRateLimiters.defaults(trustedProxyHops = config.trustedProxyHops),
            accountAuthService: AccountAuthService? = null,
            accountLinkingService: AccountLinkingService? = null,
        ): AppDependencies =
            AppDependencies(
                config = config,
                json = defaultJson(),
                readinessCheck = readinessCheck,
                metrics = metrics,
                tokenService = tokenService,
                rateLimiters = rateLimiters,
                accountAuthService = accountAuthService,
                accountLinkingService = accountLinkingService,
            )

        fun withDatabase(
            config: AppConfig,
            databaseHealthCheck: DatabaseHealthCheck,
            metrics: BackendMetrics = StructuredLogBackendMetrics(),
        ): AppDependencies =
            default(
                config = config,
                readinessCheck = ReadinessCheck(databaseHealthCheck::isReady),
                metrics = metrics,
            )

        fun withDatabase(
            config: AppConfig,
            databaseClient: DatabaseClient,
            databaseHealthCheck: DatabaseHealthCheck,
            metrics: BackendMetrics = StructuredLogBackendMetrics(),
            rateLimiters: AccountRateLimiters =
                AccountRateLimiters.defaults(trustedProxyHops = config.trustedProxyHops),
            mergeParticipants: List<AccountMergeParticipant> = emptyList(),
        ): AppDependencies {
            val tokenService = TokenService.fromConfig(config)
            val accountRepository = PostgresAccountRepository(databaseClient)
            val deviceRepository = PostgresDeviceRepository(databaseClient)
            val linkedIdentityRepository = PostgresLinkedIdentityRepository(databaseClient)
            val accountAuthService =
                AccountAuthService(
                    accountRepository = accountRepository,
                    deviceRepository = deviceRepository,
                    tokenService = tokenService,
                )
            val accountLinkingService =
                AccountLinkingService(
                    stores =
                        AccountLinkingStores(
                            databaseClient = databaseClient,
                            accounts = accountRepository,
                            devices = deviceRepository,
                            linkedIdentities = linkedIdentityRepository,
                        ),
                    tokenService = tokenService,
                    verifiers =
                        mapOf(
                            IdentityProvider.GOOGLE to GoogleIdTokenVerifier(config.googleOauthClientIds),
                            IdentityProvider.APPLE to AppleIdTokenVerifier(),
                        ),
                    mergeParticipants = mergeParticipants,
                )
            return default(
                config = config,
                readinessCheck = ReadinessCheck(databaseHealthCheck::isReady),
                metrics = metrics,
                tokenService = tokenService,
                rateLimiters = rateLimiters,
                accountAuthService = accountAuthService,
                accountLinkingService = accountLinkingService,
            )
        }
    }
}
