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
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SharingClientContractTest {
    private val validator = OpenApiContractValidator.loadDefault()
    private val categoryUid = "550e8400-e29b-41d4-a716-446655440000"
    private val memberId = "33333333-3333-4333-8333-333333333333"
    private val inboxUid = "00000000-0000-4000-8000-000000000001"

    @Test
    fun givenShareListPatchRequests_whenCalled_thenConformToOpenApi() =
        runTest {
            val captured = mutableListOf<HttpRequestSnapshot>()
            val shareBody =
                """{"categoryUid":"$categoryUid","name":"Groceries","color":"#4CAF50","icon":"cart","role":"OWNER","version":1,"rank":"a0","sharedAt":"2026-07-20T09:15:00Z","memberCount":1}"""
            val shareClient = mockClient(shareBody, HttpStatusCode.OK, captured)
            val shareRes =
                shareClient.shareCategory(
                    "tok",
                    categoryUid,
                    ShareCategoryRequestDto(
                        name = "Groceries",
                        color = "#4CAF50",
                        icon = "cart",
                        sectionsEnabled = true,
                    ),
                )
            assertThat(shareRes).isInstanceOf(SharingResult.Success::class.java)
            validator.assertValidRequest("/v1/categories/{categoryUid}/share", captured.single())
            validator.assertValidResponse("/v1/categories/{categoryUid}/share", "POST", jsonResponse(200, shareBody))

            val membersBody =
                """{"categoryUid":"$categoryUid","members":[{"accountId":"$memberId","role":"EDITOR","joinedAt":"2026-07-20T09:20:00Z","isCurrent":false}]}"""
            val membersClient = mockClient(membersBody, HttpStatusCode.OK, captured)
            val membersRes = membersClient.listMembers("tok", categoryUid)
            assertThat(membersRes).isInstanceOf(SharingResult.Success::class.java)
            validator.assertValidResponse("/v1/categories/{categoryUid}/members", "GET", jsonResponse(200, membersBody))

            val patchBody =
                """{"accountId":"$memberId","role":"VIEWER","joinedAt":"2026-07-20T09:20:00Z","isCurrent":false}"""
            val patchClient = mockClient(patchBody, HttpStatusCode.OK, captured)
            val patchRes =
                patchClient.updateMemberRole("tok", categoryUid, memberId, UpdateMemberRoleRequestDto("VIEWER"))
            assertThat(patchRes).isInstanceOf(SharingResult.Success::class.java)
            validator.assertValidRequest("/v1/categories/{categoryUid}/members/{accountId}", captured.last())
            validator.assertValidResponse(
                "/v1/categories/{categoryUid}/members/{accountId}",
                "PATCH",
                jsonResponse(200, patchBody),
            )
        }

    @Test
    fun givenNoContentAndErrorResponses_whenCalled_thenMappedCorrectly() =
        runTest {
            val captured = mutableListOf<HttpRequestSnapshot>()
            val noContent = mockClient("", HttpStatusCode.NoContent, captured)
            assertThat(noContent.removeMember("tok", categoryUid, memberId))
                .isEqualTo(SharingResult.Success(Unit))
            assertThat(noContent.leaveCategory("tok", categoryUid)).isEqualTo(SharingResult.Success(Unit))
            assertThat(noContent.unshareCategory("tok", categoryUid)).isEqualTo(SharingResult.Success(Unit))

            val inboxProblem =
                """{"type":"https://tempo.mandrecode.com/errors/inbox-not-shareable","title":"Inbox Not Shareable","status":422,"detail":"Inbox cannot be shared.","instance":"/v1/categories/$inboxUid/share","code":"INBOX_NOT_SHAREABLE","retryable":false,"correlationId":"req-1"}"""
            val inboxClient = mockClient(inboxProblem, HttpStatusCode.UnprocessableEntity, captured)
            assertThat(inboxClient.shareCategory("tok", inboxUid, ShareCategoryRequestDto("Inbox")))
                .isEqualTo(SharingResult.Failure(SharingError.InboxNotShareable))

            val disabled = SharingApiClient(HttpClient(MockEngine { error("No network") }), "", requireHttps = true)
            assertThat(disabled.listMembers("tok", categoryUid))
                .isEqualTo(SharingResult.Failure(SharingError.Disabled))

            val forbidden = mockClient("{}", HttpStatusCode.Forbidden, captured)
            assertThat(forbidden.unshareCategory("tok", categoryUid))
                .isEqualTo(SharingResult.Failure(SharingError.Forbidden))

            val notFound = mockClient("{}", HttpStatusCode.NotFound, captured)
            assertThat(notFound.listMembers("tok", categoryUid))
                .isEqualTo(SharingResult.Failure(SharingError.NotFound))

            val conflict = mockClient("{}", HttpStatusCode.Conflict, captured)
            assertThat(conflict.leaveCategory("tok", categoryUid))
                .isEqualTo(SharingResult.Failure(SharingError.Conflict))

            val unauthorized = mockClient("{}", HttpStatusCode.Unauthorized, captured)
            assertThat(unauthorized.listMembers("tok", categoryUid))
                .isEqualTo(SharingResult.Failure(SharingError.SessionRevoked))

            val rateLimited =
                mockClient("{}", HttpStatusCode.TooManyRequests, captured, extraHeaders = mapOf("Retry-After" to "15"))
            assertThat(rateLimited.listMembers("tok", categoryUid))
                .isEqualTo(SharingResult.Failure(SharingError.RateLimited(15)))

            val serverError = mockClient("{}", HttpStatusCode.InternalServerError, captured)
            assertThat(serverError.listMembers("tok", categoryUid))
                .isEqualTo(SharingResult.Failure(SharingError.ServerError(500, null, retryable = true)))
        }

    @Test
    fun givenBadRequestMalformedAndNetworkErrors_whenCalled_thenMappedCorrectly() =
        runTest {
            val captured = mutableListOf<HttpRequestSnapshot>()
            val badRequest =
                mockClient(problemJson(400, "INVALID"), HttpStatusCode.BadRequest, captured)
            assertThat(badRequest.shareCategory("tok", categoryUid, ShareCategoryRequestDto("X")))
                .isEqualTo(SharingResult.Failure(SharingError.ValidationFailed("INVALID")))

            val unprocessable =
                mockClient(problemJson(422, "LIMIT"), HttpStatusCode.UnprocessableEntity, captured)
            assertThat(unprocessable.shareCategory("tok", categoryUid, ShareCategoryRequestDto("X")))
                .isEqualTo(SharingResult.Failure(SharingError.ValidationFailed("LIMIT")))

            val malformed = mockClient("{not-json", HttpStatusCode.OK, captured)
            assertThat(malformed.listMembers("tok", categoryUid))
                .isEqualTo(SharingResult.Failure(SharingError.ServerError(502, retryable = false)))

            val ioFailure =
                SharingApiClient(
                    HttpClient(MockEngine { throw java.io.IOException("boom") }),
                    "https://api.tempo.test",
                    requireHttps = true,
                )
            assertThat(ioFailure.listMembers("tok", categoryUid))
                .isEqualTo(SharingResult.Failure(SharingError.NetworkError))

            val rejectedHttp =
                runCatching {
                    SharingApiClient(
                        HttpClient(MockEngine { error("No network") }),
                        "http://api.tempo.test",
                        requireHttps = true,
                    )
                }
            assertThat(rejectedHttp.exceptionOrNull()).isInstanceOf(IllegalArgumentException::class.java)
        }

    private fun problemJson(
        status: Int,
        code: String,
    ): String =
        """{"type":"about:blank","title":"Error","status":$status,"detail":"bad",""" +
            """"instance":"/","code":"$code","retryable":false,"correlationId":"r"}"""

    private fun jsonResponse(
        status: Int,
        body: String,
    ) = HttpResponseSnapshot(
        status = status,
        headers = mapOf("X-Request-Id" to "req-1", "Cache-Control" to "no-store"),
        contentType = "application/json",
        body = body,
    )

    private fun mockClient(
        responseBody: String,
        status: HttpStatusCode,
        captured: MutableList<HttpRequestSnapshot>,
        extraHeaders: Map<String, String> = emptyMap(),
    ): SharingApiClient {
        val engine =
            MockEngine { request ->
                captured += request.toSnapshot()
                respond(
                    content = responseBody,
                    status = status,
                    headers =
                        headersOf(
                            *buildList {
                                add(HttpHeaders.ContentType to listOf("application/json"))
                                add("X-Request-Id" to listOf("req-1"))
                                add("Cache-Control" to listOf("no-store"))
                                extraHeaders.forEach { (k, v) -> add(k to listOf(v)) }
                            }.toTypedArray(),
                        ),
                )
            }
        return SharingApiClient(HttpClient(engine), "https://api.tempo.test", requireHttps = true)
    }

    private suspend fun HttpRequestData.toSnapshot(): HttpRequestSnapshot {
        val textBody = (body as? TextContent)?.text ?: body.toByteArray().decodeToString().ifEmpty { null }
        return HttpRequestSnapshot(
            method = method.value,
            path = url.encodedPath,
            headers = headers.entries().associate { (name, values) -> name to values.joinToString(",") },
            contentType = body.contentType?.toString(),
            body = textBody,
        )
    }
}
