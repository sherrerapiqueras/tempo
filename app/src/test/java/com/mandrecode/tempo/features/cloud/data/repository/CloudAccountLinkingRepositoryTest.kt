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
import com.mandrecode.tempo.features.cloud.domain.model.IdentityProvider
import com.mandrecode.tempo.features.cloud.domain.model.LinkOutcome
import com.mandrecode.tempo.features.cloud.domain.repository.CloudCredentialStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Test
import kotlin.time.Instant

class CloudAccountLinkingRepositoryTest {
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
        var saveCalls = 0
        var clearCalls = 0

        override fun read(): CloudCredential? = stored

        override fun save(credential: CloudCredential) {
            saveCalls++
            if (stored?.accountId != credential.accountId) storedLabel = null
            stored = credential
        }

        override fun save(
            credential: CloudCredential,
            displayLabel: String?,
        ) {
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

    private fun createRepository(
        engine: MockEngine,
        store: FakeStore = FakeStore(),
        transferStore: FakeCloudSecretTransferStore = FakeCloudSecretTransferStore(),
    ): CloudAccountRepositoryImpl {
        val backupRepository: BackupRepository = mockk { coEvery { hasUserData() } returns false }
        val apiClient =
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
        return CloudAccountRepositoryImpl(
            apiClient = apiClient,
            credentialStore = store,
            secretTransferStore = transferStore,
            hasLocalData = HasLocalDataUseCase(backupRepository),
            featureFlags = enabledFlags,
            pendingDeletePrefsProvider = { InMemorySharedPreferences() },
        )
    }

    @Test
    fun givenLinkedOutcome_whenLinkingGoogle_thenCachesDisplayLabelLocallyWithoutBlockStoreWrite() =
        runTest {
            val engine =
                MockEngine {
                    respond(
                        content = """{"outcome":"LINKED","accountId":"acc-1","linkedProviders":["google"]}""",
                        status = HttpStatusCode.OK,
                        headers = jsonHeaders,
                    )
                }
            val store = FakeStore(stored = initialCredential)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = initialCredential)
            val repository = createRepository(engine, store, transferStore)

            val result = repository.linkGoogleAccount(idToken = "google-id-token", displayLabel = "Sergio")

            assertThat((result as CloudResult.Success).data.outcome).isEqualTo(LinkOutcome.LINKED)
            assertThat(store.storedLabel).isEqualTo("Sergio")
            assertThat(repository.currentAccount.value?.localDisplayLabel).isEqualTo("Sergio")
            assertThat(transferStore.saveCredentialCalls).isEqualTo(0)
        }

    @Test
    fun givenSwitchedOrMergedOutcome_whenLinkingGoogle_thenUpdatesKeystoreAndMirrorsOnlyCredentialToBlockStore() =
        runTest {
            listOf("SWITCHED" to LinkOutcome.SWITCHED, "MERGED" to LinkOutcome.MERGED).forEach { (wire, expected) ->
                val engine =
                    MockEngine {
                        respond(
                            content =
                                """
                                {
                                  "outcome": "$wire",
                                  "accountId": "acc-target",
                                  "linkedProviders": ["google"],
                                  "deviceId": "dev-1",
                                  "accessToken": "access-target",
                                  "refreshToken": "refresh-target",
                                  "tokenType": "Bearer",
                                  "expiresAt": "2026-12-22T22:00:00Z"
                                }
                                """.trimIndent(),
                            status = HttpStatusCode.OK,
                            headers = jsonHeaders,
                        )
                    }
                val store = FakeStore(stored = initialCredential)
                val transferStore = FakeCloudSecretTransferStore(storedCredential = initialCredential)
                val repository = createRepository(engine, store, transferStore)

                val result =
                    repository.linkGoogleAccount(
                        idToken = "google-id-token",
                        displayLabel = "Sergio",
                        confirmMerge = expected == LinkOutcome.MERGED,
                    )

                assertThat((result as CloudResult.Success).data.outcome).isEqualTo(expected)
                assertThat(store.stored?.accountId).isEqualTo("acc-target")
                assertThat(store.storedLabel).isEqualTo("Sergio")
                assertThat(transferStore.storedCredential?.accountId).isEqualTo("acc-target")
                assertThat(transferStore.saveCredentialCalls).isEqualTo(1)
                assertThat(repository.currentAccount.value?.localDisplayLabel).isEqualTo("Sergio")
            }
        }

