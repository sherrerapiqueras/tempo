package com.mandrecode.tempo.features.sync.data.remote

import com.mandrecode.tempo.BuildConfig
import com.mandrecode.tempo.core.di.CloudApiBaseUrl
import com.mandrecode.tempo.features.cloud.data.remote.ProblemDetailsDto
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.isSuccess
import io.ktor.util.network.UnresolvedAddressException
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** Errors returned by [SyncApiClient]. */
sealed class SyncApiError {
    data object Disabled : SyncApiError()

    data object Unauthorized : SyncApiError()

    data object CursorExpired : SyncApiError()

    data object Conflict : SyncApiError()

    data object Forbidden : SyncApiError()

    data class RateLimited(
        val retryAfterSeconds: Long? = null,
    ) : SyncApiError()

    data class InvalidRequest(
        val code: String? = null,
    ) : SyncApiError()

    data class ServerError(
        val statusCode: Int,
        val code: String? = null,
        val retryable: Boolean = true,
    ) : SyncApiError()

    data object NetworkError : SyncApiError()
}

sealed interface SyncApiResult<out T> {
    data class Success<out T>(
        val data: T,
    ) : SyncApiResult<T>

    data class Failure(
        val error: SyncApiError,
    ) : SyncApiResult<Nothing>
}

/**
 * Ktor HTTP client for `GET /v1/sync/pull` and `POST /v1/sync/push` (#294).
 *
 * Uses [pushRaw] so retries send byte-identical JSON payloads matching the server's canonical
 * idempotency hash (`sha256(canonicalizeJson(rawBody))`). Enforces `https://` in non-debug builds
 * and returns [SyncApiError.Disabled] without network activity when [baseUrl] is blank.
 */
@Singleton
class SyncApiClient internal constructor(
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

    suspend fun pull(
        accessToken: String,
        cursor: String?,
        limit: Int = DEFAULT_PULL_LIMIT,
        fullResync: Boolean = false,
    ): SyncApiResult<SyncPullResponseDto> =
        executeRequest {
            val response =
                httpClient.get("$normalizedBaseUrl$PULL_PATH") {
                    header(HttpHeaders.Authorization, "$BEARER_PREFIX$accessToken")
                    parameter("limit", limit)
                    if (fullResync) {
                        parameter("fullResync", true)
                    } else if (!cursor.isNullOrBlank()) {
                        parameter("cursor", cursor)
                    }
                }
            parseJsonResponse(response) { text ->
                json.decodeFromString(SyncPullResponseDto.serializer(), text)
            }
        }

    suspend fun pushRaw(
        accessToken: String,
        rawRequestBodyJson: String,
    ): SyncApiResult<SyncPushResponseDto> =
        executeRequest {
            val response =
                httpClient.post("$normalizedBaseUrl$PUSH_PATH") {
                    header(HttpHeaders.Authorization, "$BEARER_PREFIX$accessToken")
                    setBody(TextContent(rawRequestBodyJson, ContentType.Application.Json))
                }
            parseJsonResponse(response) { text ->
                json.decodeFromString(SyncPushResponseDto.serializer(), text)
            }
        }

    private suspend fun <T> parseJsonResponse(
        response: HttpResponse,
        decode: (String) -> T,
    ): SyncApiResult<T> =
        if (response.status.isSuccess()) {
            val body = readTextCapped(response.bodyAsChannel(), MAX_RESPONSE_BODY_BYTES, response)
            if (body.isNullOrBlank()) {
                SyncApiResult.Failure(SyncApiError.ServerError(MALFORMED_RESPONSE_STATUS, retryable = true))
            } else {
                try {
                    SyncApiResult.Success(decode(body))
                } catch (_: SerializationException) {
                    SyncApiResult.Failure(SyncApiError.ServerError(MALFORMED_RESPONSE_STATUS, retryable = false))
                } catch (_: IllegalArgumentException) {
                    SyncApiResult.Failure(SyncApiError.ServerError(MALFORMED_RESPONSE_STATUS, retryable = false))
                }
            }
        } else {
            SyncApiResult.Failure(mapError(response, json))
        }

    private suspend fun <T> executeRequest(block: suspend () -> SyncApiResult<T>): SyncApiResult<T> {
        if (normalizedBaseUrl.isEmpty()) {
            return SyncApiResult.Failure(SyncApiError.Disabled)
        }
        return try {
            block()
        } catch (_: HttpRequestTimeoutException) {
            SyncApiResult.Failure(SyncApiError.NetworkError)
        } catch (_: UnresolvedAddressException) {
            SyncApiResult.Failure(SyncApiError.NetworkError)
        } catch (_: IOException) {
            SyncApiResult.Failure(SyncApiError.NetworkError)
        }
    }

    companion object {
        const val PULL_PATH = "/v1/sync/pull"
        const val PUSH_PATH = "/v1/sync/push"
        const val DEFAULT_PULL_LIMIT = 100
        internal const val MAX_RESPONSE_BODY_BYTES = 16 * 1024 * 1024
        internal const val MAX_PROBLEM_BODY_BYTES = 64 * 1024
        private const val HTTPS_PREFIX = "https://"
        private const val BEARER_PREFIX = "Bearer "
    }
}

