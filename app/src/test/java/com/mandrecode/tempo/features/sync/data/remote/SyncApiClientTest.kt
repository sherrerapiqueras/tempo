package com.mandrecode.tempo.features.sync.data.remote

import com.google.common.truth.Truth.assertThat
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.util.network.UnresolvedAddressException
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.IOException

class SyncApiClientTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
    private val problemHeaders = headersOf(HttpHeaders.ContentType, "application/problem+json")

    private fun client(
        engine: MockEngine,
        baseUrl: String = "https://api.example.com",
        requireHttps: Boolean = true,
    ): SyncApiClient = SyncApiClient(HttpClient(engine), baseUrl, requireHttps)

    @Test(expected = IllegalArgumentException::class)
    fun givenNonHttpsBaseUrlWhenRequired_whenConstructed_thenThrows() {
        client(MockEngine { respond("", HttpStatusCode.OK) }, baseUrl = "http://api.example.com", requireHttps = true)
    }

    @Test
    fun givenBlankBaseUrl_whenCallingEndpoints_thenReturnsDisabledWithoutNetworkCall() =
        runTest {
            var calls = 0
            val api =
                client(
                    MockEngine {
                        calls++
                        respond("", HttpStatusCode.OK)
                    },
                    baseUrl = "   ",
                )

            assertThat(api.pull("tok", cursor = null)).isEqualTo(SyncApiResult.Failure(SyncApiError.Disabled))
            assertThat(api.pushRaw("tok", "{}")).isEqualTo(SyncApiResult.Failure(SyncApiError.Disabled))
            assertThat(calls).isEqualTo(0)
        }

    @Test
    fun givenPullRequests_whenFullResyncTrue_thenOmitsCursorAndPassesFullResync() =
        runTest {
            val capturedQueries = mutableListOf<String>()
            val api =
                client(
                    MockEngine { request ->
                        capturedQueries += request.url.encodedQuery
                        assertThat(request.headers[HttpHeaders.Authorization]).isEqualTo("Bearer access-1")
                        respond(
                            content =
                                """
                                {"cursor":"c1","hasMore":false,"serverTime":"2026-12-29T10:00:00Z",
                                "tombstoneRetentionDays":180,"changes":[],"memberships":[]}
                                """.trimIndent(),
                            status = HttpStatusCode.OK,
                            headers = jsonHeaders,
                        )
                    },
                )

            val res1 = api.pull("access-1", cursor = "stale-ignored", limit = 50, fullResync = true)
            val res2 = api.pull("access-1", cursor = "c1", limit = 50, fullResync = false)
            val res3 = api.pull("access-1", cursor = "   ", limit = 50, fullResync = false)

            assertThat(res1).isInstanceOf(SyncApiResult.Success::class.java)
            assertThat(res2).isInstanceOf(SyncApiResult.Success::class.java)
            assertThat(res3).isInstanceOf(SyncApiResult.Success::class.java)
            assertThat(capturedQueries[0]).contains("fullResync=true")
            assertThat(capturedQueries[0]).doesNotContain("cursor=")
            assertThat(capturedQueries[1]).contains("cursor=c1")
            assertThat(capturedQueries[1]).doesNotContain("fullResync=")
            assertThat(capturedQueries[2]).doesNotContain("cursor=")
        }

    @Test
    fun givenPushRaw_whenCalled_thenSendsExactJsonPayloadVerbatim() =
        runTest {
            val raw = """{"idempotencyKey":"k-1","mutations":[{"uid":"u1","patch":{"priority":null}}]}"""
            var capturedBody = ""
            var capturedContentType: ContentType? = null
            val api =
                client(
                    MockEngine { request ->
                        val body = request.body as TextContent
                        capturedBody = body.text
                        capturedContentType = body.contentType
                        respond(
                            content =
                                """
                                {"idempotencyKey":"k-1","serverTime":"2026-12-29T10:00:00Z",
                                "cursor":"c2","results":[]}
                                """.trimIndent(),
                            status = HttpStatusCode.OK,
                            headers = jsonHeaders,
                        )
                    },
                )

            val result = api.pushRaw("access-1", raw)

            assertThat(result).isInstanceOf(SyncApiResult.Success::class.java)
            assertThat(capturedBody).isEqualTo(raw)
            assertThat(capturedContentType).isEqualTo(ContentType.Application.Json)
        }

    @Test
    fun givenErrorResponses_whenMapped_thenReturnsTypedSyncApiError() =
        runTest {
            val cases =
                listOf(
                    Triple(
                        HttpStatusCode.Gone,
                        """{"code":"SYNC_CURSOR_EXPIRED","retryable":false}""",
                        SyncApiError.CursorExpired,
                    ),
                    Triple(
                        HttpStatusCode.Unauthorized,
                        """{"code":"UNAUTHORIZED","retryable":false}""",
                        SyncApiError.Unauthorized,
                    ),
                    Triple(
                        HttpStatusCode.Conflict,
                        """{"code":"CONFLICT","retryable":false}""",
                        SyncApiError.Conflict,
                    ),
                    Triple(
                        HttpStatusCode.Forbidden,
                        """{"code":"FORBIDDEN","retryable":false}""",
                        SyncApiError.Forbidden,
                    ),
                    Triple(
                        HttpStatusCode.BadRequest,
                        """{"code":"INVALID_REQUEST","retryable":false}""",
                        SyncApiError.InvalidRequest("INVALID_REQUEST"),
                    ),
                    Triple(
                        HttpStatusCode.UnprocessableEntity,
                        """{"code":"VALIDATION_FAILED","retryable":false}""",
                        SyncApiError.InvalidRequest("VALIDATION_FAILED"),
                    ),
                    Triple(
                        HttpStatusCode.ServiceUnavailable,
                        """{"code":"SERVICE_UNAVAILABLE","retryable":true}""",
                        SyncApiError.ServerError(503, "SERVICE_UNAVAILABLE", retryable = true),
                    ),
                    Triple(
                        HttpStatusCode.InternalServerError,
                        """{"code":"INTERNAL_ERROR","retryable":true}""",
                        SyncApiError.ServerError(500, "INTERNAL_ERROR", retryable = true),
                    ),
                )

            cases.forEach { (status, body, expected) ->
                val api = client(MockEngine { respond(body, status, problemHeaders) })
                assertThat(api.pull("t", null)).isEqualTo(SyncApiResult.Failure(expected))
            }
        }

    @Test
    fun givenRateLimitedResponse_whenRetryAfterHeaderPresent_thenParsesSeconds() =
        runTest {
            val headers =
                headersOf(
                    HttpHeaders.ContentType to listOf("application/problem+json"),
                    HttpHeaders.RetryAfter to listOf("45"),
                )
            val api =
                client(
                    MockEngine {
                        respond("""{"code":"RATE_LIMITED","retryable":true}""", HttpStatusCode.TooManyRequests, headers)
                    },
                )

            assertThat(api.pull("t", null)).isEqualTo(SyncApiResult.Failure(SyncApiError.RateLimited(45L)))
        }

    @Test
    fun givenTransportAndMalformedErrors_whenCallingPull_thenReturnsExpectedFailures() =
        runTest {
            val ioApi = client(MockEngine { throw IOException("offline") })
            val timeoutApi = client(MockEngine { throw HttpRequestTimeoutException("https://api.example.com", 1000) })
            val badJsonApi = client(MockEngine { respond("{not-json", HttpStatusCode.OK, jsonHeaders) })

            assertThat(ioApi.pull("t", null)).isEqualTo(SyncApiResult.Failure(SyncApiError.NetworkError))
            assertThat(timeoutApi.pull("t", null)).isEqualTo(SyncApiResult.Failure(SyncApiError.NetworkError))
            assertThat(badJsonApi.pull("t", null))
                .isEqualTo(SyncApiResult.Failure(SyncApiError.ServerError(502, retryable = false)))
        }

    @Test
    fun givenPlainTextOrEmptyOrFallbackErrors_whenCallingPull_thenMapsGracefully() =
        runTest {
            val plainErrorApi =
                client(MockEngine { respond("proxy error", HttpStatusCode.BadGateway) })
            val emptyOkApi =
                client(MockEngine { respond("", HttpStatusCode.OK, jsonHeaders) })
            val nonRetryableApi =
                client(
                    MockEngine {
                        respond(
                            """{"code":"UNKNOWN","retryable":false}""",
                            HttpStatusCode.fromValue(418),
                            problemHeaders,
                        )
                    },
                )
            val badProblemApi =
                client(MockEngine { respond("{broken", HttpStatusCode.BadRequest, problemHeaders) })

            assertThat(plainErrorApi.pull("t", null))
                .isEqualTo(SyncApiResult.Failure(SyncApiError.ServerError(502, retryable = true)))
            assertThat(emptyOkApi.pull("t", null))
                .isEqualTo(SyncApiResult.Failure(SyncApiError.ServerError(502, retryable = true)))
            assertThat(nonRetryableApi.pull("t", null))
                .isEqualTo(SyncApiResult.Failure(SyncApiError.ServerError(418, "UNKNOWN", retryable = false)))
            assertThat(badProblemApi.pull("t", null))
                .isEqualTo(SyncApiResult.Failure(SyncApiError.InvalidRequest(code = null)))
        }

    @Test
    fun givenUnresolvedAddressAndOversizedProblemBody_whenCallingPull_thenMapsSafely() =
        runTest {
            val dnsApi = client(MockEngine { throw UnresolvedAddressException() })
            val oversizedBody = "x".repeat(70_000)
            val oversizedApi =
                client(MockEngine { respond(oversizedBody, HttpStatusCode.BadRequest, problemHeaders) })

            assertThat(dnsApi.pull("t", null)).isEqualTo(SyncApiResult.Failure(SyncApiError.NetworkError))
            assertThat(oversizedApi.pull("t", null))
                .isEqualTo(SyncApiResult.Failure(SyncApiError.InvalidRequest(code = null)))
        }
}
