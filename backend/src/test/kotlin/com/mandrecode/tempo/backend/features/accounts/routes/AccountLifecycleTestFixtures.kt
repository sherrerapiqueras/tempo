package com.mandrecode.tempo.backend.features.accounts.routes

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.config.SecretValue
import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.core.db.DatabaseClient
import com.mandrecode.tempo.backend.core.db.SystemTransactionScope
import com.mandrecode.tempo.backend.core.http.AccountRateLimiters
import com.mandrecode.tempo.backend.core.http.RollingWindowRateLimiter
import com.mandrecode.tempo.backend.core.http.ServiceUnavailableException
import com.mandrecode.tempo.backend.core.http.UnauthorizedException
import com.mandrecode.tempo.backend.features.accounts.auth.AccountAuthService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLifecycleHooks
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLifecycleService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLifecycleStores
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLinkingService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLinkingStores
import com.mandrecode.tempo.backend.features.accounts.auth.OidcTokenVerifier
import com.mandrecode.tempo.backend.features.accounts.auth.TokenService
import com.mandrecode.tempo.backend.features.accounts.auth.VerifiedOidcIdentity
import com.mandrecode.tempo.backend.features.accounts.domain.AccountDeletionParticipant
import com.mandrecode.tempo.backend.features.accounts.domain.AccountExportContributor
import com.mandrecode.tempo.backend.features.accounts.domain.model.Account
import com.mandrecode.tempo.backend.features.accounts.domain.model.Device
import com.mandrecode.tempo.backend.features.accounts.domain.model.IdentityProvider
import com.mandrecode.tempo.backend.features.accounts.domain.model.LinkedIdentity
import com.mandrecode.tempo.backend.features.accounts.domain.repository.AccountRepository
import com.mandrecode.tempo.backend.features.accounts.domain.repository.CreatedAccountWithDevice
import com.mandrecode.tempo.backend.features.accounts.domain.repository.DeviceRepository
import com.mandrecode.tempo.backend.features.accounts.domain.repository.LinkedIdentityRepository
import com.mandrecode.tempo.backend.features.accounts.domain.repository.RefreshRotationCommand
import com.mandrecode.tempo.backend.features.accounts.domain.repository.RefreshRotationResult
import com.mandrecode.tempo.backend.features.accounts.dto.AccountLinkRequest
import com.mandrecode.tempo.backend.features.accounts.dto.AuthTokensResponse
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.mockk.mockk
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import java.util.UUID
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

internal val LIFECYCLE_FIXED_NOW: Instant = Instant.parse("2026-06-01T12:30:45Z")
internal val TEST_PEPPER = SecretValue("test-token-pepper-with-more-than-thirty-two-bytes-abcd")
internal const val TEST_WEB_CLIENT_ID = "web-client.apps.googleusercontent.com"
internal const val TEST_MOBILE_CLIENT_ID = "mobile-client.apps.googleusercontent.com"

internal fun generousLimiter(): RollingWindowRateLimiter =
    RollingWindowRateLimiter(maxRequests = 20, window = 60.seconds, nowProvider = { LIFECYCLE_FIXED_NOW })

internal data class LifecycleTestHarness(
    val deps: AppDependencies,
    val store: InMemoryAccountStore,
    val dbClient: RecordingDatabaseClient,
    val csrfKey: ByteArray,
)

internal fun buildLifecycleHarness(
    environment: String = "production",
    googleWebClientId: String = TEST_WEB_CLIENT_ID,
    rateLimiters: AccountRateLimiters = AccountRateLimiters.defaults(),
    deletionParticipants: List<AccountDeletionParticipant> = emptyList(),
    exportContributors: List<AccountExportContributor> = emptyList(),
    mobileVerifier: OidcTokenVerifier = FakeGoogleVerifier(),
    webVerifier: OidcTokenVerifier = FakeGoogleVerifier(),
    includeLifecycleService: Boolean = true,
): LifecycleTestHarness {
    val env =
        mutableMapOf(
            AppConfig.ENV_TEMPO_ENV to environment,
            AppConfig.ENV_GOOGLE_WEB_CLIENT_ID to googleWebClientId,
        )
    if (environment != "local") {
        env[AppConfig.ENV_DATABASE_URL] = "jdbc:postgresql://localhost:5432/tempo"
        env[AppConfig.ENV_AUTH_JWT_SECRET] = "test-jwt-secret-with-more-than-thirty-two-bytes-012345"
        env[AppConfig.ENV_AUTH_TOKEN_PEPPER] = TEST_PEPPER.value
    }
    val config = AppConfig.fromEnv(env)
    val store = InMemoryAccountStore()
    val dbClient = RecordingDatabaseClient()
    val tokenService = TokenService.fromConfig(config, clock = { LIFECYCLE_FIXED_NOW })
    val authService = AccountAuthService(dbClient, store, store, tokenService, clock = { LIFECYCLE_FIXED_NOW })
    val linkingService =
        AccountLinkingService(
            stores = AccountLinkingStores(dbClient, store, store, store),
            tokenService = tokenService,
            verifiers = mapOf(IdentityProvider.GOOGLE to mobileVerifier),
        )
    val lifecycleService =
        if (includeLifecycleService) {
            AccountLifecycleService(
                stores = AccountLifecycleStores(dbClient, store, store, store),
                webVerifiers = mapOf(IdentityProvider.GOOGLE to webVerifier),
                hooks = AccountLifecycleHooks(deletionParticipants, exportContributors),
                clock = { LIFECYCLE_FIXED_NOW },
            )
        } else {
            null
        }
    val deps =
        AppDependencies.default(
            config = config,
            tokenService = tokenService,
            rateLimiters = rateLimiters,
            accountAuthService = authService,
            accountLinkingService = linkingService,
            accountLifecycleService = lifecycleService,
        )
    return LifecycleTestHarness(deps, store, dbClient, deriveWebDeleteCsrfKey(config.authTokenPepper))
}

