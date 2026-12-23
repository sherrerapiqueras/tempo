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
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Test
import kotlin.time.Instant

class CloudAccountLifecycleRepositoryTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
    private val enabledFlags = FeatureFlags.of(FeatureFlag.CLOUD_ACCOUNT to true, FeatureFlag.DRIVE_BACKUP to true)
    private val initialCredential =
        CloudCredential(
            accountId = "acc-1",
            deviceId = "dev-1",
            accessToken = "stale-access",
            refreshToken = "refresh-1",
            expiresAt = Instant.parse("2026-12-22T21:00:00Z"),
        )

    private class FakeStore(
        var stored: CloudCredential? = null,
        var storedLabel: String? = null,
    ) : CloudCredentialStore {
        var clearCalls = 0

        override fun read(): CloudCredential? = stored

        override fun save(credential: CloudCredential) {
            stored = credential
        }

        override fun save(
            credential: CloudCredential,
            displayLabel: String?,
        ) {
            stored = credential
            storedLabel = displayLabel
        }

        override fun readDisplayLabel(): String? = storedLabel

        override fun saveDisplayLabel(displayLabel: String?) {
            storedLabel = displayLabel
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

    private fun createRepository(
        engine: MockEngine,
        store: FakeStore = FakeStore(),
        transferStore: FakeCloudSecretTransferStore = FakeCloudSecretTransferStore(),
        backupRepository: BackupRepository = backupRepo(hasData = false),
    ) = CloudAccountRepositoryImpl(
        apiClient =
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
            ),
        credentialStore = store,
        secretTransferStore = transferStore,
        hasLocalData = HasLocalDataUseCase(backupRepository),
        featureFlags = enabledFlags,
        pendingDeletePrefsProvider = { InMemorySharedPreferences() },
    )

    @Test
    fun givenNoStoredCredentials_whenExportOrDeleteCalled_thenReturnsNotSignedInWithoutNetwork() =
        runTest {
            var requestCount = 0
            val engine =
                MockEngine {
                    requestCount++
                    respond("", HttpStatusCode.OK)
                }
            val repository = createRepository(engine)

            assertThat(repository.exportAccountData()).isEqualTo(CloudResult.Failure(CloudError.NotSignedIn))
            assertThat(repository.deleteAccount()).isEqualTo(CloudResult.Failure(CloudError.NotSignedIn))
            assertThat(requestCount).isEqualTo(0)
        }

    @Test
    fun givenExpiredAccessToken_whenExportAccountData_thenRefreshesAndReturnsRawJson() =
        runTest {
            val expectedJson = """{"exportVersion":1,"backup":{"schemaVersion":2,"extra":true}}"""
            val engine =
                MockEngine { request ->
                    when {
                        request.url.encodedPath == CloudAccountApiClient.REFRESH_PATH -> {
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
                            respond(
                                content = """{"code":"UNAUTHORIZED","retryable":false}""",
                                status = HttpStatusCode.Unauthorized,
                                headers = jsonHeaders,
                            )
                        }

                        else -> {
                            respond(expectedJson, HttpStatusCode.OK, jsonHeaders)
                        }
                    }
                }
            val store = FakeStore(stored = initialCredential)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = initialCredential)
            val repository = createRepository(engine, store, transferStore)

            val result = repository.exportAccountData()

            assertThat(result).isEqualTo(CloudResult.Success(expectedJson))
            assertThat(store.stored?.accessToken).isEqualTo("fresh-access")
        }

    @Test
    fun givenDeleteReturns204_whenDeletingAccount_thenClearsCloudCredentialsAndLeavesDrivePassphraseUntouched() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.NoContent) }
            val store = FakeStore(stored = initialCredential, storedLabel = "Sergio")
            val transferStore =
                FakeCloudSecretTransferStore(
                    storedCredential = initialCredential,
                    storedPassphrase = "my-drive-passphrase",
                )
            val backupRepository = backupRepo(hasData = true)
            val repository = createRepository(engine, store, transferStore, backupRepository)

            val result = repository.deleteAccount()

            assertThat(result).isEqualTo(CloudResult.Success(Unit))
            assertThat(store.stored).isNull()
            assertThat(store.storedLabel).isNull()
            assertThat(store.clearCalls).isEqualTo(1)
            assertThat(transferStore.storedCredential).isNull()
            assertThat(transferStore.deleteCredentialCalls).isEqualTo(1)
            assertThat(transferStore.storedPassphrase).isEqualTo("my-drive-passphrase")
            assertThat(transferStore.deletePassphraseCalls).isEqualTo(0)
            assertThat(repository.currentAccount.value).isNull()
            assertThat(repository.restoreState.value).isEqualTo(CloudRestoreState.LocalOnly)
            coVerify(exactly = 0) { backupRepository.hasUserData() }
        }

    @Test
    fun givenTransientFailure_whenDeletingAccount_thenPreservesLocalAndBlockStoreCredentials() =
        runTest {
            val failureCases =
                listOf(
                    Triple(
                        HttpStatusCode.TooManyRequests,
                        """{"code":"RATE_LIMITED","retryable":true}""",
                        CloudError.RateLimited(retryAfterSeconds = null),
                    ),
                    Triple(
                        HttpStatusCode.InternalServerError,
                        """{"code":"INTERNAL_ERROR","retryable":true}""",
                        CloudError.ServerError(statusCode = 500, code = "INTERNAL_ERROR"),
                    ),
                )
            failureCases.forEach { (status, body, expected) ->
                val engine = MockEngine { respond(body, status, jsonHeaders) }
                val store = FakeStore(stored = initialCredential)
                val transferStore =
                    FakeCloudSecretTransferStore(
                        storedCredential = initialCredential,
                        storedPassphrase = "my-drive-passphrase",
                    )
                val repository = createRepository(engine, store, transferStore)

                val result = repository.deleteAccount()

                assertThat(result).isEqualTo(CloudResult.Failure(expected))
                assertThat(store.stored).isEqualTo(initialCredential)
                assertThat(store.clearCalls).isEqualTo(0)
                assertThat(transferStore.storedCredential).isEqualTo(initialCredential)
                assertThat(transferStore.deleteCredentialCalls).isEqualTo(0)
                assertThat(transferStore.storedPassphrase).isEqualTo("my-drive-passphrase")
                assertThat(repository.currentAccount.value).isEqualTo(initialCredential.toAccount())
            }
        }

    @Test
    fun givenDeleteAndRefreshReturn401_whenDeletingAccount_thenClearsDeadCredentialsAndReturnsSessionRevoked() =
        runTest {
            val engine =
                MockEngine {
                    respond(
                        content = """{"code":"UNAUTHORIZED","retryable":false}""",
                        status = HttpStatusCode.Unauthorized,
                        headers = jsonHeaders,
                    )
                }
            val store = FakeStore(stored = initialCredential)
            val transferStore =
                FakeCloudSecretTransferStore(
                    storedCredential = initialCredential,
                    storedPassphrase = "my-drive-passphrase",
                )
            val repository = createRepository(engine, store, transferStore)

            val result = repository.deleteAccount()

            assertThat(result).isEqualTo(CloudResult.Failure(CloudError.SessionRevoked))
            assertThat(store.stored).isNull()
            assertThat(transferStore.storedCredential).isNull()
            assertThat(transferStore.storedPassphrase).isEqualTo("my-drive-passphrase")
            assertThat(transferStore.deletePassphraseCalls).isEqualTo(0)
            assertThat(repository.currentAccount.value).isNull()
            assertThat(repository.restoreState.value).isEqualTo(CloudRestoreState.LocalOnly)
        }

    @Test
    fun givenDeleteReturns401AndRefreshReturns429_whenDeletingAccount_thenPreservesCredentialsForRetry() =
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
            val store = FakeStore(stored = initialCredential)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = initialCredential)
            val repository = createRepository(engine, store, transferStore)

            val result = repository.deleteAccount()

            assertThat(result).isEqualTo(CloudResult.Failure(CloudError.RateLimited(retryAfterSeconds = null)))
            assertThat(store.stored).isEqualTo(initialCredential)
            assertThat(transferStore.storedCredential).isEqualTo(initialCredential)
            assertThat(store.clearCalls).isEqualTo(0)
            assertThat(transferStore.deleteCredentialCalls).isEqualTo(0)
        }

    @Test
    fun givenAccountSwitchedDuringDeleteAccount_whenDeleteReturns204_thenDoesNotClearAccount2() =
        runTest {
            val account2 =
                CloudCredential(
                    accountId = "acc-2",
                    deviceId = "dev-2",
                    accessToken = "acc2-access",
                    refreshToken = "acc2-refresh",
                    expiresAt = Instant.parse("2026-12-22T22:00:00Z"),
                )
            val store = FakeStore(stored = initialCredential)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = account2)
            val engine =
                MockEngine {
                    store.stored = account2
                    respond("", HttpStatusCode.NoContent)
                }
            val repository = createRepository(engine, store, transferStore)

            val result = repository.deleteAccount()

            assertThat(result).isEqualTo(CloudResult.Success(Unit))
            assertThat(store.stored).isEqualTo(account2)
            assertThat(store.clearCalls).isEqualTo(0)
            assertThat(transferStore.storedCredential).isEqualTo(account2)
            assertThat(transferStore.deleteCredentialCalls).isEqualTo(0)
        }
}
