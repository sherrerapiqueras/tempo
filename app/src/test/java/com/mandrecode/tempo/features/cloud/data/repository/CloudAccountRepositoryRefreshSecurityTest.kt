package com.mandrecode.tempo.features.cloud.data.repository

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import com.mandrecode.tempo.features.cloud.data.remote.CloudAccountApiClient
import com.mandrecode.tempo.features.cloud.domain.model.CloudCredential
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Instant

/** Concurrency and cross-account isolation tests for token refresh (#290). */
class CloudAccountRepositoryRefreshSecurityTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
    private val enabledFlags = FeatureFlags.of(FeatureFlag.CLOUD_ACCOUNT to true, FeatureFlag.DRIVE_BACKUP to true)
    private val sampleExpiry = Instant.parse("2026-12-22T21:00:00Z")

    private val initialCredential =
        CloudCredential(
            accountId = "acc-1",
            deviceId = "dev-1",
            accessToken = "stale-access",
            refreshToken = "refresh-1",
            expiresAt = sampleExpiry,
        )

    private val account2 =
        CloudCredential(
            accountId = "acc-2",
            deviceId = "dev-2",
            accessToken = "acc2-access",
            refreshToken = "acc2-refresh",
            expiresAt = sampleExpiry,
        )

    @Test
    fun givenAccountSwitchedMidRefresh_whenRefreshReturns200_thenDoesNotOverwriteOrRetryAgainstAccount2() =
        runTest {
            val store = FakeCredentialStore(stored = initialCredential)
            val deviceRequestsWithAcc2 = AtomicInteger(0)
            val engine =
                MockEngine { request ->
                    when {
                        request.url.encodedPath == CloudAccountApiClient.REFRESH_PATH -> {
                            store.stored = account2
                            respond(
                                content = authJson("acc-1", "dev-1", "acc1-fresh", "acc1-refresh-2"),
                                status = HttpStatusCode.OK,
                                headers = jsonHeaders,
                            )
                        }

                        request.headers[HttpHeaders.Authorization] == "Bearer acc2-access" ||
                            request.headers[HttpHeaders.Authorization] == "Bearer acc1-fresh" -> {
                            deviceRequestsWithAcc2.incrementAndGet()
                            respond("""{"devices":[]}""", HttpStatusCode.OK, jsonHeaders)
                        }

                        else -> {
                            respond(
                                content = """{"code":"UNAUTHORIZED","retryable":false}""",
                                status = HttpStatusCode.Unauthorized,
                                headers = jsonHeaders,
                            )
                        }
                    }
                }
            val repository = testCloudAccountRepository(engine, store, flags = enabledFlags)

            val result = repository.listDevices()

            assertThat(result).isEqualTo(CloudResult.Failure(CloudError.SessionRevoked))
            assertThat(store.stored).isEqualTo(account2)
            assertThat(store.saveCalls).isEqualTo(0)
            assertThat(deviceRequestsWithAcc2.get()).isEqualTo(0)
        }

    @Test
    fun givenAccountSwitchedMidRefresh_whenRefreshReturns401_thenDoesNotClearAccount2() =
        runTest {
            val store = FakeCredentialStore(stored = initialCredential)
            val engine =
                MockEngine { request ->
                    if (request.url.encodedPath == CloudAccountApiClient.REFRESH_PATH) {
                        store.stored = account2
                    }
                    respond(
                        content = """{"code":"UNAUTHORIZED","retryable":false}""",
                        status = HttpStatusCode.Unauthorized,
                        headers = jsonHeaders,
                    )
                }
            val repository = testCloudAccountRepository(engine, store, flags = enabledFlags)

            val result = repository.listDevices()

            assertThat(result).isEqualTo(CloudResult.Failure(CloudError.SessionRevoked))
            assertThat(store.stored).isEqualTo(account2)
            assertThat(store.clearCalls).isEqualTo(0)
        }

    @Test
    fun givenAccountClearedMidRefresh_whenRefreshReturns200_thenDoesNotResurrectAccount1() =
        runTest {
            val store = FakeCredentialStore(stored = initialCredential)
            val engine =
                MockEngine { request ->
                    if (request.url.encodedPath == CloudAccountApiClient.REFRESH_PATH) {
                        store.stored = null
                        respond(
                            content = authJson("acc-1", "dev-1", "acc1-fresh", "acc1-refresh-2"),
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
            val repository = testCloudAccountRepository(engine, store, flags = enabledFlags)

            val result = repository.listDevices()

            assertThat(result).isEqualTo(CloudResult.Failure(CloudError.SessionRevoked))
            assertThat(store.stored).isNull()
            assertThat(store.saveCalls).isEqualTo(0)
        }

    @Test
    fun givenGenerationChangedMidRefresh_whenRefreshReturns200_thenIgnoresStaleOutcome() =
        runTest {
            val store = FakeCredentialStore(stored = initialCredential)
            lateinit var repository: CloudAccountRepositoryImpl
            val engine =
                MockEngine { request ->
                    if (request.url.encodedPath == CloudAccountApiClient.REFRESH_PATH) {
                        repository.credentialGeneration.incrementAndGet()
                        respond(
                            content = authJson("acc-1", "dev-1", "acc1-fresh", "acc1-refresh-2"),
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
            repository = testCloudAccountRepository(engine, store, flags = enabledFlags)

            val result = repository.listDevices()

            assertThat(result).isEqualTo(CloudResult.Failure(CloudError.SessionRevoked))
            assertThat(store.stored).isEqualTo(initialCredential)
            assertThat(store.saveCalls).isEqualTo(0)
        }

    @Test
    fun givenAccountChangedBeforeRefreshLock_whenListDevicesGets401_thenDoesNotReuseAccount2Token() =
        runTest {
            val store = FakeCredentialStore(stored = initialCredential)
            val refreshCalls = AtomicInteger(0)
            val acc2Calls = AtomicInteger(0)
            val engine =
                MockEngine { request ->
                    when {
                        request.url.encodedPath == CloudAccountApiClient.REFRESH_PATH -> {
                            refreshCalls.incrementAndGet()
                            respond("", HttpStatusCode.OK)
                        }

                        request.headers[HttpHeaders.Authorization] == "Bearer acc2-access" -> {
                            acc2Calls.incrementAndGet()
                            respond("""{"devices":[]}""", HttpStatusCode.OK, jsonHeaders)
                        }

                        else -> {
                            store.stored = account2
                            respond(
                                content = """{"code":"UNAUTHORIZED","retryable":false}""",
                                status = HttpStatusCode.Unauthorized,
                                headers = jsonHeaders,
                            )
                        }
                    }
                }
            val repository = testCloudAccountRepository(engine, store, flags = enabledFlags)

            val result = repository.listDevices()

            assertThat(result).isEqualTo(CloudResult.Failure(CloudError.SessionRevoked))
            assertThat(refreshCalls.get()).isEqualTo(0)
            assertThat(acc2Calls.get()).isEqualTo(0)
            assertThat(store.stored).isEqualTo(account2)
        }

    @Test
    fun givenAccountSwitchedDuringRevokeDevice_whenRevokeSucceeds_thenDoesNotClearAccount2() =
        runTest {
            val store = FakeCredentialStore(stored = initialCredential)
            val engine =
                MockEngine {
                    store.stored = account2
                    respond("", HttpStatusCode.NoContent)
                }
            val repository = testCloudAccountRepository(engine, store, flags = enabledFlags)

            val result = repository.revokeDevice("dev-1")

            assertThat(result).isEqualTo(CloudResult.Success(Unit))
            assertThat(store.stored).isEqualTo(account2)
            assertThat(store.clearCalls).isEqualTo(0)
        }

    @Test
    fun givenConcurrentRefreshAndCreateAccount_whenRunningTogether_thenSerializedCreateAccountWins() =
        runTest {
            val refreshStarted = CompletableDeferred<Unit>()
            val releaseRefresh = CompletableDeferred<Unit>()
            val store = FakeCredentialStore(stored = initialCredential)
            val engine = refreshAndCreateMockEngine(refreshStarted, releaseRefresh)
            val repository = testCloudAccountRepository(engine, store, flags = enabledFlags)

            val listDeferred = async { repository.listDevices() }
            refreshStarted.await()
            val createDeferred = async { repository.createAnonymousAccount() }
            releaseRefresh.complete(Unit)

            listDeferred.await()
            val createResult = createDeferred.await()

            assertThat(createResult).isInstanceOf(CloudResult.Success::class.java)
            assertThat(store.stored?.accountId).isEqualTo("acc-new")
            assertThat(repository.currentAccount.value?.accountId).isEqualTo("acc-new")
        }

    private fun refreshAndCreateMockEngine(
        refreshStarted: CompletableDeferred<Unit>,
        releaseRefresh: CompletableDeferred<Unit>,
    ): MockEngine =
        MockEngine { request ->
            when {
                request.url.encodedPath == CloudAccountApiClient.REFRESH_PATH -> {
                    refreshStarted.complete(Unit)
                    releaseRefresh.await()
                    respond(
                        content = authJson("acc-1", "dev-1", "acc1-fresh", "acc1-refresh-2"),
                        status = HttpStatusCode.OK,
                        headers = jsonHeaders,
                    )
                }

                request.url.encodedPath == CloudAccountApiClient.ACCOUNTS_PATH -> {
                    respond(
                        content = authJson("acc-new", "dev-new", "acc-new-access", "acc-new-refresh"),
                        status = HttpStatusCode.Created,
                        headers = jsonHeaders,
                    )
                }

                request.headers[HttpHeaders.Authorization] == "Bearer acc1-fresh" -> {
                    respond("""{"devices":[]}""", HttpStatusCode.OK, jsonHeaders)
                }

                else -> {
                    respond(
                        content = """{"code":"UNAUTHORIZED","retryable":false}""",
                        status = HttpStatusCode.Unauthorized,
                        headers = jsonHeaders,
                    )
                }
            }
        }

    private fun authJson(
        accountId: String,
        deviceId: String,
        accessToken: String,
        refreshToken: String,
    ): String =
        """
        {
          "accountId": "$accountId",
          "deviceId": "$deviceId",
          "accessToken": "$accessToken",
          "refreshToken": "$refreshToken",
          "tokenType": "Bearer",
          "expiresAt": "2026-12-22T21:30:00Z"
        }
        """.trimIndent()
}
