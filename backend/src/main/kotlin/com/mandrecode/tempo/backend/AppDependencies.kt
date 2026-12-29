package com.mandrecode.tempo.backend

import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.db.DatabaseClient
import com.mandrecode.tempo.backend.core.db.DatabaseHealthCheck
import com.mandrecode.tempo.backend.core.http.AccountRateLimiters
import com.mandrecode.tempo.backend.core.observability.BackendMetrics
import com.mandrecode.tempo.backend.core.observability.StructuredLogBackendMetrics
import com.mandrecode.tempo.backend.features.accounts.auth.AccountAuthService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLifecycleHooks
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLifecycleService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLifecycleStores
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLinkingService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLinkingStores
import com.mandrecode.tempo.backend.features.accounts.auth.AccountMergeParticipant
import com.mandrecode.tempo.backend.features.accounts.auth.AppleIdTokenVerifier
import com.mandrecode.tempo.backend.features.accounts.auth.GoogleIdTokenVerifier
import com.mandrecode.tempo.backend.features.accounts.auth.OidcTokenVerifier
import com.mandrecode.tempo.backend.features.accounts.auth.TokenService
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresAccountRepository
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresDeviceRepository
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresLinkedIdentityRepository
import com.mandrecode.tempo.backend.features.accounts.domain.AccountDeletionParticipant
import com.mandrecode.tempo.backend.features.accounts.domain.AccountExportContributor
import com.mandrecode.tempo.backend.features.accounts.domain.model.IdentityProvider
import com.mandrecode.tempo.backend.features.health.ReadinessCheck
import com.mandrecode.tempo.backend.features.sync.application.SyncRateLimiters
import com.mandrecode.tempo.backend.features.sync.application.SyncService
import com.mandrecode.tempo.backend.features.sync.application.SyncStores
import com.mandrecode.tempo.backend.features.sync.data.repository.PostgresCategoryMembershipRepository
import com.mandrecode.tempo.backend.features.sync.data.repository.PostgresSyncIdempotencyRepository
import com.mandrecode.tempo.backend.features.sync.data.repository.PostgresSyncQueryRepository
import com.mandrecode.tempo.backend.features.sync.data.repository.PostgresSyncWriteRepository
import com.mandrecode.tempo.backend.features.sync.domain.service.SyncCursorCodec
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
    val accountLifecycleService: AccountLifecycleService? = null,
    val syncService: SyncService? = null,
    val syncRateLimiters: SyncRateLimiters = SyncRateLimiters.defaults(),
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
            accountLifecycleService: AccountLifecycleService? = null,
            syncService: SyncService? = null,
            syncRateLimiters: SyncRateLimiters = SyncRateLimiters.defaults(),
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
                accountLifecycleService = accountLifecycleService,
                syncService = syncService,
                syncRateLimiters = syncRateLimiters,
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
            deletionParticipants: List<AccountDeletionParticipant> = emptyList(),
            exportContributors: List<AccountExportContributor> = emptyList(),
        ): AppDependencies {
            val tokenService = TokenService.fromConfig(config)
            val accountRepository = PostgresAccountRepository(databaseClient)
            val deviceRepository = PostgresDeviceRepository(databaseClient)
            val linkedIdentityRepository = PostgresLinkedIdentityRepository(databaseClient)
            val (verifiers, webVerifiers) = buildOidcVerifierMaps(config)
            val accountAuthService =
                AccountAuthService(
                    databaseClient = databaseClient,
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
                    verifiers = verifiers,
                    mergeParticipants = mergeParticipants,
                )
            val accountLifecycleService =
                AccountLifecycleService(
                    stores =
                        AccountLifecycleStores(
                            databaseClient = databaseClient,
                            accounts = accountRepository,
                            devices = deviceRepository,
                            linkedIdentities = linkedIdentityRepository,
                        ),
                    webVerifiers = webVerifiers,
                    hooks =
                        AccountLifecycleHooks(
                            deletionParticipants = deletionParticipants,
                            exportContributors = exportContributors,
                        ),
                )
            val syncService = buildSyncService(config, databaseClient, deviceRepository, metrics)
            return default(
                config = config,
                readinessCheck = ReadinessCheck(databaseHealthCheck::isReady),
                metrics = metrics,
                tokenService = tokenService,
                rateLimiters = rateLimiters,
                accountAuthService = accountAuthService,
                accountLinkingService = accountLinkingService,
                accountLifecycleService = accountLifecycleService,
                syncService = syncService,
                syncRateLimiters = SyncRateLimiters.defaults(),
            )
        }

        private fun buildSyncService(
            config: AppConfig,
            databaseClient: DatabaseClient,
            deviceRepository: PostgresDeviceRepository,
            metrics: BackendMetrics,
        ): SyncService {
            val membershipRepository = PostgresCategoryMembershipRepository()
            return SyncService(
                stores =
                    SyncStores(
                        databaseClient = databaseClient,
                        devices = deviceRepository,
                        memberships = membershipRepository,
                        queryRepository = PostgresSyncQueryRepository(membershipRepository),
                        writeRepository = PostgresSyncWriteRepository(),
                        idempotencyRepository = PostgresSyncIdempotencyRepository(),
                    ),
                cursorCodec = SyncCursorCodec(config.authTokenPepper),
                metrics = metrics,
                json = defaultJson(),
            )
        }

        private fun buildOidcVerifierMaps(
            config: AppConfig,
        ): Pair<Map<IdentityProvider, OidcTokenVerifier>, Map<IdentityProvider, OidcTokenVerifier>> {
            val trimmedGoogleWebClientId = config.googleWebClientId.trim()
            val allowedGoogleClientIds =
                (config.googleOauthClientIds + trimmedGoogleWebClientId)
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
            val appleVerifier = AppleIdTokenVerifier()
            val verifiers =
                mapOf(
                    IdentityProvider.GOOGLE to GoogleIdTokenVerifier(allowedGoogleClientIds),
                    IdentityProvider.APPLE to appleVerifier,
                )
            // Pin public browser-based account deletion strictly to GOOGLE_WEB_CLIENT_ID.
            val webVerifiers =
                buildMap<IdentityProvider, OidcTokenVerifier> {
                    if (trimmedGoogleWebClientId.isNotEmpty()) {
                        put(IdentityProvider.GOOGLE, GoogleIdTokenVerifier(listOf(trimmedGoogleWebClientId)))
                    }
                    put(IdentityProvider.APPLE, appleVerifier)
                }
            return verifiers to webVerifiers
        }
    }
}
