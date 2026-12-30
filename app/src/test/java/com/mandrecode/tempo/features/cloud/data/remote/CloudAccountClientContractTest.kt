package com.mandrecode.tempo.features.cloud.data.remote

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.contract.HttpRequestSnapshot
import com.mandrecode.tempo.contract.HttpResponseSnapshot
import com.mandrecode.tempo.contract.OpenApiContractValidator
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.model.IdentityProvider
import com.mandrecode.tempo.features.cloud.domain.model.LinkOutcome
import com.mandrecode.tempo.features.sync.data.remote.toContractSnapshot
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Test

class CloudAccountClientContractTest {
    private val validator = OpenApiContractValidator.loadDefault()
    private val accountId = "11111111-1111-4111-8111-111111111111"
    private val deviceId = "22222222-2222-4222-8222-222222222222"
    private val nowIso = "2026-07-21T10:05:00Z"

    private val noStoreHeaders =
        mapOf(
            HttpHeaders.ContentType to "application/json",
            HttpHeaders.CacheControl to "no-store",
            "X-Request-Id" to "req-1",
        )

    private val authTokensBody =
        """
        {
          "accountId": "$accountId",
          "deviceId": "$deviceId",
          "accessToken": "access-1",
          "refreshToken": "refresh-1",
          "tokenType": "Bearer",
          "expiresAt": "$nowIso"
        }
        """.trimIndent()

    @Test
    fun givenAuthAndSummaryEndpoints_whenCalled_thenRequestsAndResponsesConformToOpenApi() =
        runTest {
            verifyRoundTrip("/v1/accounts", "POST", 201, noStoreHeaders, authTokensBody) { client ->
                assertThat(client.createAccount()).isInstanceOf(CloudResult.Success::class.java)
            }
            verifyRoundTrip("/v1/auth/refresh", "POST", 200, noStoreHeaders, authTokensBody) { client ->
                assertThat(client.refresh("refresh-old")).isInstanceOf(CloudResult.Success::class.java)
            }
            verifyRoundTrip("/v1/auth/sign-in", "POST", 200, noStoreHeaders, authTokensBody) { client ->
                assertThat(client.signIn(IdentityProvider.GOOGLE, "id-token"))
                    .isInstanceOf(CloudResult.Success::class.java)
            }
            verifyRoundTrip(
                "/v1/account",
                "GET",
                200,
                noStoreHeaders,
                """{"accountId":"$accountId","createdAt":"$nowIso","linkedProviders":["google"],"deviceCount":1}""",
            ) { client ->
                assertThat(client.getAccountSummary("access-1")).isInstanceOf(CloudResult.Success::class.java)
            }
        }

