package com.mandrecode.tempo.features.cloud.data.remote

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Test
import java.io.IOException
import kotlin.time.Instant

class CloudAccountApiClientTest {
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
    fun givenValidResponse_whenCreateAccount_thenPostsAndParsesCredentials() =
        runTest {
            var capturedMethod: HttpMethod? = null
            var capturedUrl: String? = null
            val engine =
                MockEngine { request ->
                    capturedMethod = request.method
                    capturedUrl = request.url.toString()
                    respond(
                        content =
                            """
                            {
                              "accountId": "acc-1",
                              "deviceId": "dev-1",
                              "accessToken": "access-1",
                              "refreshToken": "tmp_rt_acc-1_dev-1_secret",
                              "tokenType": "Bearer",
                              "expiresAt": "2026-12-22T21:00:00Z"
                            }
                            """.trimIndent(),
                        status = HttpStatusCode.Created,
                        headers = jsonHeaders,
                    )
                }
            val apiClient = CloudAccountApiClient(clientWith(engine), baseUrl)

            val result = apiClient.createAccount()

            assertThat(capturedMethod).isEqualTo(HttpMethod.Post)
            assertThat(capturedUrl).isEqualTo("https://api.tempo.test/v1/accounts")
            assertThat(result).isInstanceOf(CloudResult.Success::class.java)
            val credential = (result as CloudResult.Success).data
            assertThat(credential.accountId).isEqualTo("acc-1")
            assertThat(credential.deviceId).isEqualTo("dev-1")
            assertThat(credential.accessToken).isEqualTo("access-1")
            assertThat(credential.refreshToken).isEqualTo("tmp_rt_acc-1_dev-1_secret")
            assertThat(credential.tokenType).isEqualTo("Bearer")
            assertThat(credential.expiresAt).isEqualTo(Instant.parse("2026-12-22T21:00:00Z"))
        }

    @Test
    fun givenRefreshToken_whenRefresh_thenPostsRefreshBodyAndParsesResponse() =
        runTest {
            var capturedBody = ""
            val engine =
                MockEngine { request ->
                    capturedBody = request.body.toByteArray().decodeToString()
                    respond(
                        content =
                            """
                            {
                              "accountId": "acc-1",
                              "deviceId": "dev-1",
                              "accessToken": "access-2",
                              "refreshToken": "tmp_rt_acc-1_dev-1_new",
                              "tokenType": "Bearer",
                              "expiresAt": "2026-12-22T21:15:00Z"
                            }
                            """.trimIndent(),
                        status = HttpStatusCode.OK,
                        headers = jsonHeaders,
                    )
                }
            val apiClient = CloudAccountApiClient(clientWith(engine), baseUrl)

            val result = apiClient.refresh("tmp_rt_acc-1_dev-1_old")

            assertThat(capturedBody).contains("""{"refreshToken":"tmp_rt_acc-1_dev-1_old"}""")
            assertThat(result).isInstanceOf(CloudResult.Success::class.java)
            assertThat((result as CloudResult.Success).data.accessToken).isEqualTo("access-2")
        }

