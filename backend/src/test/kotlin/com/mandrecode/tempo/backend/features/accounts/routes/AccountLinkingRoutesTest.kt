package com.mandrecode.tempo.backend.features.accounts.routes

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.core.db.DatabaseClient
import com.mandrecode.tempo.backend.core.db.DatabaseHealthCheck
import com.mandrecode.tempo.backend.core.db.SystemTransactionScope
import com.mandrecode.tempo.backend.core.http.AccountRateLimiters
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.ProblemDetails
import com.mandrecode.tempo.backend.core.http.RollingWindowRateLimiter
import com.mandrecode.tempo.backend.core.http.UnauthorizedException
import com.mandrecode.tempo.backend.features.accounts.auth.AccountAuthService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLinkingService
import com.mandrecode.tempo.backend.features.accounts.auth.AccountLinkingStores
import com.mandrecode.tempo.backend.features.accounts.auth.AccountMergeParticipant
import com.mandrecode.tempo.backend.features.accounts.auth.AppleIdTokenVerifier
import com.mandrecode.tempo.backend.features.accounts.auth.OidcTokenVerifier
import com.mandrecode.tempo.backend.features.accounts.auth.TokenService
import com.mandrecode.tempo.backend.features.accounts.auth.VerifiedOidcIdentity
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
import com.mandrecode.tempo.backend.features.accounts.dto.AccountLinkOutcome
import com.mandrecode.tempo.backend.features.accounts.dto.AccountLinkRequest
import com.mandrecode.tempo.backend.features.accounts.dto.AccountLinkResponse
import com.mandrecode.tempo.backend.features.accounts.dto.AccountSummaryResponse
import com.mandrecode.tempo.backend.features.accounts.dto.AuthTokensResponse
import com.mandrecode.tempo.backend.features.accounts.dto.RefreshTokenRequest
import com.mandrecode.tempo.backend.features.accounts.dto.SignInRequest
import com.mandrecode.tempo.backend.module
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import io.mockk.mockk
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.sql.SQLException
import java.util.UUID
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class AccountLinkingRoutesTest {
    private val config = AppConfig.localDefaults()

    private class FakeDatabaseClient : DatabaseClient {
        var accountTxCount: Int = 0
        var snapshotTxCount: Int = 0

        override suspend fun <T> inAccountTransaction(
            accountId: UUID,
            block: AccountTransactionScope.() -> T,
        ): T {
            accountTxCount++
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

    private class InMemoryLinkingStore :
        AccountRepository,
        DeviceRepository,
        LinkedIdentityRepository {
        val accounts = mutableMapOf<UUID, Account>()
        val devices = mutableMapOf<UUID, Device>()
        val identities = mutableListOf<LinkedIdentity>()
        var countForAccountCalls: Int = 0
        var failNextLinkWithSqlState: String? = null
        var failNextRegisterWithSqlState: String? = null
        var failNextMergeWithSqlException: SQLException? = null
        var injectIdentityOnConflict: LinkedIdentity? = null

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
            devices.entries.removeIf { it.value.accountId == accountId }
            identities.removeAll { it.accountId == accountId }
            return accounts.remove(accountId) != null
        }

        override fun deleteWithCleanup(
            scope: AccountTransactionScope,
            cleanup: (AccountTransactionScope) -> Unit,
        ): Boolean {
            cleanup(scope)
            devices.entries.removeIf { it.value.accountId == scope.accountId }
            identities.removeAll { it.accountId == scope.accountId }
            return accounts.remove(scope.accountId) != null
        }

        override suspend fun register(
            accountId: UUID,
            refreshTokenHash: String,
            deviceId: UUID,
            now: Instant,
        ): Device {
            failNextRegisterWithSqlState?.let { sqlState ->
                failNextRegisterWithSqlState = null
                throw SQLException("Simulated register failure", sqlState)
            }
            return Device(
                id = deviceId,
                accountId = accountId,
                refreshTokenHash = refreshTokenHash,
                lastSeenAt = now,
                createdAt = now,
                updatedAt = now,
            ).also { devices[deviceId] = it }
        }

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
            countForAccountCalls++
            return devices.values.count { it.accountId == scope.accountId }
        }

        override suspend fun updateRefreshTokenAndLastSeen(
            accountId: UUID,
            deviceId: UUID,
            refreshTokenHash: String,
            lastSeenAt: Instant,
            clearPreviousToken: Boolean,
        ): Device? {
            val existing = findById(accountId, deviceId) ?: return null
            return existing
                .copy(
                    refreshTokenHash = refreshTokenHash,
                    previousRefreshTokenHash = if (clearPreviousToken) null else existing.previousRefreshTokenHash,
                    previousRefreshTokenExpiresAt =
                        if (clearPreviousToken) null else existing.previousRefreshTokenExpiresAt,
                    lastSeenAt = lastSeenAt,
                    updatedAt = lastSeenAt,
                ).also { devices[deviceId] = it }
        }

        override fun updateRefreshTokenAndLastSeen(
            scope: AccountTransactionScope,
            deviceId: UUID,
            refreshTokenHash: String,
            lastSeenAt: Instant,
            clearPreviousToken: Boolean,
        ): Device? {
            val existing = findById(scope, deviceId) ?: return null
            return existing
                .copy(
                    refreshTokenHash = refreshTokenHash,
                    previousRefreshTokenHash = if (clearPreviousToken) null else existing.previousRefreshTokenHash,
                    previousRefreshTokenExpiresAt =
                        if (clearPreviousToken) null else existing.previousRefreshTokenExpiresAt,
                    lastSeenAt = lastSeenAt,
                    updatedAt = lastSeenAt,
                ).also { devices[deviceId] = it }
        }

        override suspend fun rotateRefreshToken(command: RefreshRotationCommand): RefreshRotationResult {
            val existing =
                findById(command.accountId, command.deviceId)
                    ?: return RefreshRotationResult.NotFoundOrMismatch
            return if (command.matchesPresentedHash(existing.refreshTokenHash)) {
                val updated =
                    existing.copy(
                        refreshTokenHash = command.newRefreshTokenHash,
                        previousRefreshTokenHash = existing.refreshTokenHash,
                        previousRefreshTokenExpiresAt = command.graceWindowExpiresAt,
                        lastSeenAt = command.now,
                        updatedAt = command.now,
                    )
                devices[existing.id] = updated
                RefreshRotationResult.Rotated(updated)
            } else {
                RefreshRotationResult.NotFoundOrMismatch
            }
        }

        override suspend fun delete(
            accountId: UUID,
            deviceId: UUID,
        ): Boolean {
            val existing = findById(accountId, deviceId) ?: return false
            devices.remove(existing.id)
            return true
        }

        override fun delete(
            scope: AccountTransactionScope,
            deviceId: UUID,
        ): Boolean {
            val existing = findById(scope, deviceId) ?: return false
            devices.remove(existing.id)
            return true
        }

        override suspend fun link(
            accountId: UUID,
            provider: IdentityProvider,
            providerSubject: String,
            id: UUID,
            now: Instant,
        ): LinkedIdentity = insertIdentity(accountId, provider, providerSubject, id, now)

        override fun link(
            scope: AccountTransactionScope,
            provider: IdentityProvider,
            providerSubject: String,
            id: UUID,
            now: Instant,
        ): LinkedIdentity = insertIdentity(scope.accountId, provider, providerSubject, id, now)

        private fun insertIdentity(
            accountId: UUID,
            provider: IdentityProvider,
            providerSubject: String,
            id: UUID,
            now: Instant,
        ): LinkedIdentity {
            failNextLinkWithSqlState?.let { sqlState ->
                failNextLinkWithSqlState = null
                injectIdentityOnConflict?.let { injected ->
                    identities += injected
                    injectIdentityOnConflict = null
                }
                throw SQLException("Simulated error", sqlState)
            }
            val identity =
                LinkedIdentity(
                    id = id,
                    accountId = accountId,
                    provider = provider,
                    providerSubject = providerSubject,
                    createdAt = now,
                )
            identities += identity
            return identity
        }

        override suspend fun listProvidersForAccount(accountId: UUID): List<IdentityProvider> = listProviders(accountId)

        override fun listProvidersForAccount(scope: AccountTransactionScope): List<IdentityProvider> =
            listProviders(
                accountId = scope.accountId,
            )

        private fun listProviders(accountId: UUID): List<IdentityProvider> =
            identities
                .filter { it.accountId == accountId }
                .map { it.provider }
                .sortedBy { it.wireName }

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
        ) {
            performMerge(sourceAccountId, targetAccountId, callerDeviceId)
        }

        override fun mergeAccountCore(
            scope: AccountTransactionScope,
            targetAccountId: UUID,
            callerDeviceId: UUID,
        ) {
            performMerge(scope.accountId, targetAccountId, callerDeviceId)
        }

        private fun performMerge(
            sourceAccountId: UUID,
            targetAccountId: UUID,
            callerDeviceId: UUID,
        ) {
            failNextMergeWithSqlException?.let { sqlException ->
                failNextMergeWithSqlException = null
                throw sqlException
            }
            val caller =
                devices[callerDeviceId]?.takeIf { it.accountId == sourceAccountId }
                    ?: throw SQLException("Caller device not found for source account", "P0002")
            devices[callerDeviceId] =
                caller.copy(
                    accountId = targetAccountId,
                    previousRefreshTokenHash = null,
                    previousRefreshTokenExpiresAt = null,
                )
            devices.entries.removeIf { it.value.accountId == sourceAccountId && it.key != callerDeviceId }
            val targetProviders = identities.filter { it.accountId == targetAccountId }.map { it.provider }.toSet()
            val updated =
                identities.mapNotNull { identity ->
                    when {
                        identity.accountId != sourceAccountId -> identity
                        identity.provider in targetProviders -> null
                        else -> identity.copy(accountId = targetAccountId)
                    }
                }
            identities.clear()
            identities.addAll(updated)
            accounts.remove(sourceAccountId)
        }
    }

    private class FakeGoogleVerifier(
        private val subjectsByToken: Map<String, String>,
        private val onVerify: (() -> Unit)? = null,
    ) : OidcTokenVerifier {
        override val provider: IdentityProvider = IdentityProvider.GOOGLE
        val seenExpectedNonces = mutableListOf<String?>()

        override suspend fun verify(
            idToken: String,
            expectedNonce: String?,
        ): VerifiedOidcIdentity {
            seenExpectedNonces += expectedNonce
            onVerify?.invoke()
            val subject = subjectsByToken[idToken] ?: throw UnauthorizedException("Invalid identity token.")
            return VerifiedOidcIdentity(provider = IdentityProvider.GOOGLE, subject = subject)
        }
    }

    private class FakeMergeParticipant : AccountMergeParticipant {
        val accountsWithData = mutableSetOf<UUID>()
        val mergedCalls = mutableListOf<Pair<UUID, UUID>>()

        override fun hasCloudData(scope: AccountTransactionScope): Boolean = scope.accountId in accountsWithData

        override fun mergeInto(
            scope: AccountTransactionScope,
            targetAccountId: UUID,
        ) {
            mergedCalls += scope.accountId to targetAccountId
            if (accountsWithData.remove(scope.accountId)) {
                accountsWithData += targetAccountId
            }
        }
    }

    private fun testDependencies(
        subjectsByToken: Map<String, String> = mapOf("tok-google-1" to "sub-1"),
        rateLimiters: AccountRateLimiters = AccountRateLimiters.defaults(),
        includeLinkingService: Boolean = true,
        mergeParticipant: FakeMergeParticipant = FakeMergeParticipant(),
        googleVerifier: FakeGoogleVerifier = FakeGoogleVerifier(subjectsByToken),
        dbClient: FakeDatabaseClient = FakeDatabaseClient(),
    ): Triple<AppDependencies, InMemoryLinkingStore, FakeMergeParticipant> {
        val store = InMemoryLinkingStore()
        val now = Instant.parse("2026-06-01T12:00:00Z")
        val tokenService = TokenService.fromConfig(config, clock = { now })
        val authService = AccountAuthService(dbClient, store, store, tokenService, clock = { now })
        val linkingService =
            if (includeLinkingService) {
                AccountLinkingService(
                    stores = AccountLinkingStores(dbClient, store, store, store),
                    tokenService = tokenService,
                    verifiers =
                        mapOf(
                            IdentityProvider.GOOGLE to googleVerifier,
                            IdentityProvider.APPLE to AppleIdTokenVerifier(),
                        ),
                    mergeParticipants = listOf(mergeParticipant),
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
            )
        return Triple(deps, store, mergeParticipant)
    }

    @Test
    fun `GET account and ALREADY_LINKED consolidate into single read-only snapshot transaction`() =
        testApplication {
            val dbClient = FakeDatabaseClient()
            val (deps, store, _) =
                testDependencies(
                    subjectsByToken = mapOf("tok-google-1" to "sub-google-1"),
                    dbClient = dbClient,
                )
            application { module(deps) }

            val created = createAccount(client, deps.json)
            val txBeforeSummary = dbClient.accountTxCount
            val snapshotBeforeSummary = dbClient.snapshotTxCount
            val countCallsBefore = store.countForAccountCalls
            val summary = getAccount(client, created.accessToken)
            assertThat(summary.status).isEqualTo(HttpStatusCode.OK)
            assertThat(dbClient.accountTxCount - txBeforeSummary).isEqualTo(1)
            assertThat(dbClient.snapshotTxCount - snapshotBeforeSummary).isEqualTo(1)
            assertThat(store.countForAccountCalls - countCallsBefore).isEqualTo(1)

            assertThat(postLink(client, deps.json, created.accessToken, "google", "tok-google-1").status)
                .isEqualTo(HttpStatusCode.OK)

            val txBeforeRepeat = dbClient.accountTxCount
            val snapshotBeforeRepeat = dbClient.snapshotTxCount
            val repeat = postLink(client, deps.json, created.accessToken, "google", "tok-google-1")
            assertThat(repeat.status).isEqualTo(HttpStatusCode.OK)
            assertThat(dbClient.accountTxCount - txBeforeRepeat).isEqualTo(1)
            assertThat(dbClient.snapshotTxCount - snapshotBeforeRepeat).isEqualTo(1)
            assertThat(deps.json.decodeFromString<AccountLinkResponse>(repeat.bodyAsText()).outcome)
                .isEqualTo(AccountLinkOutcome.ALREADY_LINKED)
        }

    @Test
    fun `GET account, LINKED, ALREADY_LINKED, and fresh-device sign-in follow OpenSpec wire contract`() =
        testApplication {
            val (deps, store, _) = testDependencies(subjectsByToken = mapOf("tok-google-1" to "sub-google-1"))
            application { module(deps) }

            val rootLogger = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
            val appender = ListAppender<ILoggingEvent>().apply { start() }
            rootLogger.addAppender(appender)
            try {
                assertThat(client.get("/v1/account").status).isEqualTo(HttpStatusCode.Unauthorized)

                val created = createAccount(client, deps.json)
                val summaryBefore = getAccount(client, created.accessToken)
                assertThat(summaryBefore.status).isEqualTo(HttpStatusCode.OK)
                assertThat(summaryBefore.headers[HttpHeaders.CacheControl]).isEqualTo("no-store")
                val summaryBeforeDto = deps.json.decodeFromString<AccountSummaryResponse>(summaryBefore.bodyAsText())
                assertThat(summaryBeforeDto.accountId).isEqualTo(created.accountId)
                assertThat(summaryBeforeDto.linkedProviders).isEmpty()
                assertThat(summaryBeforeDto.deviceCount).isEqualTo(1)

                val linkedRes = postLink(client, deps.json, created.accessToken, "google", "tok-google-1")
                assertThat(linkedRes.status).isEqualTo(HttpStatusCode.OK)
                assertThat(linkedRes.headers[HttpHeaders.CacheControl]).isEqualTo("no-store")
                val linkedBody = linkedRes.bodyAsText()
                assertThat(linkedBody).doesNotContain("accessToken")
                assertThat(linkedBody).doesNotContain("refreshToken")
                val linkedDto = deps.json.decodeFromString<AccountLinkResponse>(linkedBody)
                assertThat(linkedDto.outcome).isEqualTo(AccountLinkOutcome.LINKED)
                assertThat(linkedDto.accountId).isEqualTo(created.accountId)
                assertThat(linkedDto.linkedProviders).containsExactly("google")
                assertThat(store.identities.single().toString()).doesNotContain("sub-google-1")

                val repeatRes = postLink(client, deps.json, created.accessToken, "google", "tok-google-1")
                assertThat(repeatRes.status).isEqualTo(HttpStatusCode.OK)
                val repeatDto = deps.json.decodeFromString<AccountLinkResponse>(repeatRes.bodyAsText())
                assertThat(repeatDto.outcome).isEqualTo(AccountLinkOutcome.ALREADY_LINKED)
                assertThat(store.identities).hasSize(1)

                val signInRes = postSignIn(client, deps.json, "google", "tok-google-1", forwardedFor = "203.0.113.9")
                assertThat(signInRes.status).isEqualTo(HttpStatusCode.OK)
                assertThat(signInRes.headers[HttpHeaders.CacheControl]).isEqualTo("no-store")
                val signInDto = deps.json.decodeFromString<AuthTokensResponse>(signInRes.bodyAsText())
                assertThat(signInDto.accountId).isEqualTo(created.accountId)
                assertThat(signInDto.deviceId).isNotEqualTo(created.deviceId)

                val summaryAfter =
                    deps.json.decodeFromString<AccountSummaryResponse>(
                        getAccount(client, signInDto.accessToken).bodyAsText(),
                    )
                assertThat(summaryAfter.linkedProviders).containsExactly("google")
                assertThat(summaryAfter.deviceCount).isEqualTo(2)

                for (event in appender.list) {
                    assertThat(event.formattedMessage).doesNotContain("tok-google-1")
                    assertThat(event.formattedMessage).doesNotContain("sub-google-1")
                    assertThat(event.formattedMessage).doesNotContain("203.0.113.9")
                    assertThat(event.formattedMessage).doesNotContain(signInDto.accessToken)
                    assertThat(event.formattedMessage).doesNotContain(signInDto.refreshToken)
                }
            } finally {
                rootLogger.detachAppender(appender)
                appender.stop()
            }
        }

    @Test
    fun `cross-account linking switches when empty, prompts on data, and merges when confirmed`() =
        testApplication {
            val (deps, store, participant) = testDependencies(subjectsByToken = mapOf("tok-google-1" to "sub-1"))
            application { module(deps) }

            val target = createAccount(client, deps.json)
            assertThat(postLink(client, deps.json, target.accessToken, "google", "tok-google-1").status)
                .isEqualTo(HttpStatusCode.OK)

            // Empty source account silently switches to target and issues usable refresh tokens.
            val emptySource = createAccount(client, deps.json)
            val switchRes = postLink(client, deps.json, emptySource.accessToken, "google", "tok-google-1")
            assertThat(switchRes.status).isEqualTo(HttpStatusCode.OK)
            val switchDto = deps.json.decodeFromString<AccountLinkResponse>(switchRes.bodyAsText())
            assertThat(switchDto.outcome).isEqualTo(AccountLinkOutcome.SWITCHED)
            assertThat(switchDto.accountId).isEqualTo(target.accountId)
            assertThat(switchDto.deviceId).isEqualTo(emptySource.deviceId)
            assertThat(switchDto.accessToken).isNotNull()
            assertThat(switchDto.refreshToken).isNotNull()
            assertThat(switchDto.toString()).doesNotContain(checkNotNull(switchDto.accessToken))
            assertThat(switchDto.toString()).doesNotContain(checkNotNull(switchDto.refreshToken))
            assertThat(store.accounts.containsKey(UUID.fromString(emptySource.accountId))).isFalse()

            val refreshAfterSwitch = postRefresh(client, deps.json, checkNotNull(switchDto.refreshToken))
            assertThat(refreshAfterSwitch.status).isEqualTo(HttpStatusCode.OK)

            // Data-bearing source requires confirmation; zero mutation when confirmMerge == false.
            val dataSource = createAccount(client, deps.json)
            val dataSourceId = UUID.fromString(dataSource.accountId)
            participant.accountsWithData += dataSourceId

            val conflictRes = postLink(client, deps.json, dataSource.accessToken, "google", "tok-google-1", false)
            assertThat(conflictRes.status).isEqualTo(HttpStatusCode.Conflict)
            assertThat(conflictRes.contentType()?.withoutParameters()).isEqualTo(ContentType.Application.ProblemJson)
            val problem = deps.json.decodeFromString<ProblemDetails>(conflictRes.bodyAsText())
            assertThat(problem.code).isEqualTo(ErrorCode.ACCOUNT_MERGE_REQUIRED)
            assertThat(problem.retryable).isFalse()
            assertThat(store.accounts.containsKey(dataSourceId)).isTrue()
            assertThat(participant.mergedCalls).isEmpty()

            // Confirming merge consolidates participant data, deletes source, and returns fresh usable tokens.
            val mergeRes = postLink(client, deps.json, dataSource.accessToken, "google", "tok-google-1", true)
            assertThat(mergeRes.status).isEqualTo(HttpStatusCode.OK)
            val mergeDto = deps.json.decodeFromString<AccountLinkResponse>(mergeRes.bodyAsText())
            assertThat(mergeDto.outcome).isEqualTo(AccountLinkOutcome.MERGED)
            assertThat(mergeDto.accountId).isEqualTo(target.accountId)
            assertThat(mergeDto.deviceId).isEqualTo(dataSource.deviceId)
            assertThat(participant.mergedCalls).containsExactly(dataSourceId to UUID.fromString(target.accountId))
            assertThat(store.accounts.containsKey(dataSourceId)).isFalse()
            assertThat(postRefresh(client, deps.json, checkNotNull(mergeDto.refreshToken)).status)
                .isEqualTo(HttpStatusCode.OK)
        }

    @Test
    fun `link and sign-in handle validation, unlinked 404, unconfigured provider 503, and race conflicts`() =
        testApplication {
            val (deps, store, _) = testDependencies(subjectsByToken = mapOf("tok-unlinked" to "sub-missing"))
            application { module(deps) }

            val account = createAccount(client, deps.json)

            val unknownProvider = postLink(client, deps.json, account.accessToken, "github", "tok-unlinked")
            assertThat(unknownProvider.status).isEqualTo(HttpStatusCode.BadRequest)
            assertThat(deps.json.decodeFromString<ProblemDetails>(unknownProvider.bodyAsText()).code)
                .isEqualTo(ErrorCode.INVALID_REQUEST)

            val blankToken = postLink(client, deps.json, account.accessToken, "google", "   ")
            assertThat(blankToken.status).isEqualTo(HttpStatusCode.BadRequest)

            val appleLink = postLink(client, deps.json, account.accessToken, "apple", "apple-token")
            assertThat(appleLink.status).isEqualTo(HttpStatusCode.ServiceUnavailable)
            assertThat(deps.json.decodeFromString<ProblemDetails>(appleLink.bodyAsText()).code)
                .isEqualTo(ErrorCode.SERVICE_UNAVAILABLE)

            val unlinkedSignIn = postSignIn(client, deps.json, "google", "tok-unlinked")
            assertThat(unlinkedSignIn.status).isEqualTo(HttpStatusCode.NotFound)
            assertThat(deps.json.decodeFromString<ProblemDetails>(unlinkedSignIn.bodyAsText()).code)
                .isEqualTo(ErrorCode.NOT_FOUND)

            // Unique violation race where caller's own account won returns ALREADY_LINKED.
            store.failNextLinkWithSqlState = "23505"
            store.injectIdentityOnConflict =
                LinkedIdentity(
                    id = UUID.randomUUID(),
                    accountId = UUID.fromString(account.accountId),
                    provider = IdentityProvider.GOOGLE,
                    providerSubject = "sub-missing",
                    createdAt = Instant.parse("2026-06-01T12:00:00Z"),
                )
            val raceSameOwner = postLink(client, deps.json, account.accessToken, "google", "tok-unlinked")
            assertThat(raceSameOwner.status).isEqualTo(HttpStatusCode.OK)
            assertThat(deps.json.decodeFromString<AccountLinkResponse>(raceSameOwner.bodyAsText()).outcome)
                .isEqualTo(AccountLinkOutcome.ALREADY_LINKED)

            // Unique violation race where another account owns the identity returns 409 CONFLICT.
            val otherAccount = createAccount(client, deps.json)
            store.identities.clear()
            store.failNextLinkWithSqlState = "23505"
            store.injectIdentityOnConflict =
                LinkedIdentity(
                    id = UUID.randomUUID(),
                    accountId = UUID.fromString(otherAccount.accountId),
                    provider = IdentityProvider.GOOGLE,
                    providerSubject = "sub-missing",
                    createdAt = Instant.parse("2026-06-01T12:00:00Z"),
                )
            val raceOtherOwner = postLink(client, deps.json, account.accessToken, "google", "tok-unlinked")
            assertThat(raceOtherOwner.status).isEqualTo(HttpStatusCode.Conflict)
            assertThat(deps.json.decodeFromString<ProblemDetails>(raceOtherOwner.bodyAsText()).code)
                .isEqualTo(ErrorCode.CONFLICT)
        }

    @Test
    fun `link, sign-in, and GET account enforce rate limiting and unconfigured service returns 503`() =
        testApplication {
            val now = Instant.parse("2026-06-01T12:00:00Z")
            val tightLimiters =
                AccountRateLimiters(
                    accountCreate = RollingWindowRateLimiter(10, 60.seconds, nowProvider = { now }),
                    tokenRefresh = RollingWindowRateLimiter(10, 60.seconds, nowProvider = { now }),
                    deviceRevoke = RollingWindowRateLimiter(10, 60.seconds, nowProvider = { now }),
                    accountSummary = RollingWindowRateLimiter(1, 60.seconds, nowProvider = { now }),
                    accountLink = RollingWindowRateLimiter(1, 60.seconds, nowProvider = { now }),
                    authSignIn = RollingWindowRateLimiter(1, 60.seconds, nowProvider = { now }),
                )
            val (deps, _, _) = testDependencies(rateLimiters = tightLimiters)
            application { module(deps) }

            val account = createAccount(client, deps.json)
            assertThat(getAccount(client, account.accessToken).status).isEqualTo(HttpStatusCode.OK)
            val summaryLimited = getAccount(client, account.accessToken)
            assertThat(summaryLimited.status).isEqualTo(HttpStatusCode.TooManyRequests)
            assertThat(summaryLimited.headers[HttpHeaders.RetryAfter]).isEqualTo("60")

            assertThat(postLink(client, deps.json, account.accessToken, "google", "tok-google-1").status)
                .isEqualTo(HttpStatusCode.OK)
            val linkLimited = postLink(client, deps.json, account.accessToken, "google", "tok-google-1")
            assertThat(linkLimited.status).isEqualTo(HttpStatusCode.TooManyRequests)
            assertThat(linkLimited.headers[HttpHeaders.RetryAfter]).isEqualTo("60")

            assertThat(postSignIn(client, deps.json, "google", "tok-google-1", "198.51.100.7").status)
                .isEqualTo(HttpStatusCode.OK)
            val signInLimited = postSignIn(client, deps.json, "google", "tok-google-1", "198.51.100.7")
            assertThat(signInLimited.status).isEqualTo(HttpStatusCode.TooManyRequests)
            assertThat(signInLimited.headers[HttpHeaders.RetryAfter]).isEqualTo("60")
        }

    @Test
    fun `post-JWKS revoked caller device is rejected across link, already-linked, and cross-account merge`() =
        testApplication {
            var onVerifyHook: (() -> Unit)? = null
            val verifier =
                FakeGoogleVerifier(
                    subjectsByToken = mapOf("tok-google-1" to "sub-1"),
                    onVerify = { onVerifyHook?.invoke() },
                )
            val (deps, store, _) = testDependencies(googleVerifier = verifier)
            application { module(deps) }

            // Unclaimed branch: revoke caller device during remote JWKS verification.
            val account1 = createAccount(client, deps.json)
            onVerifyHook = { store.devices.remove(UUID.fromString(account1.deviceId)) }
            val unclaimedRevoked = postLink(client, deps.json, account1.accessToken, "google", "tok-google-1")
            assertThat(unclaimedRevoked.status).isEqualTo(HttpStatusCode.Unauthorized)
            assertThat(store.identities).isEmpty()

            // Already-linked branch: revoke caller device during remote JWKS verification.
            onVerifyHook = null
            val owner = createAccount(client, deps.json)
            assertThat(postLink(client, deps.json, owner.accessToken, "google", "tok-google-1").status)
                .isEqualTo(HttpStatusCode.OK)
            onVerifyHook = { store.devices.remove(UUID.fromString(owner.deviceId)) }
            val alreadyLinkedRevoked = postLink(client, deps.json, owner.accessToken, "google", "tok-google-1")
            assertThat(alreadyLinkedRevoked.status).isEqualTo(HttpStatusCode.Unauthorized)

            // Cross-account conflict branch: revoke caller device during remote JWKS verification.
            onVerifyHook = null
            val source = createAccount(client, deps.json)
            onVerifyHook = { store.devices.remove(UUID.fromString(source.deviceId)) }
            val crossAccountRevoked = postLink(client, deps.json, source.accessToken, "google", "tok-google-1")
            assertThat(crossAccountRevoked.status).isEqualTo(HttpStatusCode.Unauthorized)
            assertThat(store.accounts.containsKey(UUID.fromString(source.accountId))).isTrue()
        }

    @Test
    fun `concurrent delete SQL states P0002 and 23503 map cleanly without returning 500`() =
        testApplication {
            val (deps, store, _) = testDependencies(subjectsByToken = mapOf("tok-google-1" to "sub-1"))
            application { module(deps) }

            val target = createAccount(client, deps.json)
            // Link fails with 23503 (caller account deleted concurrently) -> 401.
            store.failNextLinkWithSqlState = "23503"
            val linkFkResp = postLink(client, deps.json, target.accessToken, "google", "tok-google-1")
            assertThat(linkFkResp.status).isEqualTo(HttpStatusCode.Unauthorized)

            assertThat(postLink(client, deps.json, target.accessToken, "google", "tok-google-1").status)
                .isEqualTo(HttpStatusCode.OK)

            // Sign-in fails with 23503 (account deleted concurrently) -> 404.
            store.failNextRegisterWithSqlState = "23503"
            val signInFkResp = postSignIn(client, deps.json, "google", "tok-google-1")
            assertThat(signInFkResp.status).isEqualTo(HttpStatusCode.NotFound)

            // Merge fails with P0002 for source/device -> 401; target -> 409; 23503 -> 409.
            val source = createAccount(client, deps.json)
            store.failNextMergeWithSqlException = SQLException("Source account not found", "P0002")
            assertThat(postLink(client, deps.json, source.accessToken, "google", "tok-google-1").status)
                .isEqualTo(HttpStatusCode.Unauthorized)

            store.failNextMergeWithSqlException = SQLException("Caller device not found for source account", "P0002")
            assertThat(postLink(client, deps.json, source.accessToken, "google", "tok-google-1").status)
                .isEqualTo(HttpStatusCode.Unauthorized)

            store.failNextMergeWithSqlException = SQLException("Target account not found", "P0002")
            assertThat(postLink(client, deps.json, source.accessToken, "google", "tok-google-1").status)
                .isEqualTo(HttpStatusCode.Conflict)

            store.failNextMergeWithSqlException = SQLException("FK violation", "23503")
            assertThat(postLink(client, deps.json, source.accessToken, "google", "tok-google-1").status)
                .isEqualTo(HttpStatusCode.Conflict)
        }

    @Test
    fun `nonce is validated, hashed with lowercase SHA-256 before verifier check, and redacted in toString`() =
        testApplication {
            val verifier = FakeGoogleVerifier(mapOf("tok-google-1" to "sub-1"))
            val (deps, _, _) = testDependencies(googleVerifier = verifier)
            application { module(deps) }

            val account = createAccount(client, deps.json)
            val rawNonce = "raw-nonce-for-binding-1234567890"
            val expectedHash = AccountLinkingService.sha256Hex(rawNonce)

            assertThat(postLink(client, deps.json, account.accessToken, "google", "tok-google-1", nonce = "   ").status)
                .isEqualTo(HttpStatusCode.BadRequest)
            assertThat(
                postLink(
                    client,
                    deps.json,
                    account.accessToken,
                    "google",
                    "tok-google-1",
                    nonce = "x".repeat(AccountLinkingService.MAX_NONCE_LENGTH + 1),
                ).status,
            ).isEqualTo(HttpStatusCode.BadRequest)
            assertThat(postSignIn(client, deps.json, "google", "tok-google-1", nonce = "").status)
                .isEqualTo(HttpStatusCode.BadRequest)

            val linkRes =
                postLink(client, deps.json, account.accessToken, "google", "tok-google-1", nonce = rawNonce)
            assertThat(linkRes.status).isEqualTo(HttpStatusCode.OK)
            val signInRes = postSignIn(client, deps.json, "google", "tok-google-1", nonce = rawNonce)
            assertThat(signInRes.status).isEqualTo(HttpStatusCode.OK)
            assertThat(verifier.seenExpectedNonces).containsExactly(expectedHash, expectedHash).inOrder()

            assertThat(AccountLinkRequest("google", "secret-id-token", true, rawNonce).toString())
                .doesNotContain(rawNonce)
            assertThat(SignInRequest("google", "secret-id-token", rawNonce).toString())
                .doesNotContain(rawNonce)
        }

    @Test
    fun `unconfigured accountLinkingService returns 503 and DTO toString redacts secrets`() =
        testApplication {
            val (deps, _, _) = testDependencies(includeLinkingService = false)
            application { module(deps) }

            val signInRes = postSignIn(client, deps.json, "google", "secret-id-token")
            assertThat(signInRes.status).isEqualTo(HttpStatusCode.ServiceUnavailable)

            assertThat(AccountLinkRequest("google", "secret-id-token", true, "secret-nonce").toString())
                .doesNotContain("secret-id-token")
            assertThat(AccountLinkRequest("google", "secret-id-token", true, "secret-nonce").toString())
                .doesNotContain("secret-nonce")
            assertThat(SignInRequest("google", "secret-id-token", "secret-nonce").toString())
                .doesNotContain("secret-id-token")
            assertThat(SignInRequest("google", "secret-id-token", "secret-nonce").toString())
                .doesNotContain("secret-nonce")

            val dbClient = mockk<DatabaseClient>(relaxed = true)
            val wired = AppDependencies.withDatabase(config, dbClient, DatabaseHealthCheck(dbClient))
            assertThat(wired.accountLinkingService).isNotNull()
        }

    private suspend fun createAccount(
        httpClient: HttpClient,
        json: Json,
    ): AuthTokensResponse = json.decodeFromString(httpClient.post("/v1/accounts").bodyAsText())

    private suspend fun getAccount(
        httpClient: HttpClient,
        accessToken: String,
    ): HttpResponse =
        httpClient.get("/v1/account") {
            header(HttpHeaders.Authorization, "Bearer $accessToken")
        }

    private suspend fun postLink(
        httpClient: HttpClient,
        json: Json,
        accessToken: String,
        provider: String,
        idToken: String,
        confirmMerge: Boolean = false,
        nonce: String? = null,
    ): HttpResponse =
        httpClient.post("/v1/account/link") {
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody(
                json.encodeToString(
                    AccountLinkRequest.serializer(),
                    AccountLinkRequest(
                        provider = provider,
                        idToken = idToken,
                        confirmMerge = confirmMerge,
                        nonce = nonce,
                    ),
                ),
            )
        }

    private suspend fun postSignIn(
        httpClient: HttpClient,
        json: Json,
        provider: String,
        idToken: String,
        forwardedFor: String? = null,
        nonce: String? = null,
    ): HttpResponse =
        httpClient.post("/v1/auth/sign-in") {
            forwardedFor?.let { header(HttpHeaders.XForwardedFor, it) }
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(SignInRequest.serializer(), SignInRequest(provider, idToken, nonce)))
        }

    private suspend fun postRefresh(
        httpClient: HttpClient,
        json: Json,
        refreshToken: String,
    ): HttpResponse =
        httpClient.post("/v1/auth/refresh") {
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(RefreshTokenRequest.serializer(), RefreshTokenRequest(refreshToken)))
        }
}