internal suspend fun createLifecycleAccount(
    httpClient: HttpClient,
    json: Json,
): AuthTokensResponse = json.decodeFromString(httpClient.post("/v1/accounts").bodyAsText())

internal suspend fun linkGoogleAccount(
    httpClient: HttpClient,
    json: Json,
    accessToken: String,
    idToken: String,
) {
    val res =
        httpClient.post("/v1/account/link") {
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(AccountLinkRequest.serializer(), AccountLinkRequest("google", idToken)))
        }
    assertThat(res.status).isEqualTo(HttpStatusCode.OK)
}

internal class InMemoryAccountStore :
    AccountRepository,
    DeviceRepository,
    LinkedIdentityRepository {
    val accounts = mutableMapOf<UUID, Account>()
    val devices = mutableMapOf<UUID, Device>()
    val identities = mutableListOf<LinkedIdentity>()

    override suspend fun create(
        id: UUID,
        now: Instant,
    ): Account = Account(id = id, createdAt = now, updatedAt = now).also { accounts[id] = it }

    override suspend fun createWithInitialDevice(
        accountId: UUID,
        deviceId: UUID,
        refreshTokenHash: String,
        now: Instant,
    ): CreatedAccountWithDevice =
        CreatedAccountWithDevice(
            account = create(accountId, now),
            device = register(accountId, refreshTokenHash, deviceId, now),
        )

    override suspend fun findById(accountId: UUID): Account? = accounts[accountId]

    override fun findById(scope: AccountTransactionScope): Account? = accounts[scope.accountId]

    override suspend fun delete(accountId: UUID): Boolean = deleteWithCleanup(accountId) {}

    override suspend fun deleteWithCleanup(
        accountId: UUID,
        cleanup: (AccountTransactionScope) -> Unit,
    ): Boolean {
        if (!accounts.containsKey(accountId)) {
            return false
        }
        cleanup(mockk(relaxed = true))
        devices.entries.removeIf { it.value.accountId == accountId }
        identities.removeAll { it.accountId == accountId }
        accounts.remove(accountId)
        return true
    }

    override fun deleteWithCleanup(
        scope: AccountTransactionScope,
        cleanup: (AccountTransactionScope) -> Unit,
    ): Boolean {
        if (!accounts.containsKey(scope.accountId)) {
            return false
        }
        cleanup(scope)
        devices.entries.removeIf { it.value.accountId == scope.accountId }
        identities.removeAll { it.accountId == scope.accountId }
        accounts.remove(scope.accountId)
        return true
    }

    override suspend fun register(
        accountId: UUID,
        refreshTokenHash: String,
        deviceId: UUID,
        now: Instant,
    ): Device =
        Device(
            id = deviceId,
            accountId = accountId,
            refreshTokenHash = refreshTokenHash,
            lastSeenAt = now,
            createdAt = now,
            updatedAt = now,
        ).also { devices[deviceId] = it }

    override suspend fun findById(
        accountId: UUID,
        deviceId: UUID,
    ): Device? = devices[deviceId]?.takeIf { it.accountId == accountId }

    override fun findById(
        scope: AccountTransactionScope,
        deviceId: UUID,
    ): Device? = devices[deviceId]?.takeIf { it.accountId == scope.accountId }

    override suspend fun listForAccount(accountId: UUID): List<Device> =
        devices.values.filter { it.accountId == accountId }.sortedBy { it.createdAt }

    override fun listForAccount(scope: AccountTransactionScope): List<Device> =
        devices.values.filter { it.accountId == scope.accountId }.sortedBy { it.createdAt }

    override fun countForAccount(scope: AccountTransactionScope): Int {
        val accountId = scope.accountId
        return devices.values.count { it.accountId == accountId }
    }

    override suspend fun updateRefreshTokenAndLastSeen(
        accountId: UUID,
        deviceId: UUID,
        refreshTokenHash: String,
        lastSeenAt: Instant,
        clearPreviousToken: Boolean,
    ): Device? = findById(accountId, deviceId)

    override fun updateRefreshTokenAndLastSeen(
        scope: AccountTransactionScope,
        deviceId: UUID,
        refreshTokenHash: String,
        lastSeenAt: Instant,
        clearPreviousToken: Boolean,
    ): Device? = findById(scope, deviceId)

    override suspend fun rotateRefreshToken(command: RefreshRotationCommand): RefreshRotationResult =
        RefreshRotationResult.NotFoundOrMismatch

    override suspend fun delete(
        accountId: UUID,
        deviceId: UUID,
    ): Boolean = devices.remove(deviceId)?.accountId == accountId

    override fun delete(
        scope: AccountTransactionScope,
        deviceId: UUID,
    ): Boolean = devices[deviceId]?.accountId == scope.accountId && devices.remove(deviceId) != null

    override suspend fun link(
        accountId: UUID,
        provider: IdentityProvider,
        providerSubject: String,
        id: UUID,
        now: Instant,
    ): LinkedIdentity = LinkedIdentity(id, accountId, provider, providerSubject, now).also { identities += it }

    override fun link(
        scope: AccountTransactionScope,
        provider: IdentityProvider,
        providerSubject: String,
        id: UUID,
        now: Instant,
    ): LinkedIdentity =
        LinkedIdentity(id, scope.accountId, provider, providerSubject, now).also {
            identities += it
        }

    override suspend fun listProvidersForAccount(accountId: UUID): List<IdentityProvider> =
        identities.filter { it.accountId == accountId }.map { it.provider }.sortedBy { it.wireName }

    override fun listProvidersForAccount(scope: AccountTransactionScope): List<IdentityProvider> =
        identities.filter { it.accountId == scope.accountId }.map { it.provider }.sortedBy { it.wireName }

    override suspend fun resolveAccountByLinkedIdentity(
        provider: IdentityProvider,
        providerSubject: String,
    ): UUID? =
        identities
            .firstOrNull { it.provider == provider && it.providerSubject == providerSubject }
            ?.accountId

    override suspend fun mergeAccountCore(
        sourceAccountId: UUID,
        targetAccountId: UUID,
        callerDeviceId: UUID,
    ) = Unit

    override fun mergeAccountCore(
        scope: AccountTransactionScope,
        targetAccountId: UUID,
        callerDeviceId: UUID,
    ) = Unit
}

