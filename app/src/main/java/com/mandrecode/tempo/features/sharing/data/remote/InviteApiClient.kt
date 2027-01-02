package com.mandrecode.tempo.features.sharing.data.remote

import com.mandrecode.tempo.BuildConfig
import com.mandrecode.tempo.core.di.CloudApiBaseUrl
import com.mandrecode.tempo.features.cloud.data.remote.ProblemDetailsDto
import com.mandrecode.tempo.features.sharing.domain.model.SharingError
import com.mandrecode.tempo.features.sharing.domain.model.SharingResult
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import io.ktor.util.network.UnresolvedAddressException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Ktor HTTP client for the 5 category invite endpoints defined in `api/openapi.yaml` (#299).
 *
 * Enforces `https://` in non-debug builds, returns [SharingError.Disabled] without network
 * activity when [baseUrl] is blank, and omits `Authorization` on [previewInvite].
 */
@Singleton
class InviteApiClient internal constructor(
    private val httpClient: HttpClient,
    baseUrl: String,
    requireHttps: Boolean,
) {
    @Inject
    constructor(
        httpClient: HttpClient,
        @CloudApiBaseUrl baseUrl: String,
    ) : this(
        httpClient = httpClient,
        baseUrl = baseUrl,
        requireHttps = !BuildConfig.DEBUG,
    )

    private val normalizedBaseUrl: String = baseUrl.trim().trimEnd('/')

    private val json =
        Json {
            ignoreUnknownKeys = true
            isLenient = false
        }

    init {
        require(
            !requireHttps ||
                normalizedBaseUrl.isEmpty() ||
                normalizedBaseUrl.startsWith(HTTPS_PREFIX, ignoreCase = true),
        ) {
            "Cloud API base URL must use https:// in non-debug builds"
        }
    }

    suspend fun createInvite(
        accessToken: String,
        categoryUid: String,
        request: CreateCategoryInviteRequestDto,
    ): SharingResult<CategoryInviteCreatedResponseDto> =
        executeRequest {
            val encodedCategoryUid = categoryUid.encodeURLPathPart()
            val response =
                httpClient.post("$normalizedBaseUrl/v1/categories/$encodedCategoryUid/invites") {
                    header(HttpHeaders.Authorization, "$BEARER_PREFIX$accessToken")
                    setBody(
                        TextContent(
                            json.encodeToString(CreateCategoryInviteRequestDto.serializer(), request),
                            ContentType.Application.Json,
                        ),
                    )
                }
            parseJsonResponse(response) { text ->
                json.decodeFromString(CategoryInviteCreatedResponseDto.serializer(), text)
            }
        }

    suspend fun listInvites(
        accessToken: String,
        categoryUid: String,
    ): SharingResult<CategoryInviteListResponseDto> =
        executeRequest {
            val encodedCategoryUid = categoryUid.encodeURLPathPart()
            val response =
                httpClient.get("$normalizedBaseUrl/v1/categories/$encodedCategoryUid/invites") {
                    header(HttpHeaders.Authorization, "$BEARER_PREFIX$accessToken")
                }
            parseJsonResponse(response) { text ->
                json.decodeFromString(CategoryInviteListResponseDto.serializer(), text)
            }
        }

    suspend fun revokeInvite(
        accessToken: String,
        categoryUid: String,
        inviteId: String,
    ): SharingResult<Unit> =
        executeRequest {
            val encodedCategoryUid = categoryUid.encodeURLPathPart()
            val encodedInviteId = inviteId.encodeURLPathPart()
            val response =
                httpClient.delete("$normalizedBaseUrl/v1/categories/$encodedCategoryUid/invites/$encodedInviteId") {
                    header(HttpHeaders.Authorization, "$BEARER_PREFIX$accessToken")
                }
            parseUnitResponse(response)
        }

    suspend fun previewInvite(request: InviteTokenRequestDto): SharingResult<InvitePreviewResponseDto> =
        executeRequest {
            val response =
                httpClient.post("$normalizedBaseUrl/v1/invites/preview") {
                    setBody(
                        TextContent(
                            json.encodeToString(InviteTokenRequestDto.serializer(), request),
                            ContentType.Application.Json,
                        ),
                    )
                }
            parseJsonResponse(response) { text ->
                json.decodeFromString(InvitePreviewResponseDto.serializer(), text)
            }
        }

    suspend fun redeemInvite(
        accessToken: String,
        request: InviteTokenRequestDto,
    ): SharingResult<InviteRedeemResponseDto> =
        executeRequest {
            val response =
                httpClient.post("$normalizedBaseUrl/v1/invites/redeem") {
                    header(HttpHeaders.Authorization, "$BEARER_PREFIX$accessToken")
                    setBody(
                        TextContent(
                            json.encodeToString(InviteTokenRequestDto.serializer(), request),
                            ContentType.Application.Json,
                        ),
                    )
                }
            parseJsonResponse(response) { text ->
                json.decodeFromString(InviteRedeemResponseDto.serializer(), text)
            }
        }

    private suspend fun <T> parseJsonResponse(
        response: HttpResponse,
        decode: (String) -> T,
    ): SharingResult<T> =
        if (response.status.isSuccess()) {
            val body = response.bodyAsText()
            try {
                SharingResult.Success(decode(body))
            } catch (_: SerializationException) {
                SharingResult.Failure(SharingError.ServerError(MALFORMED_RESPONSE_STATUS, retryable = false))
            } catch (_: IllegalArgumentException) {
                SharingResult.Failure(SharingError.ServerError(MALFORMED_RESPONSE_STATUS, retryable = false))
            }
        } else {
            SharingResult.Failure(mapError(response))
        }

    private suspend fun parseUnitResponse(response: HttpResponse): SharingResult<Unit> =
        if (response.status.isSuccess()) {
            SharingResult.Success(Unit)
        } else {
            SharingResult.Failure(mapError(response))
        }

    private suspend fun mapError(response: HttpResponse): SharingError {
        val problem =
            try {
                json.decodeFromString(ProblemDetailsDto.serializer(), response.bodyAsText())
            } catch (_: SerializationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        return when (response.status) {
            HttpStatusCode.Unauthorized -> {
                SharingError.SessionRevoked
            }

            HttpStatusCode.Forbidden -> {
                SharingError.Forbidden
            }

            HttpStatusCode.NotFound -> {
                SharingError.NotFound
            }

            HttpStatusCode.Conflict -> {
                SharingError.Conflict
            }

            HttpStatusCode.TooManyRequests -> {
                SharingError.RateLimited(
                    retryAfterSeconds = response.headers[HttpHeaders.RetryAfter]?.toLongOrNull(),
                )
            }

            HttpStatusCode.UnprocessableEntity -> {
                if (problem?.code == CODE_INBOX_NOT_SHAREABLE) {
                    SharingError.InboxNotShareable
                } else {
                    SharingError.ValidationFailed(problem?.code)
                }
            }

            HttpStatusCode.BadRequest -> {
                SharingError.ValidationFailed(problem?.code)
            }

            else -> {
                SharingError.ServerError(
                    statusCode = response.status.value,
                    code = problem?.code,
                    retryable = problem?.retryable ?: (response.status.value >= SERVER_ERROR_THRESHOLD),
                )
            }
        }
    }

    private suspend fun <T> executeRequest(block: suspend () -> SharingResult<T>): SharingResult<T> {
        if (normalizedBaseUrl.isEmpty()) {
            return SharingResult.Failure(SharingError.Disabled)
        }
        return try {
            block()
        } catch (_: HttpRequestTimeoutException) {
            SharingResult.Failure(SharingError.NetworkError)
        } catch (_: UnresolvedAddressException) {
            SharingResult.Failure(SharingError.NetworkError)
        } catch (_: IOException) {
            SharingResult.Failure(SharingError.NetworkError)
        }
    }

    private companion object {
        const val HTTPS_PREFIX = "https://"
        const val BEARER_PREFIX = "Bearer "
        const val CODE_INBOX_NOT_SHAREABLE = "INBOX_NOT_SHAREABLE"
        const val MALFORMED_RESPONSE_STATUS = 502
        const val SERVER_ERROR_THRESHOLD = 500
    }
}
