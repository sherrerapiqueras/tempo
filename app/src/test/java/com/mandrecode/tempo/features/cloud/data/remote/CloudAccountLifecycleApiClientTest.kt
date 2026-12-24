package com.mandrecode.tempo.features.cloud.data.remote

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.ktor.utils.io.writeFully
import io.ktor.utils.io.writer
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Test

class CloudAccountLifecycleApiClientTest {
    private val baseUrl = "https://api.tempo.test/"
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
    private val problemHeaders = headersOf(HttpHeaders.ContentType, "application/problem+json")

    private fun clientWith(engine: MockEngine): HttpClient =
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
        }

    @Test
    fun givenAccessToken_whenExportAccountData_thenSendsBearerAndReturnsRawJsonVerbatim() =
        runTest {
            var capturedMethod: HttpMethod? = null
            var capturedUrl: String? = null
            var capturedAuth: String? = null
            val rawExportJson =
                """
                {
                  "exportVersion": 1,
                  "exportedAt": "2026-12-23T09:00:00Z",
                  "account": { "accountId": "acc-1", "createdAt": "2026-12-20T10:00:00Z", "linkedProviders": ["google"] },
                  "devices": [{ "id": "dev-1", "createdAt": "2026-12-20T10:00:00Z", "lastSeenAt": "2026-12-23T08:00:00Z" }],
                  "backup": { "schemaVersion": 2, "unknownFutureField": "kept-verbatim" }
                }
                """.trimIndent()
            val engine =
                MockEngine { request ->
                    capturedMethod = request.method
                    capturedUrl = request.url.toString()
                    capturedAuth = request.headers[HttpHeaders.Authorization]
                    respond(content = rawExportJson, status = HttpStatusCode.OK, headers = jsonHeaders)
                }
            val result = CloudAccountApiClient(clientWith(engine), baseUrl).exportAccountData("access-1")

            assertThat(capturedMethod).isEqualTo(HttpMethod.Get)
            assertThat(capturedUrl).isEqualTo("https://api.tempo.test/v1/account/export")
            assertThat(capturedAuth).isEqualTo("Bearer access-1")
            assertThat(result).isEqualTo(CloudResult.Success(rawExportJson))
        }

    @Test
    fun givenBlankOrErrorResponse_whenExportAccountData_thenMapsErrorsProperly() =
        runTest {
            val cases =
                listOf(
                    Triple(HttpStatusCode.OK, "   ", CloudError.ServerError(statusCode = 502)),
                    Triple(
                        HttpStatusCode.Unauthorized,
                        """{"code":"UNAUTHORIZED","retryable":false}""",
                        CloudError.SessionRevoked,
                    ),
                    Triple(
                        HttpStatusCode.TooManyRequests,
                        """{"code":"RATE_LIMITED","retryable":true}""",
                        CloudError.RateLimited(retryAfterSeconds = 30),
                    ),
                )
            cases.forEach { (status, body, expected) ->
                val headers =
                    if (status == HttpStatusCode.TooManyRequests) {
                        headersOf(
                            HttpHeaders.ContentType to listOf("application/problem+json"),
                            HttpHeaders.RetryAfter to listOf("30"),
                        )
                    } else if (status == HttpStatusCode.OK) {
                        jsonHeaders
                    } else {
                        problemHeaders
                    }
                val engine = MockEngine { respond(content = body, status = status, headers = headers) }
                val result = CloudAccountApiClient(clientWith(engine), baseUrl).exportAccountData("access-1")
                assertThat(result).isEqualTo(CloudResult.Failure(expected))
            }
        }

    @Test
    fun givenNonJsonOrMissingContentType_whenExportAccountData_thenRejectsWithServerError502() =
        runTest {
            val cases =
                listOf(
                    headersOf(HttpHeaders.ContentType, ContentType.Text.Html.toString()) to
                        "<html><body>Captive portal</body></html>",
                    headersOf(HttpHeaders.ContentType, ContentType.Text.Plain.toString()) to
                        """{"exportVersion":1}""",
                    problemHeaders to """{"exportVersion":1}""",
                    headersOf() to """{"exportVersion":1}""",
                )
            cases.forEach { (headers, body) ->
                val engine =
                    MockEngine {
                        respond(content = body, status = HttpStatusCode.OK, headers = headers)
                    }
                val result = CloudAccountApiClient(clientWith(engine), baseUrl).exportAccountData("access-1")
                assertThat(result).isEqualTo(CloudResult.Failure(CloudError.ServerError(statusCode = 502)))
            }
        }

    @Test
    fun givenJsonContentTypeWithCharset_whenExportAccountData_thenReturnsRawJsonVerbatim() =
        runTest {
            val rawExportJson = """{"exportVersion":1,"backup":{"ok":true}}"""
            val headers = headersOf(HttpHeaders.ContentType, "application/json; charset=utf-8")
            val engine =
                MockEngine {
                    respond(content = rawExportJson, status = HttpStatusCode.OK, headers = headers)
                }

            val result = CloudAccountApiClient(clientWith(engine), baseUrl).exportAccountData("access-1")

            assertThat(result).isEqualTo(CloudResult.Success(rawExportJson))
        }

    @Test
    fun givenOversizedExportResponse_whenExportAccountData_thenCancelsChannelAndReturnsServerError502() =
        runTest {
            var bytesWritten = 0L
            val chunk = ByteArray(64 * 1024) { 'a'.code.toByte() }
            val channel =
                writer(coroutineContext) {
                    var remaining = CloudAccountApiClient.MAX_EXPORT_BODY_BYTES.toLong() + 1024L
                    while (remaining > 0L) {
                        val toWrite = minOf(chunk.size.toLong(), remaining).toInt()
                        this.channel.writeFully(chunk, 0, toWrite)
                        bytesWritten += toWrite
                        remaining -= toWrite
                    }
                }.channel
            val engine =
                MockEngine {
                    respond(content = channel, status = HttpStatusCode.OK, headers = jsonHeaders)
                }

            val result = CloudAccountApiClient(clientWith(engine), baseUrl).exportAccountData("access-1")

            assertThat(result).isEqualTo(CloudResult.Failure(CloudError.ServerError(statusCode = 502)))
            assertThat(bytesWritten).isAtLeast(CloudAccountApiClient.MAX_EXPORT_BODY_BYTES.toLong())
        }

    @Test
    fun givenExactLimitExportResponse_whenExportAccountData_thenSucceeds() =
        runTest {
            val payload = ByteArray(CloudAccountApiClient.MAX_EXPORT_BODY_BYTES) { 'x'.code.toByte() }
            payload[0] = '"'.code.toByte()
            payload[payload.lastIndex] = '"'.code.toByte()
            val engine =
                MockEngine {
                    respond(content = payload, status = HttpStatusCode.OK, headers = jsonHeaders)
                }

            val result = CloudAccountApiClient(clientWith(engine), baseUrl).exportAccountData("access-1")

            assertThat(result).isInstanceOf(CloudResult.Success::class.java)
            assertThat((result as CloudResult.Success).data.length)
                .isEqualTo(CloudAccountApiClient.MAX_EXPORT_BODY_BYTES)
        }

    @Test
    fun givenAccessToken_whenDeleteAccount_thenSendsDeleteAndMaps204AndErrorStatuses() =
        runTest {
            var capturedMethod: HttpMethod? = null
            var capturedUrl: String? = null
            var capturedAuth: String? = null
            val okEngine =
                MockEngine { request ->
                    capturedMethod = request.method
                    capturedUrl = request.url.toString()
                    capturedAuth = request.headers[HttpHeaders.Authorization]
                    respond(content = "", status = HttpStatusCode.NoContent)
                }
            val okResult = CloudAccountApiClient(clientWith(okEngine), baseUrl).deleteAccount("access-1")
            assertThat(capturedMethod).isEqualTo(HttpMethod.Delete)
            assertThat(capturedUrl).isEqualTo("https://api.tempo.test/v1/account")
            assertThat(capturedAuth).isEqualTo("Bearer access-1")
            assertThat(okResult).isEqualTo(CloudResult.Success(Unit))

            val errorCases =
                listOf(
                    Triple(
                        HttpStatusCode.Unauthorized,
                        """{"code":"UNAUTHORIZED","retryable":false}""",
                        CloudError.SessionRevoked,
                    ),
                    Triple(
                        HttpStatusCode.TooManyRequests,
                        """{"code":"RATE_LIMITED","retryable":true}""",
                        CloudError.RateLimited(retryAfterSeconds = 15),
                    ),
                    Triple(
                        HttpStatusCode.InternalServerError,
                        """{"code":"INTERNAL_ERROR","retryable":true}""",
                        CloudError.ServerError(statusCode = 500, code = "INTERNAL_ERROR"),
                    ),
                )
            errorCases.forEach { (status, body, expected) ->
                val headers =
                    if (status == HttpStatusCode.TooManyRequests) {
                        headersOf(
                            HttpHeaders.ContentType to listOf("application/problem+json"),
                            HttpHeaders.RetryAfter to listOf("15"),
                        )
                    } else {
                        problemHeaders
                    }
                val engine = MockEngine { respond(content = body, status = status, headers = headers) }
                val result = CloudAccountApiClient(clientWith(engine), baseUrl).deleteAccount("access-1")
                assertThat(result).isEqualTo(CloudResult.Failure(expected))
            }
        }
}