    @Test
    fun givenLinkingDevicesExportAndDelete_whenCalled_thenRequestsAndResponsesConformToOpenApi() =
        runTest {
            verifyRoundTrip(
                pathTemplate = "/v1/account/link",
                method = "POST",
                status = 409,
                headers = mapOf(HttpHeaders.ContentType to "application/problem+json", "X-Request-Id" to "req-409"),
                body = mergeRequiredProblemJson(),
            ) { client ->
                val res = client.linkIdentity("access-1", IdentityProvider.GOOGLE, "id-token")
                assertThat((res as CloudResult.Success).data.outcome).isEqualTo(LinkOutcome.MERGE_REQUIRED)
            }
            verifyRoundTrip(
                pathTemplate = "/v1/account/link",
                method = "POST",
                status = 200,
                headers = noStoreHeaders,
                body = """{"outcome":"LINKED","accountId":"$accountId","linkedProviders":["google"]}""",
            ) { client ->
                val res = client.linkIdentity("access-1", IdentityProvider.GOOGLE, "id-token")
                assertThat((res as CloudResult.Success).data.outcome).isEqualTo(LinkOutcome.LINKED)
            }
            verifyRoundTrip(
                pathTemplate = "/v1/account/link",
                method = "POST",
                status = 200,
                headers = noStoreHeaders,
                body = switchedLinkJson(),
            ) { client ->
                val res = client.linkIdentity("access-1", IdentityProvider.GOOGLE, "id-token", confirmMerge = true)
                val link = (res as CloudResult.Success).data
                assertThat(link.outcome).isEqualTo(LinkOutcome.SWITCHED)
                assertThat(link.credential?.accessToken).isEqualTo("access-2")
            }
            verifyRoundTrip(
                "/v1/account/devices",
                "GET",
                200,
                noStoreHeaders,
                """{"devices":[{"id":"$deviceId","createdAt":"$nowIso","lastSeenAt":"$nowIso","isCurrent":true}]}""",
            ) { client ->
                assertThat(client.listDevices("access-1")).isInstanceOf(CloudResult.Success::class.java)
            }
            verifyRoundTrip("/v1/account/devices/{deviceId}", "DELETE", 204, mapOf("X-Request-Id" to "req-204"), "") {
                assertThat(it.revokeDevice("access-1", deviceId)).isEqualTo(CloudResult.Success(Unit))
            }
            val exportHeaders =
                noStoreHeaders +
                    mapOf(
                        HttpHeaders.ContentDisposition to """attachment; filename="tempo-cloud-export.json"""",
                        "X-Content-Type-Options" to "nosniff",
                    )
            verifyRoundTrip("/v1/account/export", "GET", 200, exportHeaders, sampleExportJson()) { client ->
                assertThat(client.exportAccountData("access-1")).isInstanceOf(CloudResult.Success::class.java)
            }
            verifyRoundTrip("/v1/account", "DELETE", 204, mapOf("X-Request-Id" to "req-del"), "") { client ->
                assertThat(client.deleteAccount("access-1")).isEqualTo(CloudResult.Success(Unit))
            }
        }

    @Test
    fun givenMissingTokenTypeInAuthResponse_whenValidated_thenFailsNamingTokenType() {
        val badBody = authTokensBody.replace("""  "tokenType": "Bearer",""", "")
        val result = validator.validateSchema("AuthTokensResponse", badBody)
        assertThat(result.isValid).isFalse()
        assertThat(result.formatMessage()).contains("tokenType")
    }

    @Test
    fun givenConformingProblemDetailsErrors_whenCalled_thenMapsCloudErrorsAccurately() =
        runTest {
            verifyRoundTrip(
                "/v1/account",
                "GET",
                401,
                problemHeaders("req-401"),
                problemJson(401, "UNAUTHORIZED", "/v1/account", false, "req-401"),
            ) { client ->
                assertThat(client.getAccountSummary("bad"))
                    .isEqualTo(CloudResult.Failure(CloudError.SessionRevoked))
            }
            verifyRoundTrip(
                "/v1/auth/sign-in",
                "POST",
                404,
                problemHeaders("req-404-signin"),
                problemJson(404, "NOT_FOUND", "/v1/auth/sign-in", false, "req-404-signin"),
            ) { client ->
                assertThat(client.signIn(IdentityProvider.GOOGLE, "missing"))
                    .isEqualTo(CloudResult.Failure(CloudError.AccountNotFound))
            }
            verifyRoundTrip(
                "/v1/account/devices/{deviceId}",
                "DELETE",
                404,
                problemHeaders("req-404-device"),
                problemJson(404, "NOT_FOUND", "/v1/account/devices/$deviceId", false, "req-404-device"),
            ) { client ->
                assertThat(client.revokeDevice("access-1", deviceId))
                    .isEqualTo(CloudResult.Failure(CloudError.DeviceNotFound))
            }
            verifyRoundTrip(
                "/v1/account",
                "GET",
                429,
                problemHeaders("req-429", retryAfter = "30"),
                problemJson(429, "RATE_LIMITED", "/v1/account", true, "req-429"),
            ) { client ->
                assertThat(client.getAccountSummary("access-1"))
                    .isEqualTo(CloudResult.Failure(CloudError.RateLimited(retryAfterSeconds = 30L)))
            }
            verifyRoundTrip(
                "/v1/account",
                "GET",
                503,
                problemHeaders("req-503"),
                problemJson(503, "SERVICE_UNAVAILABLE", "/v1/account", true, "req-503"),
            ) { client ->
                assertThat(client.getAccountSummary("access-1"))
                    .isEqualTo(CloudResult.Failure(CloudError.ProviderUnavailable))
            }
        }