private const val READ_CHUNK_BYTES = 8 * 1024
private val PROBLEM_JSON_CONTENT_TYPE = ContentType("application", "problem+json")
private const val MALFORMED_RESPONSE_STATUS = 502
private const val CODE_SYNC_CURSOR_EXPIRED = "SYNC_CURSOR_EXPIRED"
private const val CODE_UNAUTHORIZED = "UNAUTHORIZED"
private const val CODE_FORBIDDEN = "FORBIDDEN"
private const val CODE_CONFLICT = "CONFLICT"
private const val CODE_RATE_LIMITED = "RATE_LIMITED"
private const val CODE_INVALID_REQUEST = "INVALID_REQUEST"
private const val CODE_VALIDATION_FAILED = "VALIDATION_FAILED"
private const val CODE_INBOX_NOT_SHAREABLE = "INBOX_NOT_SHAREABLE"
private const val CODE_SERVICE_UNAVAILABLE = "SERVICE_UNAVAILABLE"
private const val HTTP_SERVER_ERROR_MIN = 500
private val INVALID_REQUEST_CODES =
    setOf(CODE_INVALID_REQUEST, CODE_VALIDATION_FAILED, CODE_INBOX_NOT_SHAREABLE)

private suspend fun mapError(
    response: HttpResponse,
    json: Json,
): SyncApiError {
    val problem = parseProblemDetails(response, json)
    val status = response.status
    val code = problem?.code
    return mapClientError(response, status, code) ?: mapServerOrFallback(status, problem)
}

private fun mapClientError(
    response: HttpResponse,
    status: HttpStatusCode,
    code: String?,
): SyncApiError? = mapAuthOrCursorError(status, code) ?: mapConflictOrRateLimitError(response, status, code)

private fun mapAuthOrCursorError(
    status: HttpStatusCode,
    code: String?,
): SyncApiError? =
    when {
        status == HttpStatusCode.Unauthorized || code == CODE_UNAUTHORIZED -> SyncApiError.Unauthorized
        status == HttpStatusCode.Gone || code == CODE_SYNC_CURSOR_EXPIRED -> SyncApiError.CursorExpired
        status == HttpStatusCode.Forbidden || code == CODE_FORBIDDEN -> SyncApiError.Forbidden
        else -> null
    }

private fun mapConflictOrRateLimitError(
    response: HttpResponse,
    status: HttpStatusCode,
    code: String?,
): SyncApiError? =
    when {
        status == HttpStatusCode.TooManyRequests || code == CODE_RATE_LIMITED -> {
            val retryAfter = response.headers[HttpHeaders.RetryAfter]?.trim()?.toLongOrNull()
            SyncApiError.RateLimited(retryAfterSeconds = retryAfter)
        }

        status == HttpStatusCode.Conflict || code == CODE_CONFLICT -> {
            SyncApiError.Conflict
        }

        status == HttpStatusCode.BadRequest ||
            status == HttpStatusCode.UnprocessableEntity ||
            code in INVALID_REQUEST_CODES -> {
            SyncApiError.InvalidRequest(code = code)
        }

        else -> {
            null
        }
    }

private fun mapServerOrFallback(
    status: HttpStatusCode,
    problem: ProblemDetailsDto?,
): SyncApiError {
    val isServerError = problem?.code == CODE_SERVICE_UNAVAILABLE || status.value >= HTTP_SERVER_ERROR_MIN
    return SyncApiError.ServerError(
        statusCode = status.value,
        code = problem?.code,
        retryable = problem?.retryable ?: isServerError,
    )
}

private suspend fun parseProblemDetails(
    response: HttpResponse,
    json: Json,
): ProblemDetailsDto? {
    val contentType = response.contentTypeOrNull()
    val isJson =
        contentType != null &&
            (contentType.match(ContentType.Application.Json) || contentType.match(PROBLEM_JSON_CONTENT_TYPE))
    return if (!isJson) {
        null
    } else {
        try {
            val text = readTextCapped(response.bodyAsChannel(), SyncApiClient.MAX_PROBLEM_BODY_BYTES, response)
            if (text.isNullOrBlank()) null else json.decodeFromString<ProblemDetailsDto>(text)
        } catch (_: SerializationException) {
            null
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

private fun HttpResponse.contentTypeOrNull(): ContentType? =
    headers[HttpHeaders.ContentType]?.let { runCatching { ContentType.parse(it) }.getOrNull() }

private suspend fun readTextCapped(
    channel: ByteReadChannel,
    maxBytes: Int,
    response: HttpResponse,
): String? {
    val contentLength = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
    val initialCapacity =
        contentLength
            ?.takeIf { it > 0L }
            ?.coerceAtMost(maxBytes.toLong())
            ?.toInt()
            ?: minOf(READ_CHUNK_BYTES, maxBytes)
    val output = ByteArrayOutputStream(initialCapacity)
    val chunk = ByteArray(READ_CHUNK_BYTES)
    var totalRead = 0
    var done = false
    var exceeded = false
    while (!done && totalRead <= maxBytes) {
        val toRead = minOf(chunk.size, (maxBytes + 1) - totalRead)
        val read = channel.readAvailable(chunk, 0, toRead)
        when {
            read < 0 || (read == 0 && channel.isClosedForRead) -> {
                done = true
            }

            read == 0 -> {
                Unit
            }

            totalRead + read > maxBytes -> {
                channel.cancel(null)
                exceeded = true
                done = true
            }

            else -> {
                totalRead += read
                output.write(chunk, 0, read)
            }
        }
    }
    return if (exceeded) null else output.toByteArray().decodeToString()
}
