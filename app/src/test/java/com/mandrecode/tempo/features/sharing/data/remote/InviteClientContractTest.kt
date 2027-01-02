package com.mandrecode.tempo.features.sharing.data.remote

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.contract.HttpRequestSnapshot
import com.mandrecode.tempo.contract.HttpResponseSnapshot
import com.mandrecode.tempo.contract.OpenApiContractValidator
import com.mandrecode.tempo.features.sharing.domain.model.SharingError
import com.mandrecode.tempo.features.sharing.domain.model.SharingResult
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.util.network.UnresolvedAddressException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class InviteClientContractTest {
    private val validator = OpenApiContractValidator.loadDefault()
    private val categoryUid = "550e8400-e29b-41d4-a716-446655440000"
    private val inviteId = "77777777-7777-4777-8777-777777777777"
    private val token = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789_-abcde"

    @Test
    fun givenOwnerInviteEndpoints_whenCalled_thenConformToOpenApi() =
        runTest {
            val captured = mutableListOf<HttpRequestSnapshot>()
            val inviteJson =
                """{"inviteId":"$inviteId","categoryUid":"$categoryUid","role":"EDITOR","createdAt":"2026-07-21T10:00:00Z","expiresAt":"2026-07-28T10:00:00Z","maxUses":1,"useCount":0}"""
            val createdBody =
                """{"invite":$inviteJson,"token":"$token","inviteUrl":"https://tempo.mandrecode.com/invite#$token"}"""
            val createClient = mockClient(createdBody, HttpStatusCode.Created, captured)
            val createRes =
                createClient.createInvite(
                    "tok",
                    categoryUid,
                    CreateCategoryInviteRequestDto(role = "EDITOR", expiresInSeconds = 604_800, maxUses = 1),
                )
            assertThat(createRes).isInstanceOf(SharingResult.Success::class.java)
            assertThat(createRes.toString()).doesNotContain(token)
            validator.assertValidRequest("/v1/categories/{categoryUid}/invites", captured.last())
            validator.assertValidResponse(
                "/v1/categories/{categoryUid}/invites",
                "POST",
                jsonResponse(201, createdBody),
            )

            val listBody = """{"categoryUid":"$categoryUid","invites":[$inviteJson]}"""
            val listClient = mockClient(listBody, HttpStatusCode.OK, captured)
            assertThat(listClient.listInvites("tok", categoryUid)).isInstanceOf(SharingResult.Success::class.java)
            validator.assertValidResponse(
                "/v1/categories/{categoryUid}/invites",
                "GET",
                jsonResponse(200, listBody),
            )

            val revokeClient = mockClient("", HttpStatusCode.NoContent, captured)
            assertThat(revokeClient.revokeInvite("tok", categoryUid, inviteId))
                .isEqualTo(SharingResult.Success(Unit))
            validator.assertValidResponse(
                "/v1/categories/{categoryUid}/invites/{inviteId}",
                "DELETE",
                HttpResponseSnapshot(status = 204, headers = mapOf("X-Request-Id" to "req-1")),
            )
        }

    @Test
    fun givenPreviewAndRedeemEndpoints_whenCalled_thenConformToOpenApiAndPreviewOmitsAuth() =
        runTest {
            val captured = mutableListOf<HttpRequestSnapshot>()
            val previewBody =
                """{"categoryName":"Groceries","categoryColor":"#4CAF50","categoryIcon":"cart","role":"EDITOR","expiresAt":"2026-07-28T10:00:00Z"}"""
            var previewAuthHeader: String? = "present"
            val previewClient =
                InviteApiClient(
                    httpClient =
                        HttpClient(
                            MockEngine { req ->
                                previewAuthHeader = req.headers[HttpHeaders.Authorization]
                                captured += req.toSnapshot()
                                respond(
                                    content = previewBody,
                                    status = HttpStatusCode.OK,
                                    headers = headersOf(HttpHeaders.ContentType, "application/json"),
                                )
                            },
                        ),
                    baseUrl = "https://tempo.mandrecode.com",
                    requireHttps = true,
                )
            assertThat(previewClient.previewInvite(InviteTokenRequestDto(token)))
                .isInstanceOf(SharingResult.Success::class.java)
            assertThat(previewAuthHeader).isNull()
            validator.assertValidRequest("/v1/invites/preview", captured.last())
            validator.assertValidResponse("/v1/invites/preview", "POST", jsonResponse(200, previewBody))

            val redeemBody =
                """{"categoryUid":"$categoryUid","categoryName":"Groceries","role":"EDITOR","joinedAt":"2026-07-21T10:05:00Z"}"""
            val redeemClient = mockClient(redeemBody, HttpStatusCode.OK, captured)
            assertThat(redeemClient.redeemInvite("tok", InviteTokenRequestDto(token)))
                .isInstanceOf(SharingResult.Success::class.java)
            validator.assertValidRequest("/v1/invites/redeem", captured.last())
            validator.assertValidResponse("/v1/invites/redeem", "POST", jsonResponse(200, redeemBody))
        }

    @Test
    fun givenDisabledAndErrorResponses_whenCalled_thenMappedCorrectly() =
        runTest {
            val captured = mutableListOf<HttpRequestSnapshot>()
            val disabled = InviteApiClient(HttpClient(MockEngine { error("No network") }), "", requireHttps = true)
            assertThat(disabled.previewInvite(InviteTokenRequestDto(token)))
                .isEqualTo(SharingResult.Failure(SharingError.Disabled))

            val conflict = mockClient("{}", HttpStatusCode.Conflict, captured)
            assertThat(conflict.redeemInvite("tok", InviteTokenRequestDto(token)))
                .isEqualTo(SharingResult.Failure(SharingError.Conflict))

            val notFound = mockClient("{}", HttpStatusCode.NotFound, captured)
            assertThat(notFound.previewInvite(InviteTokenRequestDto(token)))
                .isEqualTo(SharingResult.Failure(SharingError.NotFound))

            val limited =
                mockClient("{}", HttpStatusCode.TooManyRequests, captured, mapOf("Retry-After" to "20"))
            assertThat(limited.previewInvite(InviteTokenRequestDto(token)))
                .isEqualTo(SharingResult.Failure(SharingError.RateLimited(20)))
        }

    @Test
    fun givenHttpsGuardMalformedJsonAndAdditionalErrors_whenCalled_thenHandledCorrectly() =
        runTest {
            assertThrows(IllegalArgumentException::class.java) {
                InviteApiClient(
                    httpClient = HttpClient(MockEngine { error("No network") }),
                    baseUrl = "http://example.com",
                    requireHttps = true,
                )
            }
            val localHttp =
                InviteApiClient(
                    httpClient = HttpClient(MockEngine { error("No network") }),
                    baseUrl = "http://localhost:8080",
                    requireHttps = false,
                )
            assertThat(localHttp).isNotNull()

            val captured = mutableListOf<HttpRequestSnapshot>()
            val malformed = mockClient("{not-json", HttpStatusCode.OK, captured)
            assertThat(malformed.previewInvite(InviteTokenRequestDto(token)))
                .isEqualTo(SharingResult.Failure(SharingError.ServerError(502, retryable = false)))

            val revokeForbidden = mockClient("{}", HttpStatusCode.Forbidden, captured)
            assertThat(revokeForbidden.revokeInvite("tok", categoryUid, inviteId))
                .isEqualTo(SharingResult.Failure(SharingError.Forbidden))

            val unauthorized = mockClient("{}", HttpStatusCode.Unauthorized, captured)
            assertThat(unauthorized.listInvites("tok", categoryUid))
                .isEqualTo(SharingResult.Failure(SharingError.SessionRevoked))

            val inboxBody =
                """{"type":"about:blank","title":"Inbox","status":422,"code":"INBOX_NOT_SHAREABLE","retryable":false}"""
            val inbox = mockClient(inboxBody, HttpStatusCode.UnprocessableEntity, captured)
            assertThat(inbox.createInvite("tok", categoryUid, CreateCategoryInviteRequestDto("EDITOR", 3600, 1)))
                .isEqualTo(SharingResult.Failure(SharingError.InboxNotShareable))

            val validationBody =
                """{"type":"about:blank","title":"Invalid","status":422,"code":"VALIDATION_FAILED","retryable":false}"""
            val validation = mockClient(validationBody, HttpStatusCode.UnprocessableEntity, captured)
            assertThat(validation.previewInvite(InviteTokenRequestDto(token)))
                .isEqualTo(SharingResult.Failure(SharingError.ValidationFailed("VALIDATION_FAILED")))

            val unparseable422 = mockClient("not-json", HttpStatusCode.UnprocessableEntity, captured)
            assertThat(unparseable422.previewInvite(InviteTokenRequestDto(token)))
                .isEqualTo(SharingResult.Failure(SharingError.ValidationFailed(null)))

            val badRequestBody =
                """{"type":"about:blank","title":"Bad","status":400,"code":"INVALID_REQUEST","retryable":false}"""
            val badRequest = mockClient(badRequestBody, HttpStatusCode.BadRequest, captured)
            assertThat(badRequest.previewInvite(InviteTokenRequestDto(token)))
                .isEqualTo(SharingResult.Failure(SharingError.ValidationFailed("INVALID_REQUEST")))

            val limitedNoHeader = mockClient("{}", HttpStatusCode.TooManyRequests, captured)
            assertThat(limitedNoHeader.previewInvite(InviteTokenRequestDto(token)))
                .isEqualTo(SharingResult.Failure(SharingError.RateLimited(null)))

            val unavailableBody =
                """{"type":"about:blank","title":"Down","status":503,"code":"UNAVAILABLE","retryable":true}"""
            val unavailable = mockClient(unavailableBody, HttpStatusCode.ServiceUnavailable, captured)
            assertThat(unavailable.previewInvite(InviteTokenRequestDto(token)))
                .isEqualTo(SharingResult.Failure(SharingError.ServerError(503, "UNAVAILABLE", retryable = true)))

            val internal = mockClient("not-json", HttpStatusCode.InternalServerError, captured)
            assertThat(internal.previewInvite(InviteTokenRequestDto(token)))
                .isEqualTo(SharingResult.Failure(SharingError.ServerError(500, null, retryable = true)))

            val teapot = mockClient("not-json", HttpStatusCode(418, "I'm a teapot"), captured)
            assertThat(teapot.previewInvite(InviteTokenRequestDto(token)))
                .isEqualTo(SharingResult.Failure(SharingError.ServerError(418, null, retryable = false)))
        }

    @Test
    fun givenNetworkExceptions_whenCalled_thenMappedToNetworkError() =
        runTest {
            val exceptions =
                listOf<Throwable>(
                    IOException("io"),
                    UnresolvedAddressException(),
                    HttpRequestTimeoutException("https://tempo.mandrecode.com", 1000L),
                )
            exceptions.forEach { failure ->
                val client =
                    InviteApiClient(
                        httpClient = HttpClient(MockEngine { throw failure }),
                        baseUrl = "https://tempo.mandrecode.com",
                        requireHttps = true,
                    )
                assertThat(client.previewInvite(InviteTokenRequestDto(token)))
                    .isEqualTo(SharingResult.Failure(SharingError.NetworkError))
            }
        }

    private fun mockClient(
        body: String,
        status: HttpStatusCode,
        captured: MutableList<HttpRequestSnapshot>,
        extraHeaders: Map<String, String> = emptyMap(),
    ): InviteApiClient =
        InviteApiClient(
            httpClient =
                HttpClient(
                    MockEngine { req ->
                        captured += req.toSnapshot()
                        respond(
                            content = body,
                            status = status,
                            headers =
                                headersOf(
                                    *(
                                        listOf(HttpHeaders.ContentType to listOf("application/json")) +
                                            extraHeaders.entries.map { it.key to listOf(it.value) }
                                    ).toTypedArray(),
                                ),
                        )
                    },
                ),
            baseUrl = "https://tempo.mandrecode.com",
            requireHttps = true,
        )

    private suspend fun HttpRequestData.toSnapshot(): HttpRequestSnapshot {
        val rawBody =
            when (val content = body) {
                is TextContent -> content.text
                else -> content.toByteArray().decodeToString().ifEmpty { null }
            }
        return HttpRequestSnapshot(
            method = method.value,
            path = url.encodedPath,
            headers =
                headers
                    .entries()
                    .associate { (k, v) -> k to v.joinToString(",") },
            body = rawBody,
            contentType = if (rawBody != null) "application/json" else null,
        )
    }

    private fun jsonResponse(
        status: Int,
        body: String,
    ): HttpResponseSnapshot =
        HttpResponseSnapshot(
            status = status,
            headers = mapOf("X-Request-Id" to "req-1", "Cache-Control" to "no-store"),
            contentType = "application/json",
            body = body,
        )
}
