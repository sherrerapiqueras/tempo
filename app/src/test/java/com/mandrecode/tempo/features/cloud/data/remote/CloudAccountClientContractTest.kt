package com.mandrecode.tempo.features.cloud.data.remote

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.contract.HttpRequestSnapshot
import com.mandrecode.tempo.contract.HttpResponseSnapshot
import com.mandrecode.tempo.contract.OpenApiContractValidator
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