    private suspend fun verifyRoundTrip(
        pathTemplate: String,
        method: String,
        status: Int,
        headers: Map<String, String>,
        body: String,
        invoke: suspend (CloudAccountApiClient) -> Unit,
    ) {
        validator.assertValidResponse(
            pathTemplate = pathTemplate,
            method = method,
            response = HttpResponseSnapshot(status, headers, headers[HttpHeaders.ContentType], body),
        )
        var captured: HttpRequestSnapshot? = null
        val client =
            CloudAccountApiClient(
                httpClient = httpClient(body, HttpStatusCode.fromValue(status), headers) { captured = it },
                baseUrl = "https://api.tempo.test",
                requireHttps = true,
            )
        invoke(client)
        validator.assertValidRequest(pathTemplate, checkNotNull(captured))
    }

    private fun httpClient(
        responseBody: String,
        status: HttpStatusCode,
        headers: Map<String, String>,
        onRequest: (HttpRequestSnapshot) -> Unit,
    ): HttpClient =
        HttpClient(
            MockEngine { req ->
                onRequest(req.toContractSnapshot())
                respond(
                    content = responseBody,
                    status = status,
                    headers = headersOf(*headers.map { (k, v) -> k to listOf(v) }.toTypedArray()),
                )
            },
        ) {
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

    private fun switchedLinkJson(): String =
        """
        {
          "outcome": "SWITCHED",
          "accountId": "$accountId",
          "linkedProviders": ["google"],
          "deviceId": "$deviceId",
          "accessToken": "access-2",
          "refreshToken": "refresh-2",
          "tokenType": "Bearer",
          "expiresAt": "$nowIso"
        }
        """.trimIndent()

    private fun problemHeaders(
        requestId: String,
        retryAfter: String? = null,
    ): Map<String, String> =
        buildMap {
            put(HttpHeaders.ContentType, "application/problem+json")
            put("X-Request-Id", requestId)
            if (retryAfter != null) put(HttpHeaders.RetryAfter, retryAfter)
        }

    private fun problemJson(
        status: Int,
        code: String,
        instance: String,
        retryable: Boolean,
        correlationId: String,
    ): String {
        val slug = code.lowercase().replace('_', '-')
        return """
            {
              "type": "https://tempo.mandrecode.com/errors/$slug",
              "title": "$code",
              "status": $status,
              "detail": "Contract test error.",
              "instance": "$instance",
              "code": "$code",
              "retryable": $retryable,
              "correlationId": "$correlationId"
            }
            """.trimIndent()
    }

    private fun mergeRequiredProblemJson(): String =
        """
        {
          "type": "https://tempo.mandrecode.com/errors/account-merge-required",
          "title": "Account Merge Required",
          "status": 409,
          "detail": "Identity already linked.",
          "instance": "/v1/account/link",
          "code": "ACCOUNT_MERGE_REQUIRED",
          "retryable": false,
          "correlationId": "req-409"
        }
        """.trimIndent()

    private fun sampleExportJson(): String =
        """
        {
          "exportVersion": 1,
          "exportedAt": "$nowIso",
          "account": {"accountId":"$accountId","createdAt":"$nowIso","linkedProviders":[]},
          "devices": [],
          "backup": {
            "schemaVersion": 2,
            "appVersion": "backend",
            "exportedAt": "2026-07-21T10:05:00",
            "categories": [],
            "taskSections": [],
            "tasks": [],
            "habits": [],
            "habitChains": [],
            "habitChainMembers": [],
            "settings": null,
            "focusSessions": []
          }
        }
        """.trimIndent()
}
