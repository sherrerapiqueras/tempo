package com.mandrecode.tempo.features.cloud.data.repository

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import com.mandrecode.tempo.features.backup.domain.usecase.HasLocalDataUseCase
import com.mandrecode.tempo.features.cloud.data.remote.CloudAccountApiClient
import com.mandrecode.tempo.features.cloud.domain.model.CloudActivitySnapshot
import com.mandrecode.tempo.features.cloud.domain.model.CloudCredential
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.CloudLogLevel
import com.mandrecode.tempo.features.cloud.domain.model.CloudNetworkActivityEntry
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.model.IdentityProvider
import com.mandrecode.tempo.features.cloud.domain.repository.CloudActivityLogStore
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
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Before
import org.junit.Test
import kotlin.time.Clock
import kotlin.time.Instant

class CloudAccountMetadataCacheRepositoryTest {
    private val t1 = Instant.parse("2026-12-30T10:00:00Z")
    private val fixedClock =
        object : Clock {
            override fun now(): Instant = t1
        }
    private val credential =
        CloudCredential(
            accountId = "acc-1",
            deviceId = "dev-1",
            accessToken = "access-1",
            refreshToken = "refresh-1",
            expiresAt = Instant.parse("2027-01-01T00:00:00Z"),
        )
    private val dev1 = CloudDevice(id = "dev-1", createdAt = t1, lastSeenAt = t1, isCurrent = true)
    private val dev2 = CloudDevice(id = "dev-2", createdAt = t1, lastSeenAt = t1, isCurrent = false)

    private lateinit var credentialStore: FakeCredentialStore
    private lateinit var metadataStore: InMemoryCloudAccountMetadataStore
    private lateinit var hasLocalData: HasLocalDataUseCase

    @Before
    fun setup() {
        credentialStore = FakeCredentialStore(stored = credential)
        metadataStore = InMemoryCloudAccountMetadataStore()
        hasLocalData = mockk { coEvery { this@mockk.invoke() } returns true }
    }

    private fun createRepo(
        mockEngine: MockEngine,
        activityLogStore: CloudActivityLogStore = NoOpCloudActivityLogStore(),
    ): CloudAccountRepositoryImpl {
        val client =
            HttpClient(mockEngine) {
                expectSuccess = false
                install(ContentNegotiation) {
                    json(Json { ignoreUnknownKeys = true })
                }
            }
        return CloudAccountRepositoryImpl(
            apiClient = CloudAccountApiClient(client, "https://api.example.com"),
            credentialStore = credentialStore,
            secretTransferStore = FakeCloudSecretTransferStore(),
            hasLocalData = hasLocalData,
            featureFlags = FeatureFlags.of(FeatureFlag.CLOUD_ACCOUNT to true),
            pendingDeletePrefsProvider = { InMemorySharedPreferences() },
            metadataStore = metadataStore,
            activityLogStore = activityLogStore,
            clock = fixedClock,
        )
    }

    @Test
    fun givenCachedMetadataOnStartup_whenRepoCreated_thenHydratesImmediatelyWithoutNetwork() {
        metadataStore.saveDevices("acc-1", listOf(dev1), t1)
        metadataStore.saveLinkedProviders("acc-1", listOf(IdentityProvider.GOOGLE), t1)

        val repo = createRepo(MockEngine { error("No network call expected") })

        val cached = repo.cachedMetadata.value
        assertThat(cached?.devices).containsExactly(dev1)
        assertThat(cached?.linkedProviders).containsExactly(IdentityProvider.GOOGLE)
    }

