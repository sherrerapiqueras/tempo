package com.mandrecode.tempo.features.cloud.data.repository

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import com.mandrecode.tempo.features.backup.domain.repository.BackupRepository
import com.mandrecode.tempo.features.backup.domain.usecase.FakeCloudSecretTransferStore
import com.mandrecode.tempo.features.backup.domain.usecase.HasLocalDataUseCase
import com.mandrecode.tempo.features.cloud.data.remote.CloudAccountApiClient
import com.mandrecode.tempo.features.cloud.domain.model.CloudCredential
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudRestoreState
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.model.TransferProtectionStatus
import com.mandrecode.tempo.features.cloud.domain.repository.CloudCredentialStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Instant

class CloudAccountRepositoryImplTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
    private val enabledFlags = FeatureFlags.of(FeatureFlag.CLOUD_ACCOUNT to true, FeatureFlag.DRIVE_BACKUP to true)
    private val cloudOnlyFlags = FeatureFlags.of(FeatureFlag.CLOUD_ACCOUNT to true, FeatureFlag.DRIVE_BACKUP to false)
    private val disabledFlags = FeatureFlags.of(FeatureFlag.CLOUD_ACCOUNT to false)
    private val sampleExpiry = Instant.parse("2026-12-22T21:00:00Z")
    private val newerExpiry = Instant.parse("2026-12-22T22:00:00Z")

    private val initialCredential =
        CloudCredential(
            accountId = "acc-1",
            deviceId = "dev-1",
            accessToken = "stale-access",
            refreshToken = "refresh-1",
            expiresAt = sampleExpiry,
        )

    private class FakeCredentialStore(
        var stored: CloudCredential? = null,
        var storedLabel: String? = null,
    ) : CloudCredentialStore {
        var clearCalls = 0
        var saveCalls = 0
        var failSaveWith: Exception? = null

        override fun read(): CloudCredential? = stored

        override fun save(credential: CloudCredential) {
            failSaveWith?.let { throw it }
            saveCalls++
            if (stored?.accountId != credential.accountId) {
                storedLabel = null
            }
            stored = credential
        }

        override fun save(
            credential: CloudCredential,
            displayLabel: String?,
        ) {
            failSaveWith?.let { throw it }
            saveCalls++
            stored = credential
            storedLabel = displayLabel?.trim()?.takeIf { it.isNotEmpty() }
        }

        override fun readDisplayLabel(): String? = storedLabel

        override fun saveDisplayLabel(displayLabel: String?) {
            storedLabel = displayLabel?.trim()?.takeIf { it.isNotEmpty() }
        }

        override fun clear() {
            clearCalls++
            stored = null
            storedLabel = null
        }
    }

    private fun backupRepo(hasData: Boolean): BackupRepository =
        mockk {
            coEvery { hasUserData() } returns hasData
        }

    private fun apiClient(engine: MockEngine): CloudAccountApiClient =
        CloudAccountApiClient(
            httpClient =
                HttpClient(engine) {
                    expectSuccess = false
                    install(ContentNegotiation) {
                        json(
                            Json {
                                ignoreUnknownKeys = true
                                explicitNulls = false
                            },
                        )
                    }
                },
            baseUrl = "https://api.tempo.test",
        )

    private fun createRepository(
        engine: MockEngine,
        store: FakeCredentialStore = FakeCredentialStore(),
        transferStore: FakeCloudSecretTransferStore = FakeCloudSecretTransferStore(),
        backupRepository: BackupRepository = backupRepo(hasData = false),
        flags: FeatureFlags = enabledFlags,
    ) = CloudAccountRepositoryImpl(
        apiClient = apiClient(engine),
        credentialStore = store,
        secretTransferStore = transferStore,
        hasLocalData = HasLocalDataUseCase(backupRepository),
        featureFlags = flags,
    )

    @Test
    fun givenFlagDisabled_whenCallingRepository_thenReturnsDisabledWithZeroNetworkOrStorageOrIpcAccess() =
        runTest {
            var requestCount = 0
            val engine =
                MockEngine {
                    requestCount++
                    respond("", HttpStatusCode.OK)
                }
            val store = FakeCredentialStore(stored = initialCredential)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = initialCredential)
            val backupRepository = backupRepo(hasData = true)
            val repository = createRepository(engine, store, transferStore, backupRepository, disabledFlags)

            assertThat(repository.currentAccount.value).isNull()
            assertThat(repository.createAnonymousAccount()).isEqualTo(CloudResult.Failure(CloudError.Disabled))
            assertThat(repository.getAccountSummary()).isEqualTo(CloudResult.Failure(CloudError.Disabled))
            assertThat(repository.linkGoogleAccount("tok")).isEqualTo(CloudResult.Failure(CloudError.Disabled))
            assertThat(repository.signInWithGoogle("tok")).isEqualTo(CloudResult.Failure(CloudError.Disabled))
            assertThat(repository.listDevices()).isEqualTo(CloudResult.Failure(CloudError.Disabled))
            assertThat(repository.revokeDevice("dev-2")).isEqualTo(CloudResult.Failure(CloudError.Disabled))
            assertThat(repository.exportAccountData()).isEqualTo(CloudResult.Failure(CloudError.Disabled))
            assertThat(repository.deleteAccount()).isEqualTo(CloudResult.Failure(CloudError.Disabled))
            assertThat(repository.checkSecretRestore()).isEqualTo(CloudRestoreState.Unknown)
            assertThat(repository.refreshTransferProtectionStatus()).isEqualTo(TransferProtectionStatus.UNAVAILABLE)
            repository.clearCloudAccount()

            assertThat(requestCount).isEqualTo(0)
            assertThat(store.saveCalls).isEqualTo(0)
            assertThat(store.clearCalls).isEqualTo(0)
            assertThat(transferStore.checkCalls).isEqualTo(0)
            assertThat(transferStore.readCredentialCalls).isEqualTo(0)
            assertThat(transferStore.saveCredentialCalls).isEqualTo(0)
            assertThat(transferStore.deleteCredentialCalls).isEqualTo(0)
            coVerify(exactly = 0) { backupRepository.hasUserData() }
        }

    @Test
    fun givenNoStoredCredentials_whenInitializedAndListing_thenPerformsZeroNetworkCalls() =
        runTest {
            var requestCount = 0
            val engine =
                MockEngine {
                    requestCount++
                    respond("", HttpStatusCode.OK)
                }
            val repository = createRepository(engine)

            assertThat(repository.currentAccount.value).isNull()
            assertThat(repository.listDevices()).isEqualTo(CloudResult.Failure(CloudError.NotSignedIn))
            assertThat(repository.revokeDevice("dev-2")).isEqualTo(CloudResult.Failure(CloudError.NotSignedIn))
            assertThat(requestCount).isEqualTo(0)
        }

    @Test
    fun givenOptIn_whenCreateAnonymousAccountSucceeds_thenPersistsLocallyAndMirrorsToBlockStore() =
        runTest {
            val engine =
                MockEngine {
                    respond(
                        content =
                            """
                            {
                              "accountId": "acc-new",
                              "deviceId": "dev-new",
                              "accessToken": "access-new",
                              "refreshToken": "refresh-new",
                              "tokenType": "Bearer",
                              "expiresAt": "2026-12-22T21:00:00Z"
                            }
                            """.trimIndent(),
                        status = HttpStatusCode.Created,
                        headers = jsonHeaders,
                    )
                }
            val store = FakeCredentialStore()
            val transferStore = FakeCloudSecretTransferStore()
            val repository = createRepository(engine, store, transferStore)

            val result = repository.createAnonymousAccount()

            assertThat(result).isInstanceOf(CloudResult.Success::class.java)
            val account = (result as CloudResult.Success).data
            assertThat(account.accountId).isEqualTo("acc-new")
            assertThat(account.deviceId).isEqualTo("dev-new")
            assertThat(repository.currentAccount.value).isEqualTo(account)
            assertThat(repository.restoreState.value).isEqualTo(CloudRestoreState.Active)
            assertThat(repository.transferProtectionStatus.value)
                .isEqualTo(TransferProtectionStatus.E2EE_CLOUD_AVAILABLE)
            assertThat(store.stored?.accessToken).isEqualTo("access-new")
            assertThat(transferStore.storedCredential?.refreshToken).isEqualTo("refresh-new")
        }

    @Test
    fun givenConcurrent401Responses_whenListingDevices_thenPerformsOneRefreshAndMirrorsRotatedToken() =
        runTest {
            val refreshCalls = AtomicInteger(0)
            val engine = concurrent401MockEngine(refreshCalls)
            val store = FakeCredentialStore(stored = initialCredential)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = initialCredential)
            val repository = createRepository(engine, store, transferStore)

            val results =
                listOf(
                    async { repository.listDevices() },
                    async { repository.listDevices() },
                ).awaitAll()

            assertThat(refreshCalls.get()).isEqualTo(1)
            assertThat(results).hasSize(2)
            results.forEach { result ->
                assertThat(result).isInstanceOf(CloudResult.Success::class.java)
                assertThat((result as CloudResult.Success).data.single().id).isEqualTo("dev-1")
            }
            assertThat(store.stored?.accessToken).isEqualTo("fresh-access")
            assertThat(store.stored?.refreshToken).isEqualTo("refresh-2")
            assertThat(transferStore.storedCredential?.refreshToken).isEqualTo("refresh-2")
            assertThat(transferStore.saveCredentialCalls).isEqualTo(1)
        }

    private fun concurrent401MockEngine(refreshCalls: AtomicInteger): MockEngine {
        val initialRequestsSeen = AtomicInteger(0)
        val bothSaw401 = CompletableDeferred<Unit>()
        return MockEngine { request ->
            val path = request.url.encodedPath
            when {
                path == CloudAccountApiClient.REFRESH_PATH -> {
                    refreshCalls.incrementAndGet()
                    respond(
                        content =
                            """
                            {
                              "accountId": "acc-1",
                              "deviceId": "dev-1",
                              "accessToken": "fresh-access",
                              "refreshToken": "refresh-2",
                              "tokenType": "Bearer",
                              "expiresAt": "2026-12-22T21:15:00Z"
                            }
                            """.trimIndent(),
                        status = HttpStatusCode.OK,
                        headers = jsonHeaders,
                    )
                }

                request.headers[HttpHeaders.Authorization] == "Bearer stale-access" -> {
                    if (initialRequestsSeen.incrementAndGet() == 2) bothSaw401.complete(Unit)
                    bothSaw401.await()
                    respond(
                        content = """{"code":"UNAUTHORIZED","retryable":false}""",
                        status = HttpStatusCode.Unauthorized,
                        headers = jsonHeaders,
                    )
                }

                request.headers[HttpHeaders.Authorization] == "Bearer fresh-access" -> {
                    respond(
                        content =
                            """
                            {
                              "devices": [
                                {
                                  "id": "dev-1",
                                  "createdAt": "2026-12-20T10:00:00Z",
                                  "lastSeenAt": "2026-12-22T20:00:00Z",
                                  "isCurrent": true
                                }
                              ]
                            }
                            """.trimIndent(),
                        status = HttpStatusCode.OK,
                        headers = jsonHeaders,
                    )
                }

                else -> {
                    respond("", HttpStatusCode.BadRequest)
                }
            }
        }
    }

    @Test
    fun givenRefreshReturns401_whenListingDevices_thenClearsLocalAndBlockStoreCredentials() =
        runTest {
            val engine =
                MockEngine {
                    respond(
                        content = """{"code":"UNAUTHORIZED","retryable":false}""",
                        status = HttpStatusCode.Unauthorized,
                        headers = jsonHeaders,
                    )
                }
            val store = FakeCredentialStore(stored = initialCredential)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = initialCredential)
            val repository = createRepository(engine, store, transferStore)

            val result = repository.listDevices()

            assertThat(result).isEqualTo(CloudResult.Failure(CloudError.SessionRevoked))
            assertThat(store.stored).isNull()
            assertThat(store.clearCalls).isEqualTo(1)
            assertThat(transferStore.storedCredential).isNull()
            assertThat(transferStore.deleteCredentialCalls).isEqualTo(1)
            assertThat(repository.currentAccount.value).isNull()
            assertThat(repository.restoreState.value).isEqualTo(CloudRestoreState.LocalOnly)
        }

    @Test
    fun givenRefreshReturnsRateLimited_whenListingDevices_thenPreservesCredentials() =
        runTest {
            val engine =
                MockEngine { request ->
                    if (request.url.encodedPath == CloudAccountApiClient.REFRESH_PATH) {
                        respond(
                            content = """{"code":"RATE_LIMITED","retryable":true}""",
                            status = HttpStatusCode.TooManyRequests,
                            headers = jsonHeaders,
                        )
                    } else {
                        respond(
                            content = """{"code":"UNAUTHORIZED","retryable":false}""",
                            status = HttpStatusCode.Unauthorized,
                            headers = jsonHeaders,
                        )
                    }
                }
            val store = FakeCredentialStore(stored = initialCredential)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = initialCredential)
            val repository = createRepository(engine, store, transferStore)

            val result = repository.listDevices()

            assertThat(result).isEqualTo(CloudResult.Failure(CloudError.RateLimited(retryAfterSeconds = null)))
            assertThat(store.stored).isEqualTo(initialCredential)
            assertThat(transferStore.storedCredential).isEqualTo(initialCredential)
            assertThat(store.clearCalls).isEqualTo(0)
            assertThat(transferStore.deleteCredentialCalls).isEqualTo(0)
        }

    @Test
    fun givenCurrentDeviceRevoked_whenRevokeDeviceSucceeds_thenClearsLocalAndBlockStoreCredentials() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.NoContent) }
            val store = FakeCredentialStore(stored = initialCredential)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = initialCredential)
            val repository = createRepository(engine, store, transferStore)

            val result = repository.revokeDevice("dev-1")

            assertThat(result).isEqualTo(CloudResult.Success(Unit))
            assertThat(store.stored).isNull()
            assertThat(transferStore.storedCredential).isNull()
            assertThat(transferStore.deleteCredentialCalls).isEqualTo(1)
            assertThat(repository.currentAccount.value).isNull()
        }

    @Test
    fun givenOtherDeviceRevoked_whenRevokeDeviceSucceeds_thenKeepsLocalAndBlockStoreCredentials() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.NoContent) }
            val store = FakeCredentialStore(stored = initialCredential)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = initialCredential)
            val repository = createRepository(engine, store, transferStore)

            val result = repository.revokeDevice("dev-2")

            assertThat(result).isEqualTo(CloudResult.Success(Unit))
            assertThat(store.stored).isEqualTo(initialCredential)
            assertThat(transferStore.storedCredential).isEqualTo(initialCredential)
            assertThat(repository.currentAccount.value).isEqualTo(initialCredential.toAccount())
        }

    @Test
    fun givenExplicitAccountClear_whenCalled_thenClearsLocalAndBlockStoreCredentials() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.OK) }
            val store = FakeCredentialStore(stored = initialCredential)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = initialCredential)
            val repository = createRepository(engine, store, transferStore)

            repository.clearCloudAccount()

            assertThat(store.stored).isNull()
            assertThat(transferStore.storedCredential).isNull()
            assertThat(repository.currentAccount.value).isNull()
            assertThat(repository.restoreState.value).isEqualTo(CloudRestoreState.LocalOnly)
        }

    // --- 2x2 restore-trap matrix (#291) ---

    @Test
    fun givenBlockStoreCredentialAndEmptyDb_whenCheckingRestore_thenHydratesAndExposesRestoredWithoutLocalData() =
        runTest {
            var requestCount = 0
            val engine =
                MockEngine {
                    requestCount++
                    respond("", HttpStatusCode.OK)
                }
            val store = FakeCredentialStore(stored = null)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = initialCredential)
            val repository = createRepository(engine, store, transferStore, backupRepo(hasData = false), enabledFlags)

            val state = repository.checkSecretRestore()

            assertThat(state).isEqualTo(
                CloudRestoreState.RestoredWithoutLocalData(
                    account = initialCredential.toAccount(),
                    driveBackupAvailable = true,
                ),
            )
            assertThat(store.stored).isEqualTo(initialCredential)
            assertThat(repository.currentAccount.value).isEqualTo(initialCredential.toAccount())
            assertThat(requestCount).isEqualTo(0)
        }

    @Test
    fun givenBlockStoreCredentialAndEmptyDbWithDriveOff_whenCheckingRestore_thenSetsDriveBackupAvailableFalse() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.OK) }
            val store = FakeCredentialStore(stored = null)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = initialCredential)
            val repository = createRepository(engine, store, transferStore, backupRepo(hasData = false), cloudOnlyFlags)

            val state = repository.checkSecretRestore()

            assertThat(state).isEqualTo(
                CloudRestoreState.RestoredWithoutLocalData(
                    account = initialCredential.toAccount(),
                    driveBackupAvailable = false,
                ),
            )
        }

    @Test
    fun givenNoCredentialAndExistingDb_whenCheckingRestore_thenStaysLocalOnlyWithZeroNetworkCalls() =
        runTest {
            var requestCount = 0
            val engine =
                MockEngine {
                    requestCount++
                    respond("", HttpStatusCode.OK)
                }
            val store = FakeCredentialStore(stored = null)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = null)
            val repository = createRepository(engine, store, transferStore, backupRepo(hasData = true))

            val state = repository.checkSecretRestore()

            assertThat(state).isEqualTo(CloudRestoreState.LocalOnly)
            assertThat(repository.currentAccount.value).isNull()
            assertThat(store.saveCalls).isEqualTo(0)
            assertThat(requestCount).isEqualTo(0)
        }

    @Test
    fun givenBlockStoreCredentialAndExistingDb_whenCheckingRestore_thenHydratesToActive() =
        runTest {
            var requestCount = 0
            val engine =
                MockEngine {
                    requestCount++
                    respond("", HttpStatusCode.OK)
                }
            val store = FakeCredentialStore(stored = null)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = initialCredential)
            val repository = createRepository(engine, store, transferStore, backupRepo(hasData = true))

            val state = repository.checkSecretRestore()

            assertThat(state).isEqualTo(CloudRestoreState.Active)
            assertThat(store.stored).isEqualTo(initialCredential)
            assertThat(repository.currentAccount.value).isEqualTo(initialCredential.toAccount())
            assertThat(requestCount).isEqualTo(0)
        }

    @Test
    fun givenNoCredentialAndEmptyDb_whenCheckingRestore_thenRemainsPureLocalOnlyWithZeroNetworkCalls() =
        runTest {
            var requestCount = 0
            val engine =
                MockEngine {
                    requestCount++
                    respond("", HttpStatusCode.OK)
                }
            val store = FakeCredentialStore(stored = null)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = null)
            val repository = createRepository(engine, store, transferStore, backupRepo(hasData = false))

            val state = repository.checkSecretRestore()

            assertThat(state).isEqualTo(CloudRestoreState.LocalOnly)
            assertThat(repository.currentAccount.value).isNull()
            assertThat(requestCount).isEqualTo(0)
        }

    @Test
    fun givenNewerLocalTokenAndStaleBlockStoreCopy_whenCheckingRestore_thenPreservesLocalAndMirrorsUp() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.OK) }
            val newerLocal =
                initialCredential.copy(
                    accessToken = "new-access",
                    refreshToken = "r-2",
                    expiresAt = newerExpiry,
                )
            val store = FakeCredentialStore(stored = newerLocal)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = initialCredential)
            val repository = createRepository(engine, store, transferStore, backupRepo(hasData = true))

            val state = repository.checkSecretRestore()

            assertThat(state).isEqualTo(CloudRestoreState.Active)
            assertThat(store.stored).isEqualTo(newerLocal)
            assertThat(store.saveCalls).isEqualTo(0)
            assertThat(transferStore.storedCredential).isEqualTo(newerLocal)
            assertThat(transferStore.saveCredentialCalls).isEqualTo(1)
        }

    @Test
    fun givenLocalCredentialAndMissingBlockStoreCopy_whenE2eeAvailable_thenMirrorsLocalUp() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.OK) }
            val store = FakeCredentialStore(stored = initialCredential)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = null)
            val repository = createRepository(engine, store, transferStore, backupRepo(hasData = true))

            val state = repository.checkSecretRestore()

            assertThat(state).isEqualTo(CloudRestoreState.Active)
            assertThat(transferStore.storedCredential).isEqualTo(initialCredential)
        }

    @Test
    fun givenLocalCredentialAndNewerBlockStoreCopy_whenCheckingRestore_thenDoesNotOverwriteLocal() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.OK) }
            val newerRemote = initialCredential.copy(accessToken = "remote-access", expiresAt = newerExpiry)
            val store = FakeCredentialStore(stored = initialCredential)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = newerRemote)
            val repository = createRepository(engine, store, transferStore, backupRepo(hasData = true))

            val state = repository.checkSecretRestore()

            assertThat(state).isEqualTo(CloudRestoreState.Active)
            assertThat(store.stored).isEqualTo(initialCredential)
            assertThat(store.saveCalls).isEqualTo(0)
            assertThat(transferStore.saveCredentialCalls).isEqualTo(0)
        }

    @Test
    fun givenBlockStoreUnavailable_whenCheckingRestore_thenDegradesGracefullyWithoutReading() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.OK) }
            val transferStore = FakeCloudSecretTransferStore(status = TransferProtectionStatus.UNAVAILABLE)
            val noLocalRepo = createRepository(engine, FakeCredentialStore(null), transferStore)
            val withLocalRepo = createRepository(engine, FakeCredentialStore(initialCredential), transferStore)

            assertThat(noLocalRepo.checkSecretRestore()).isEqualTo(CloudRestoreState.LocalOnly)
            assertThat(withLocalRepo.checkSecretRestore()).isEqualTo(CloudRestoreState.Active)
            assertThat(transferStore.readCredentialCalls).isEqualTo(0)
        }

    @Test
    fun givenLocalStoreSaveFailsDuringHydration_whenCheckingRestore_thenStaysLocalOnlyWithoutCrashing() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.OK) }
            val store =
                FakeCredentialStore(stored = null).apply {
                    failSaveWith = IllegalStateException("Keystore failed")
                }
            val transferStore = FakeCloudSecretTransferStore(storedCredential = initialCredential)
            val repository = createRepository(engine, store, transferStore, backupRepo(hasData = false))

            val state = repository.checkSecretRestore()

            assertThat(state).isEqualTo(CloudRestoreState.LocalOnly)
            assertThat(repository.currentAccount.value).isNull()
        }
}