    @Test
    fun givenAccessToken_whenListDevices_thenSendsBearerHeaderAndMapsDevices() =
        runTest {
            var capturedAuth: String? = null
            val engine =
                MockEngine { request ->
                    capturedAuth = request.headers[HttpHeaders.Authorization]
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
                                },
                                {
                                  "id": "dev-2",
                                  "createdAt": "2026-12-21T10:00:00Z",
                                  "lastSeenAt": "2026-12-22T19:00:00Z",
                                  "isCurrent": false
                                }
                              ]
                            }
                            """.trimIndent(),
                        status = HttpStatusCode.OK,
                        headers = jsonHeaders,
                    )
                }
            val apiClient = CloudAccountApiClient(clientWith(engine), baseUrl)

            val result = apiClient.listDevices("access-1")

            assertThat(capturedAuth).isEqualTo("Bearer access-1")
            assertThat(result).isInstanceOf(CloudResult.Success::class.java)
            val devices = (result as CloudResult.Success).data
            assertThat(devices).hasSize(2)
            assertThat(devices[0].id).isEqualTo("dev-1")
            assertThat(devices[0].isCurrent).isTrue()
            assertThat(devices[1].id).isEqualTo("dev-2")
            assertThat(devices[1].isCurrent).isFalse()
        }

    @Test
    fun givenDeviceId_whenRevokeDevice_thenDeletesEncodedPathAndReturnsSuccess() =
        runTest {
            var capturedUrl: String? = null
            var capturedMethod: HttpMethod? = null
            val engine =
                MockEngine { request ->
                    capturedUrl = request.url.toString()
                    capturedMethod = request.method
                    respond(content = "", status = HttpStatusCode.NoContent)
                }
            val apiClient = CloudAccountApiClient(clientWith(engine), baseUrl)

            val result = apiClient.revokeDevice("access-1", "dev/2")

            assertThat(capturedMethod).isEqualTo(HttpMethod.Delete)
            assertThat(capturedUrl).isEqualTo("https://api.tempo.test/v1/account/devices/dev%2F2")
            assertThat(result).isEqualTo(CloudResult.Success(Unit))
        }

    @Test
    fun givenBlankBaseUrl_whenCallingAnyEndpoint_thenReturnsDisabledWithoutNetworkCall() =
        runTest {
            var requestCount = 0
            val engine =
                MockEngine {
                    requestCount++
                    respond(content = "", status = HttpStatusCode.OK)
                }
            val apiClient = CloudAccountApiClient(clientWith(engine), "   ")

            assertThat(apiClient.createAccount()).isEqualTo(CloudResult.Failure(CloudError.Disabled))
            assertThat(apiClient.refresh("rt")).isEqualTo(CloudResult.Failure(CloudError.Disabled))
            assertThat(apiClient.listDevices("at")).isEqualTo(CloudResult.Failure(CloudError.Disabled))
            assertThat(apiClient.revokeDevice("at", "d")).isEqualTo(CloudResult.Failure(CloudError.Disabled))
            assertThat(requestCount).isEqualTo(0)
        }

    @Test
    fun givenProblemDetailsResponses_whenMappingErrors_thenBranchesOnCodeAndRetryAfter() =
        runTest {
            val cases =
                listOf(
                    Triple(
                        HttpStatusCode.Unauthorized,
                        """{"code":"UNAUTHORIZED","retryable":false,"detail":"bad"}""",
                        CloudError.SessionRevoked,
                    ),
                    Triple(
                        HttpStatusCode.NotFound,
                        """{"code":"NOT_FOUND","retryable":false}""",
                        CloudError.DeviceNotFound,
                    ),
                    Triple(
                        HttpStatusCode.BadRequest,
                        """{"code":"INVALID_REQUEST","retryable":false}""",
                        CloudError.InvalidRequest,
                    ),
                    Triple(
                        HttpStatusCode.TooManyRequests,
                        """{"code":"RATE_LIMITED","retryable":true}""",
                        CloudError.RateLimited(retryAfterSeconds = 42),
                    ),
                    Triple(
                        HttpStatusCode.InternalServerError,
                        """{"code":"INTERNAL_ERROR","retryable":true}""",
                        CloudError.ServerError(statusCode = 500, code = "INTERNAL_ERROR"),
                    ),
                )

            cases.forEach { (status, body, expected) ->
                val headers =
                    if (status == HttpStatusCode.TooManyRequests) {
                        headersOf(
                            HttpHeaders.ContentType to listOf("application/problem+json"),
                            HttpHeaders.RetryAfter to listOf("42"),
                        )
                    } else {
                        problemHeaders
                    }
                val engine = MockEngine { respond(content = body, status = status, headers = headers) }
                val apiClient = CloudAccountApiClient(clientWith(engine), baseUrl)

                val result = apiClient.listDevices("token")

                assertThat(result).isEqualTo(CloudResult.Failure(expected))
            }
        }

    @Test
    fun givenEmptyNonJsonErrorBody_whenListDevices_thenFallsBackToHttpStatus() =
        runTest {
            val engine = MockEngine { respond(content = "", status = HttpStatusCode.ServiceUnavailable) }
            val apiClient = CloudAccountApiClient(clientWith(engine), baseUrl)

            val result = apiClient.listDevices("token")

            assertThat(result).isEqualTo(CloudResult.Failure(CloudError.ServerError(statusCode = 503, code = null)))
        }

    @Test
    fun givenIoException_whenCallingEndpoint_thenReturnsNetworkError() =
        runTest {
            val engine = MockEngine { throw IOException("offline") }
            val apiClient = CloudAccountApiClient(clientWith(engine), baseUrl)

            assertThat(apiClient.createAccount()).isEqualTo(CloudResult.Failure(CloudError.NetworkError))
        }

    @Test
    fun givenMalformedSuccessJson_whenCreateAccount_thenReturnsServerError502() =
        runTest {
            val engine =
                MockEngine {
                    respond(
                        content = """{"accountId":"only-one-field"}""",
                        status = HttpStatusCode.Created,
                        headers = jsonHeaders,
                    )
                }
            val apiClient = CloudAccountApiClient(clientWith(engine), baseUrl)

            assertThat(apiClient.createAccount())
                .isEqualTo(CloudResult.Failure(CloudError.ServerError(statusCode = 502)))
        }

    @Test(expected = IllegalArgumentException::class)
    fun givenNonHttpsBaseUrlWhenRequireHttps_whenConstructingClient_thenThrows() {
        CloudAccountApiClient(
            httpClient = clientWith(MockEngine { respond("", HttpStatusCode.OK) }),
            baseUrl = "http://api.tempo.test",
            requireHttps = true,
        )
    }

    @Test
    fun givenHttpsOrBlankOrDebugHttpBaseUrl_whenConstructingClient_thenSucceeds() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.OK) }
            val httpsClient = CloudAccountApiClient(clientWith(engine), "https://api.tempo.test", requireHttps = true)
            val blankClient = CloudAccountApiClient(clientWith(engine), "   ", requireHttps = true)
            val debugClient = CloudAccountApiClient(clientWith(engine), "http://10.0.2.2:8080", requireHttps = false)

            assertThat(httpsClient).isNotNull()
            assertThat(blankClient.createAccount()).isEqualTo(CloudResult.Failure(CloudError.Disabled))
            assertThat(debugClient).isNotNull()
        }

    @Test
    fun givenHtml200Response_whenCreateAccount_thenMapsNoTransformationFoundToServerError502() =
        runTest {
            val engine =
                MockEngine {
                    respond(
                        content = "<html><body>Captive portal</body></html>",
                        status = HttpStatusCode.OK,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Text.Html.toString()),
                    )
                }
            val apiClient = CloudAccountApiClient(clientWith(engine), baseUrl)

            assertThat(apiClient.createAccount())
                .isEqualTo(CloudResult.Failure(CloudError.ServerError(statusCode = 502)))
        }

    @Test
    fun givenNonJsonContentTypeOnError_whenMappingError_thenIgnoresProblemBody() =
        runTest {
            val engine =
                MockEngine {
                    respond(
                        content = """{"code":"UNAUTHORIZED","retryable":false}""",
                        status = HttpStatusCode.InternalServerError,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Text.Plain.toString()),
                    )
                }
            val apiClient = CloudAccountApiClient(clientWith(engine), baseUrl)

            assertThat(apiClient.listDevices("token"))
                .isEqualTo(CloudResult.Failure(CloudError.ServerError(statusCode = 500, code = null)))
        }

    @Test
    fun givenOversizedProblemJsonBody_whenMappingError_thenDropsBodyAndFallsBackToHttpStatus() =
        runTest {
            val padding = "a".repeat(CloudAccountApiClient.MAX_PROBLEM_BODY_BYTES + 1024)
            val oversizedBody = """{"code":"INTERNAL_ERROR","detail":"$padding"}"""
            val engine =
                MockEngine {
                    respond(
                        content = oversizedBody,
                        status = HttpStatusCode.InternalServerError,
                        headers = problemHeaders,
                    )
                }
            val apiClient = CloudAccountApiClient(clientWith(engine), baseUrl)

            assertThat(apiClient.listDevices("token"))
                .isEqualTo(CloudResult.Failure(CloudError.ServerError(statusCode = 500, code = null)))
        }

    @Test
    fun givenProblemJsonWithCharset_whenMappingError_thenParsesCode() =
        runTest {
            val engine =
                MockEngine {
                    respond(
                        content = """{"code":"INTERNAL_ERROR","retryable":true}""",
                        status = HttpStatusCode.InternalServerError,
                        headers = headersOf(HttpHeaders.ContentType, "application/problem+json; charset=utf-8"),
                    )
                }
            val apiClient = CloudAccountApiClient(clientWith(engine), baseUrl)

            assertThat(apiClient.listDevices("token"))
                .isEqualTo(CloudResult.Failure(CloudError.ServerError(statusCode = 500, code = "INTERNAL_ERROR")))
        }

    @Test
    fun givenLenientUnquotedProblemJson_whenMappingError_thenRejectsAndFallsBackToHttpStatus() =
        runTest {
            val engine =
                MockEngine {
                    respond(
                        content = """{code:INTERNAL_ERROR,retryable:true}""",
                        status = HttpStatusCode.InternalServerError,
                        headers = problemHeaders,
                    )
                }
            val apiClient = CloudAccountApiClient(clientWith(engine), baseUrl)

            assertThat(apiClient.listDevices("token"))
                .isEqualTo(CloudResult.Failure(CloudError.ServerError(statusCode = 500, code = null)))
        }

    @Test
    fun givenTokenBearingDtosAndCloudAccount_whenFormattedAsString_thenRedactsSensitiveFields() {
        val refreshDto = RefreshTokenRequestDto(refreshToken = "secret-refresh-token")
        val authDto =
            AuthTokenResponseDto(
                accountId = "acc-1",
                deviceId = "dev-1",
                accessToken = "secret-access-token",
                refreshToken = "secret-refresh-token",
                tokenType = "Bearer",
                expiresAt = "2026-12-22T21:00:00Z",
            )
        val account = CloudAccount(accountId = "acc-1", deviceId = "dev-1")

        assertThat(refreshDto.toString()).doesNotContain("secret-refresh-token")
        assertThat(refreshDto.toString()).contains("[REDACTED]")
        assertThat(authDto.toString()).doesNotContain("secret-access-token")
        assertThat(authDto.toString()).doesNotContain("secret-refresh-token")
        assertThat(authDto.toString()).contains("[REDACTED]")
        assertThat(account.toString()).doesNotContain("acc-1")
        assertThat(account.toString()).doesNotContain("dev-1")
        assertThat(account.toString()).contains("[REDACTED]")
    }
}