    @Test
    fun givenMergeRequired409_whenLinkingGoogle_thenLeavesLocalAndBlockStoreUntouched() =
        runTest {
            val engine =
                MockEngine {
                    respond(
                        content = """{"code":"ACCOUNT_MERGE_REQUIRED","retryable":false}""",
                        status = HttpStatusCode.Conflict,
                        headers = jsonHeaders,
                    )
                }
            val store = FakeStore(stored = initialCredential)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = initialCredential)
            val repository = createRepository(engine, store, transferStore)

            val result = repository.linkGoogleAccount(idToken = "google-id-token", displayLabel = "Sergio")

            assertThat((result as CloudResult.Success).data.outcome).isEqualTo(LinkOutcome.MERGE_REQUIRED)
            assertThat(store.stored).isEqualTo(initialCredential)
            assertThat(store.storedLabel).isNull()
            assertThat(store.saveCalls).isEqualTo(0)
            assertThat(transferStore.saveCredentialCalls).isEqualTo(0)
        }

    @Test
    fun givenValidSessionAndInvalidGoogleToken_whenLinkingGoogle_thenReturnsSignInFailedWithoutClearing() =
        runTest {
            val engine =
                MockEngine { request ->
                    if (request.url.encodedPath == CloudAccountApiClient.REFRESH_PATH) {
                        respond(
                            content =
                                """
                                {
                                  "accountId": "acc-1",
                                  "deviceId": "dev-1",
                                  "accessToken": "fresh-access",
                                  "refreshToken": "refresh-2",
                                  "tokenType": "Bearer",
                                  "expiresAt": "2026-12-22T22:00:00Z"
                                }
                                """.trimIndent(),
                            status = HttpStatusCode.OK,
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
            val repository = createRepository(engine, store)

            val result = repository.linkGoogleAccount(idToken = "bad-google-token")

            assertThat(result).isEqualTo(CloudResult.Failure(CloudError.SignInFailed))
            assertThat(store.stored).isNotNull()
            assertThat(store.clearCalls).isEqualTo(0)
        }

    @Test
    fun givenFreshDevice_whenSignInWithGoogleSucceeds_thenStoresCredentialLabelAndMirrorsToBlockStore() =
        runTest {
            val engine =
                MockEngine {
                    respond(
                        content =
                            """
                            {
                              "accountId": "acc-recovered",
                              "deviceId": "dev-fresh",
                              "accessToken": "access-fresh",
                              "refreshToken": "refresh-fresh",
                              "tokenType": "Bearer",
                              "expiresAt": "2026-12-22T22:00:00Z"
                            }
                            """.trimIndent(),
                        status = HttpStatusCode.OK,
                        headers = jsonHeaders,
                    )
                }
            val store = FakeStore()
            val transferStore = FakeCloudSecretTransferStore()
            val repository = createRepository(engine, store, transferStore)

            val result = repository.signInWithGoogle(idToken = "google-id-token", displayLabel = "Sergio")

            val account = (result as CloudResult.Success).data
            assertThat(account.accountId).isEqualTo("acc-recovered")
            assertThat(account.localDisplayLabel).isEqualTo("Sergio")
            assertThat(store.stored?.deviceId).isEqualTo("dev-fresh")
            assertThat(store.storedLabel).isEqualTo("Sergio")
            assertThat(transferStore.storedCredential?.accountId).isEqualTo("acc-recovered")
            assertThat(repository.restoreState.value).isEqualTo(CloudRestoreState.Active)
        }

    @Test
    fun givenUnlinkedGoogleIdentity_whenSignInWithGoogle_thenReturnsAccountNotFoundWithoutMutatingState() =
        runTest {
            val engine =
                MockEngine {
                    respond(
                        content = """{"code":"NOT_FOUND","retryable":false}""",
                        status = HttpStatusCode.NotFound,
                        headers = jsonHeaders,
                    )
                }
            val store = FakeStore()
            val transferStore = FakeCloudSecretTransferStore()
            val repository = createRepository(engine, store, transferStore)

            val result = repository.signInWithGoogle(idToken = "google-id-token", displayLabel = "Sergio")

            assertThat(result).isEqualTo(CloudResult.Failure(CloudError.AccountNotFound))
            assertThat(store.stored).isNull()
            assertThat(store.storedLabel).isNull()
            assertThat(transferStore.saveCredentialCalls).isEqualTo(0)
        }

    @Test
    fun givenExistingAccount_whenGetAccountSummary_thenReturnsLinkedProviders() =
        runTest {
            val engine =
                MockEngine {
                    respond(
                        content =
                            """
                            {
                              "accountId": "acc-1",
                              "createdAt": "2026-12-20T10:00:00Z",
                              "linkedProviders": ["google"],
                              "deviceCount": 2
                            }
                            """.trimIndent(),
                        status = HttpStatusCode.OK,
                        headers = jsonHeaders,
                    )
                }
            val repository = createRepository(engine, FakeStore(stored = initialCredential))

            val result = repository.getAccountSummary()

            val summary = (result as CloudResult.Success).data
            assertThat(summary.linkedProviders).containsExactly(IdentityProvider.GOOGLE)
            assertThat(summary.deviceCount).isEqualTo(2)
        }

    @Test
    fun givenAlreadyLinkedWithBlankLabelAndNetworkFailure_whenLinking_thenPreservesExistingLabel() =
        runTest {
            val engine =
                MockEngine {
                    respond(
                        content = """{"outcome":"ALREADY_LINKED","accountId":"acc-1","linkedProviders":["google"]}""",
                        status = HttpStatusCode.OK,
                        headers = jsonHeaders,
                    )
                }
            val store = FakeStore(stored = initialCredential, storedLabel = "Existing")
            val repository = createRepository(engine, store)

            val result = repository.linkGoogleAccount(idToken = "tok", displayLabel = "   ")

            assertThat((result as CloudResult.Success).data.outcome).isEqualTo(LinkOutcome.ALREADY_LINKED)
            assertThat(store.storedLabel).isEqualTo("Existing")

            val errEngine =
                MockEngine {
                    respond("""{"code":"SERVICE_UNAVAILABLE"}""", HttpStatusCode.ServiceUnavailable, jsonHeaders)
                }
            val errRepo = createRepository(errEngine, store)
            assertThat(errRepo.linkGoogleAccount(idToken = "tok"))
                .isEqualTo(CloudResult.Failure(CloudError.ProviderUnavailable))
        }

    @Test
    fun givenRawNonce_whenLinkingAndSigningIn_thenForwardsNonceInRequestBodies() =
        runTest {
            val capturedBodies = mutableListOf<String>()
            val engine =
                MockEngine { request ->
                    capturedBodies += request.body.toByteArray().decodeToString()
                    val body =
                        if (request.url.encodedPath == CloudAccountApiClient.ACCOUNT_LINK_PATH) {
                            """{"outcome":"LINKED","accountId":"acc-1","linkedProviders":["google"]}"""
                        } else {
                            """
                            {
                              "accountId": "acc-recovered",
                              "deviceId": "dev-fresh",
                              "accessToken": "access-fresh",
                              "refreshToken": "refresh-fresh",
                              "tokenType": "Bearer",
                              "expiresAt": "2026-12-22T22:00:00Z"
                            }
                            """.trimIndent()
                        }
                    respond(content = body, status = HttpStatusCode.OK, headers = jsonHeaders)
                }
            val repository = createRepository(engine, FakeStore(stored = initialCredential))

            repository.linkGoogleAccount(idToken = "tok-link", nonce = "link-raw-nonce")
            repository.signInWithGoogle(idToken = "tok-signin", nonce = "signin-raw-nonce")

            assertThat(capturedBodies[0]).contains(""""nonce":"link-raw-nonce"""")
            assertThat(capturedBodies[1]).contains(""""nonce":"signin-raw-nonce"""")
        }

    @Test
    fun givenAccountSwitchDuringInFlightLink_whenLinkReturns_thenDoesNotOverwriteNewAccount() =
        runTest {
            val account2 =
                CloudCredential(
                    accountId = "acc-2",
                    deviceId = "dev-2",
                    accessToken = "access-2",
                    refreshToken = "refresh-2",
                    expiresAt = Instant.parse("2026-12-23T00:00:00Z"),
                )
            val store = FakeStore(stored = initialCredential)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = initialCredential)
            val linkedEngine =
                MockEngine {
                    // Simulate concurrent account switch while POST /v1/account/link is in flight.
                    store.stored = account2
                    store.storedLabel = "Account2"
                    respond(
                        content = """{"outcome":"LINKED","accountId":"acc-1","linkedProviders":["google"]}""",
                        status = HttpStatusCode.OK,
                        headers = jsonHeaders,
                    )
                }
            val linkedRepo = createRepository(linkedEngine, store, transferStore)

            val linkedResult = linkedRepo.linkGoogleAccount(idToken = "tok", displayLabel = "Account1")

            assertThat(linkedResult).isEqualTo(CloudResult.Failure(CloudError.SessionRevoked))
            assertThat(store.stored).isEqualTo(account2)
            assertThat(store.storedLabel).isEqualTo("Account2")

            // Repeat for SWITCHED outcome to verify Block Store and Keystore are untouched.
            val switchedEngine =
                MockEngine {
                    store.stored = account2
                    store.storedLabel = "Account2"
                    respond(
                        content =
                            """
                            {
                              "outcome": "SWITCHED",
                              "accountId": "acc-stale-target",
                              "linkedProviders": ["google"],
                              "deviceId": "dev-stale",
                              "accessToken": "access-stale",
                              "refreshToken": "refresh-stale",
                              "tokenType": "Bearer",
                              "expiresAt": "2026-12-22T22:00:00Z"
                            }
                            """.trimIndent(),
                        status = HttpStatusCode.OK,
                        headers = jsonHeaders,
                    )
                }
            store.stored = initialCredential
            store.storedLabel = null
            val switchedRepo = createRepository(switchedEngine, store, transferStore)

            val switchedResult = switchedRepo.linkGoogleAccount(idToken = "tok", displayLabel = "Account1")

            assertThat(switchedResult).isEqualTo(CloudResult.Failure(CloudError.SessionRevoked))
            assertThat(store.stored).isEqualTo(account2)
            assertThat(store.storedLabel).isEqualTo("Account2")
            assertThat(transferStore.saveCredentialCalls).isEqualTo(0)
        }

    @Test
    fun givenConcurrentClearAnd401DuringLink_whenLinkFails_thenReturnsSessionRevokedInsteadOfSignInFailed() =
        runTest {
            val store = FakeStore(stored = initialCredential)
            val engine =
                MockEngine {
                    store.clear()
                    respond(
                        content = """{"code":"UNAUTHORIZED","retryable":false}""",
                        status = HttpStatusCode.Unauthorized,
                        headers = jsonHeaders,
                    )
                }
            val repository = createRepository(engine, store)

            val result = repository.linkGoogleAccount(idToken = "tok")

            assertThat(result).isEqualTo(CloudResult.Failure(CloudError.SessionRevoked))
        }
}
