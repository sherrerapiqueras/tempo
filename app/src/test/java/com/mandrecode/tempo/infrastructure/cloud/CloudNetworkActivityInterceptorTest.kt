package com.mandrecode.tempo.infrastructure.cloud

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.features.cloud.data.repository.InMemorySharedPreferences
import com.mandrecode.tempo.features.cloud.domain.model.CloudOperationType
import com.mandrecode.tempo.features.cloud.domain.model.CloudRequestOutcome
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import kotlin.time.Clock
import kotlin.time.Instant

class CloudNetworkActivityInterceptorTest {
    private lateinit var store: SharedPrefsCloudActivityLogStore
    private val fixedClock =
        object : Clock {
            override fun now(): Instant = Instant.parse("2026-12-30T10:00:00Z")
        }

    @Before
    fun setup() {
        store = SharedPrefsCloudActivityLogStore(prefsProvider = { InMemorySharedPreferences() }, clock = fixedClock)
    }

    @Test
    fun givenAuthorizedRequestWithBody_whenIntercepted_thenCapturesOnlySanitizedMetadata() {
        val client =
            OkHttpClient
                .Builder()
                .addInterceptor(CloudNetworkActivityInterceptor(store, fixedClock))
                .addInterceptor { chain ->
                    Response
                        .Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .header("X-Request-Id", "req-xyz-1")
                        .body("""{"secret":"never-log-me"}""".toResponseBody("application/json".toMediaType()))
                        .build()
                }.build()

        val request =
            Request
                .Builder()
                .url("https://api.tempo.test/v1/sync/pull?cursor=secret-cursor")
                .header("Authorization", "Bearer top-secret-jwt")
                .post("""{"title":"Private Task"}""".toRequestBody("application/json".toMediaType()))
                .build()

        client.newCall(request).execute().use { response ->
            assertThat(response.body.string()).contains("never-log-me")
        }

        val entry =
            store.activity.value.networkEntries
                .single()
        assertThat(entry.sanitizedPath).isEqualTo("/v1/sync/pull")
        assertThat(entry.statusCode).isEqualTo(200)
        assertThat(entry.outcome).isEqualTo(CloudRequestOutcome.SUCCESS)
        assertThat(entry.correlationId).isEqualTo("req-xyz-1")
        assertThat(entry.toString()).doesNotContain("top-secret-jwt")
        assertThat(entry.toString()).doesNotContain("Private Task")
        assertThat(entry.toString()).doesNotContain("never-log-me")
        assertThat(entry.toString()).doesNotContain("secret-cursor")
    }

    @Test
    fun givenNetworkFailure_whenIntercepted_thenRecordsNetworkErrorAndRethrows() {
        val client =
            OkHttpClient
                .Builder()
                .addInterceptor(CloudNetworkActivityInterceptor(store, fixedClock))
                .addInterceptor { throw IOException("connection refused") }
                .build()

        val request =
            Request
                .Builder()
                .url("https://api.tempo.test/v1/account/devices")
                .get()
                .build()

        try {
            client.newCall(request).execute()
            fail("Expected IOException")
        } catch (_: IOException) {
            // Expected
        }

        val entry =
            store.activity.value.networkEntries
                .single()
        assertThat(entry.operation).isEqualTo(CloudOperationType.LIST_DEVICES)
        assertThat(entry.statusCode).isNull()
        assertThat(entry.outcome).isEqualTo(CloudRequestOutcome.NETWORK_ERROR)
        assertThat(entry.errorSummary).isEqualTo("IOException")
    }
}