internal class RecordingDatabaseClient : DatabaseClient {
    var accountTxCount: Int = 0
    var snapshotTxCount: Int = 0
    var lastAccountId: UUID? = null

    override suspend fun <T> inAccountTransaction(
        accountId: UUID,
        block: AccountTransactionScope.() -> T,
    ): T {
        accountTxCount++
        lastAccountId = accountId
        return AccountTransactionScope(accountId, mockk<JdbcTransaction>(relaxed = true)).block()
    }

    override suspend fun <T> inAccountTransaction(
        accountId: UUID,
        readOnlySnapshot: Boolean,
        block: AccountTransactionScope.() -> T,
    ): T {
        if (readOnlySnapshot) {
            snapshotTxCount++
        }
        return inAccountTransaction(accountId, block)
    }

    override suspend fun <T> inSystemTransaction(block: SystemTransactionScope.() -> T): T =
        SystemTransactionScope(mockk<JdbcTransaction>(relaxed = true)).block()

    override suspend fun isHealthy(): Boolean = true

    override fun close() = Unit
}

internal class FakeGoogleVerifier(
    private val subjectsByToken: Map<String, String> = mapOf("valid-google-token" to "opaque-sub-42"),
    private val throwUnavailable: Boolean = false,
) : OidcTokenVerifier {
    var lastExpectedNonce: String? = null
    override val provider: IdentityProvider = IdentityProvider.GOOGLE

    override suspend fun verify(
        idToken: String,
        expectedNonce: String?,
    ): VerifiedOidcIdentity {
        lastExpectedNonce = expectedNonce
        if (throwUnavailable) {
            throw ServiceUnavailableException("Google JWKS unavailable")
        }
        val subject = subjectsByToken[idToken] ?: throw UnauthorizedException("Invalid token")
        return VerifiedOidcIdentity(IdentityProvider.GOOGLE, subject)
    }
}
