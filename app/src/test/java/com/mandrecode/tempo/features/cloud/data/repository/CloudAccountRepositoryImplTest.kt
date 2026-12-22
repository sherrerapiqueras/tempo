package com.mandrecode.tempo.features.cloud.data.repository

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import com.mandrecode.tempo.features.cloud.data.remote.CloudAccountApiClient
import com.mandrecode.tempo.features.cloud.domain.model.CloudCredential
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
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
    private val enabledFlags = FeatureFlags.of(FeatureFlag.CLOUD_ACCOUNT to true)
    private val disabledFlags = FeatureFlags.of(FeatureFlag.CLOUD_ACCOUNT to false)
    private val sampleExpiry = Instant.parse("2026-12-22T21:00:00Z")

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
    ) : CloudCredentialStore {
        var clearCalls = 0
        var saveCalls = 0

        override fun read(): CloudCredential? = stored

        override fun save(credential: CloudCredential) {
            saveCalls++
            stored = credential
        }

        override fun clear() {
            clearCalls++
            stored = null
        }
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

    @Test
    fun givenFlagDisabled_whenCallingRepository_thenReturnsDisabledWithZeroNetworkOrStorageAccess() =
        runTest {
            var requestCount = 0
            val engine =
                MockEngine {
                    requestCount++
                    respond("", HttpStatusCode.OK)
                }
            val store = FakeCredentialStore(stored = initialCredential)
            val repository = CloudAccountRepositoryImpl(apiClient(engine), store, disabledFlags)

            assertThat(repository.currentAccount.value).isNull()
            assertThat(repository.createAnonymousAccount()).isEqualTo(CloudResult.Failure(CloudError.Disabled))
            assertThat(repository.listDevices()).isEqualTo(CloudResult.Failure(CloudError.Disabled))
            assertThat(repository.revokeDevice("dev-2")).isEqualTo(CloudResult.Failure(CloudError.Disabled))
            assertThat(requestCount).isEqualTo(0)
            assertThat(store.saveCalls).isEqualTo(0)
            assertThat(store.clearCalls).isEqualTo(0)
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
            val store = FakeCredentialStore(stored = null)
            val repository = CloudAccountRepositoryImpl(apiClient(engine), store, enabledFlags)

            assertThat(repository.currentAccount.value).isNull()
            assertThat(repository.listDevices()).isEqualTo(CloudResult.Failure(CloudError.NotSignedIn))
            assertThat(repository.revokeDevice("dev-2")).isEqualTo(CloudResult.Failure(CloudError.NotSignedIn))
            assertThat(requestCount).isEqualTo(0)
        }

    @Test
    fun givenOptIn_whenCreateAnonymousAccountSucceeds_thenPersistsAndExposesAccount() =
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
            val repository = CloudAccountRepositoryImpl(apiClient(engine), store, enabledFlags)

            val result = repository.createAnonymousAccount()

            assertThat(result).isInstanceOf(CloudResult.Success::class.java)
            val account = (result as CloudResult.Success).data
            assertThat(account.accountId).isEqualTo("acc-new")
            assertThat(account.deviceId).isEqualTo("dev-new")
            assertThat(repository.currentAccount.value).isEqualTo(account)
            assertThat(store.stored?.accessToken).isEqualTo("access-new")
        }

    @Test
    fun givenConcurrent401Responses_whenListingDevices_thenPerformsExactlyOneRefresh() =
        runTest {
            val refreshCalls = AtomicInteger(0)
            val engine = concurrent401MockEngine(refreshCalls)
            val store = FakeCredentialStore(stored = initialCredential)
            val repository = CloudAccountRepositoryImpl(apiClient(engine), store, enabledFlags)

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
    fun givenRefreshReturns401_whenListingDevices_thenClearsStoredCredentials() =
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
            val repository = CloudAccountRepositoryImpl(apiClient(engine), store, enabledFlags)

            val result = repository.listDevices()

            assertThat(result).isEqualTo(CloudResult.Failure(CloudError.SessionRevoked))
            assertThat(store.stored).isNull()
            assertThat(store.clearCalls).isEqualTo(1)
            assertThat(repository.currentAccount.value).isNull()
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
            val repository = CloudAccountRepositoryImpl(apiClient(engine), store, enabledFlags)

            val result = repository.listDevices()

            assertThat(result).isEqualTo(CloudResult.Failure(CloudError.RateLimited(retryAfterSeconds = null)))
            assertThat(store.stored).isEqualTo(initialCredential)
            assertThat(store.clearCalls).isEqualTo(0)
        }

    @Test
    fun givenCurrentDeviceRevoked_whenRevokeDeviceSucceeds_thenClearsLocalCredentials() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.NoContent) }
            val store = FakeCredentialStore(stored = initialCredential)
            val repository = CloudAccountRepositoryImpl(apiClient(engine), store, enabledFlags)

            val result = repository.revokeDevice("dev-1")

            assertThat(result).isEqualTo(CloudResult.Success(Unit))
            assertThat(store.stored).isNull()
            assertThat(repository.currentAccount.value).isNull()
        }

    @Test
    fun givenOtherDeviceRevoked_whenRevokeDeviceSucceeds_thenKeepsLocalCredentials() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.NoContent) }
            val store = FakeCredentialStore(stored = initialCredential)
            val repository = CloudAccountRepositoryImpl(apiClient(engine), store, enabledFlags)

            val result = repository.revokeDevice("dev-2")

            assertThat(result).isEqualTo(CloudResult.Success(Unit))
            assertThat(store.stored).isEqualTo(initialCredential)
            assertThat(repository.currentAccount.value).isEqualTo(initialCredential.toAccount())
        }
}