    @Test
    fun givenSummaryAndDevicesResponses_whenFetched_thenPersistsAndPrunesOnRevoke() =
        runTest {
            val engine =
                MockEngine { request ->
                    when {
                        request.url.encodedPath == "/v1/account" -> {
                            respond(
                                content =
                                    """{"accountId":"acc-1","createdAt":"2026-12-30T10:00:00Z",""" +
                                        """"linkedProviders":["GOOGLE"],"deviceCount":2}""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }

                        request.url.encodedPath == "/v1/account/devices" -> {
                            respond(
                                content =
                                    """{"devices":[""" +
                                        """{"id":"dev-1","createdAt":"2026-12-30T10:00:00Z",""" +
                                        """"lastSeenAt":"2026-12-30T10:00:00Z","isCurrent":true},""" +
                                        """{"id":"dev-2","createdAt":"2026-12-30T10:00:00Z",""" +
                                        """"lastSeenAt":"2026-12-30T10:00:00Z","isCurrent":false}""" +
                                        """]}""",
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                            )
                        }

                        request.url.encodedPath == "/v1/account/devices/dev-2" -> {
                            respond(content = "", status = HttpStatusCode.NoContent)
                        }

                        else -> {
                            error("Unexpected request: ${request.url}")
                        }
                    }
                }
            val repo = createRepo(engine)

            assertThat(repo.getAccountSummary()).isInstanceOf(CloudResult.Success::class.java)
            assertThat(repo.listDevices()).isInstanceOf(CloudResult.Success::class.java)
            assertThat(repo.cachedMetadata.value?.linkedProviders).containsExactly(IdentityProvider.GOOGLE)
            assertThat(repo.cachedMetadata.value?.devices).containsExactly(dev1, dev2).inOrder()

            assertThat(repo.revokeDevice("dev-2")).isInstanceOf(CloudResult.Success::class.java)
            assertThat(repo.cachedMetadata.value?.devices).containsExactly(dev1)
        }

    @Test
    fun givenCachedMetadata_whenCleared_thenWipesStoreAndStateFlow() =
        runTest {
            metadataStore.saveDevices("acc-1", listOf(dev1), t1)
            metadataStore.saveLinkedProviders("acc-1", listOf(IdentityProvider.GOOGLE), t1)
            val repo = createRepo(MockEngine { error("No network call expected") })

            repo.clearCloudAccount()

            assertThat(repo.cachedMetadata.value).isNull()
            assertThat(metadataStore.read("acc-1")).isNull()
        }

    @Test
    fun givenCachedMetadataForAccountOne_whenSignedInToAccountTwo_thenWipesAccountOneMetadata() =
        runTest {
            metadataStore.saveDevices("acc-1", listOf(dev1), t1)
            metadataStore.saveLinkedProviders("acc-1", listOf(IdentityProvider.GOOGLE), t1)
            val engine =
                MockEngine { request ->
                    if (request.url.encodedPath == "/v1/auth/sign-in") {
                        respond(
                            content =
                                """{"accountId":"acc-2","deviceId":"dev-9",""" +
                                    """"accessToken":"access-2","refreshToken":"refresh-2",""" +
                                    """"tokenType":"Bearer","expiresAt":"2027-01-01T00:00:00Z"}""",
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    } else {
                        error("Unexpected request: ${request.url}")
                    }
                }
            val repo = createRepo(engine)
            assertThat(repo.cachedMetadata.value?.devices).containsExactly(dev1)

            val result = repo.signInWithGoogle(idToken = "id-token", displayLabel = "Test", nonce = null)

            assertThat(result).isInstanceOf(CloudResult.Success::class.java)
            assertThat(metadataStore.read("acc-1")).isNull()
            assertThat(repo.cachedMetadata.value?.accountId).isEqualTo("acc-2")
            assertThat(repo.cachedMetadata.value?.devices).isEmpty()
        }

    @Test
    fun givenLocalOnlyMode_whenCheckSecretRestoreRuns_thenDoesNotClearActivityLog() =
        runTest {
            credentialStore = FakeCredentialStore(stored = null)
            val activityLog = CountingActivityLogStore()
            val repo = createRepo(MockEngine { error("No network call expected") }, activityLog)

            repo.checkSecretRestore()

            assertThat(activityLog.clearCount).isEqualTo(0)
        }

    @Test
    fun givenSignedInOrLocalAccount_whenClearCloudAccountCalled_thenClearsActivityLog() =
        runTest {
            credentialStore = FakeCredentialStore(stored = null)
            val activityLog = CountingActivityLogStore()
            val repo = createRepo(MockEngine { error("No network call expected") }, activityLog)

            repo.clearCloudAccount()

            assertThat(activityLog.clearCount).isEqualTo(1)
        }

    @Test
    fun givenAccountOneLogs_whenSignedInToAccountTwo_thenClearsActivityLog() =
        runTest {
            val activityLog = CountingActivityLogStore()
            val engine =
                MockEngine { request ->
                    if (request.url.encodedPath == "/v1/auth/sign-in") {
                        respond(
                            content =
                                """{"accountId":"acc-2","deviceId":"dev-9",""" +
                                    """"accessToken":"access-2","refreshToken":"refresh-2",""" +
                                    """"tokenType":"Bearer","expiresAt":"2027-01-01T00:00:00Z"}""",
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    } else {
                        error("Unexpected request: ${request.url}")
                    }
                }
            val repo = createRepo(engine, activityLog)

            val result = repo.signInWithGoogle(idToken = "id-token", displayLabel = "Test", nonce = null)

            assertThat(result).isInstanceOf(CloudResult.Success::class.java)
            assertThat(activityLog.clearCount).isEqualTo(1)
        }
}

private class CountingActivityLogStore : CloudActivityLogStore {
    var clearCount: Int = 0
        private set

    private val _activity = MutableStateFlow(CloudActivitySnapshot())
    override val activity: StateFlow<CloudActivitySnapshot> = _activity

    override fun recordNetworkActivity(entry: CloudNetworkActivityEntry) = Unit

    override fun recordAppLog(
        level: CloudLogLevel,
        tag: String,
        message: String,
    ) = Unit

    override fun clear() {
        clearCount++
    }
}
