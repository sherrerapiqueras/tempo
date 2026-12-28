package com.mandrecode.tempo.features.cloud.data.remote

import com.mandrecode.tempo.BuildConfig
import com.mandrecode.tempo.core.di.CloudApiBaseUrl
import com.mandrecode.tempo.features.cloud.data.mapper.toCredential
import com.mandrecode.tempo.features.cloud.data.mapper.toDomain
import com.mandrecode.tempo.features.cloud.domain.model.AccountLinkResult
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccountSummary
import com.mandrecode.tempo.features.cloud.domain.model.CloudCredential
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.model.IdentityProvider
import com.mandrecode.tempo.features.cloud.domain.model.LinkOutcome
import io.ktor.client.HttpClient
import io.ktor.client.call.NoTransformationFoundException
import io.ktor.client.call.body
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import io.ktor.serialization.ContentConvertException
import io.ktor.util.network.UnresolvedAddressException
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Ktor HTTP client for the anonymous cloud account endpoints (#290, #292).
 *
 * Performs zero network calls when [baseUrl] is blank. Enforces `https://` for non-blank base URLs
 * when `!BuildConfig.DEBUG`. Branches strictly on HTTP status and RFC 9457 `ProblemDetails.code`,
 * never exposing raw error details or tokens.
 */
@Singleton
class CloudAccountApiClient internal constructor(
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

    suspend fun createAccount(): CloudResult<CloudCredential> =
        executeRequest {
            val response =
                httpClient.post("$normalizedBaseUrl$ACCOUNTS_PATH") {
                    contentType(ContentType.Application.Json)
                    setBody(EMPTY_JSON_OBJECT)
                }
            if (response.status.isSuccess()) {
                CloudResult.Success(response.body<AuthTokenResponseDto>().toCredential())
            } else {
                CloudResult.Failure(mapError(response, json))
            }
        }

    suspend fun refresh(refreshToken: String): CloudResult<CloudCredential> =
        executeRequest {
            val response =
                httpClient.post("$normalizedBaseUrl$REFRESH_PATH") {
                    contentType(ContentType.Application.Json)
                    setBody(RefreshTokenRequestDto(refreshToken = refreshToken))
                }
            if (response.status.isSuccess()) {
                CloudResult.Success(response.body<AuthTokenResponseDto>().toCredential())
            } else {
                CloudResult.Failure(mapError(response, json))
            }
        }

    suspend fun getAccountSummary(accessToken: String): CloudResult<CloudAccountSummary> =
        executeRequest {
            val response =
                httpClient.get("$normalizedBaseUrl$ACCOUNT_PATH") {
                    header(HttpHeaders.Authorization, "$BEARER_PREFIX$accessToken")
                }
            if (response.status.isSuccess()) {
                CloudResult.Success(response.body<AccountSummaryResponseDto>().toDomain())
            } else {
                CloudResult.Failure(mapError(response, json))
            }
        }

    suspend fun linkIdentity(
        accessToken: String,
        provider: IdentityProvider,
        idToken: String,
        confirmMerge: Boolean = false,
        nonce: String? = null,
    ): CloudResult<AccountLinkResult> =
        executeRequest {
            val response =
                httpClient.post("$normalizedBaseUrl$ACCOUNT_LINK_PATH") {
                    header(HttpHeaders.Authorization, "$BEARER_PREFIX$accessToken")
                    contentType(ContentType.Application.Json)
                    setBody(
                        LinkIdentityRequestDto(
                            provider = provider.wireName,
                            idToken = idToken,
                            confirmMerge = confirmMerge,
                            nonce = nonce?.trim()?.takeIf { it.isNotEmpty() },
                        ),
                    )
                }
            parseLinkResponse(response, json)
        }

    suspend fun signIn(
        provider: IdentityProvider,
        idToken: String,
        nonce: String? = null,
    ): CloudResult<CloudCredential> =
        executeRequest {
            val response =
                httpClient.post("$normalizedBaseUrl$SIGN_IN_PATH") {
                    contentType(ContentType.Application.Json)
                    setBody(
                        SignInRequestDto(
                            provider = provider.wireName,
                            idToken = idToken,
                            nonce = nonce?.trim()?.takeIf { it.isNotEmpty() },
                        ),
                    )
                }
            if (response.status.isSuccess()) {
                CloudResult.Success(response.body<AuthTokenResponseDto>().toCredential())
            } else {
                CloudResult.Failure(mapSignInError(response, json))
            }
        }

    suspend fun listDevices(accessToken: String): CloudResult<List<CloudDevice>> =
        executeRequest {
            val response =
                httpClient.get("$normalizedBaseUrl$DEVICES_PATH") {
                    header(HttpHeaders.Authorization, "$BEARER_PREFIX$accessToken")
                }
            if (response.status.isSuccess()) {
                val payload = response.body<DevicesListResponseDto>()
                CloudResult.Success(payload.devices.map { it.toDomain() })
            } else {
                CloudResult.Failure(mapError(response, json))
            }
        }

    suspend fun revokeDevice(
        accessToken: String,
        deviceId: String,
    ): CloudResult<Unit> =
        executeRequest {
            val encodedId = deviceId.encodeURLPathPart()
            val response =
                httpClient.delete("$normalizedBaseUrl$DEVICES_PATH/$encodedId") {
                    header(HttpHeaders.Authorization, "$BEARER_PREFIX$accessToken")
                }
            if (response.status.isSuccess()) {
                CloudResult.Success(Unit)
            } else {
                CloudResult.Failure(mapError(response, json))
            }
        }

    suspend fun exportAccountData(accessToken: String): CloudResult<String> =
        executeRequest {
            val response =
                httpClient.get("$normalizedBaseUrl$ACCOUNT_EXPORT_PATH") {
                    header(HttpHeaders.Authorization, "$BEARER_PREFIX$accessToken")
                }
            if (response.status.isSuccess()) {
                parseExportBody(response)
            } else {
                CloudResult.Failure(mapError(response, json))
            }
        }

    suspend fun deleteAccount(accessToken: String): CloudResult<Unit> =
        executeRequest {
            val response =
                httpClient.delete("$normalizedBaseUrl$ACCOUNT_PATH") {
                    header(HttpHeaders.Authorization, "$BEARER_PREFIX$accessToken")
                }
            if (response.status.isSuccess()) {
                CloudResult.Success(Unit)
            } else {
                CloudResult.Failure(mapError(response, json))
            }
        }

    private suspend fun <T> executeRequest(block: suspend () -> CloudResult<T>): CloudResult<T> {
        if (normalizedBaseUrl.isEmpty()) {
            return CloudResult.Failure(CloudError.Disabled)
        }
        return try {
            block()
        } catch (_: HttpRequestTimeoutException) {
            CloudResult.Failure(CloudError.NetworkError)
        } catch (_: UnresolvedAddressException) {
            CloudResult.Failure(CloudError.NetworkError)
        } catch (_: IOException) {
            CloudResult.Failure(CloudError.NetworkError)
        } catch (_: ContentConvertException) {
            CloudResult.Failure(CloudError.ServerError(statusCode = MALFORMED_RESPONSE_STATUS))
        } catch (_: NoTransformationFoundException) {
            CloudResult.Failure(CloudError.ServerError(statusCode = MALFORMED_RESPONSE_STATUS))
        } catch (_: SerializationException) {
            CloudResult.Failure(CloudError.ServerError(statusCode = MALFORMED_RESPONSE_STATUS))
        } catch (_: IllegalArgumentException) {
            CloudResult.Failure(CloudError.ServerError(statusCode = MALFORMED_RESPONSE_STATUS))
        }
    }

    companion object {
        const val ACCOUNTS_PATH = "/v1/accounts"
        const val ACCOUNT_PATH = "/v1/account"
        const val ACCOUNT_EXPORT_PATH = "/v1/account/export"
        const val ACCOUNT_LINK_PATH = "/v1/account/link"
        const val SIGN_IN_PATH = "/v1/auth/sign-in"
        const val REFRESH_PATH = "/v1/auth/refresh"
        const val DEVICES_PATH = "/v1/account/devices"
        internal const val MAX_PROBLEM_BODY_BYTES = 64 * 1024
        internal const val MAX_EXPORT_BODY_BYTES = 16 * 1024 * 1024
        private const val HTTPS_PREFIX = "https://"
        private const val BEARER_PREFIX = "Bearer "
        private const val EMPTY_JSON_OBJECT = "{}"
    }
}

private const val READ_CHUNK_BYTES = 8 * 1024
private val PROBLEM_JSON_CONTENT_TYPE = ContentType("application", "problem+json")
private const val MALFORMED_RESPONSE_STATUS = 502
private const val CODE_UNAUTHORIZED = "UNAUTHORIZED"
private const val CODE_RATE_LIMITED = "RATE_LIMITED"
private const val CODE_NOT_FOUND = "NOT_FOUND"
private const val CODE_INVALID_REQUEST = "INVALID_REQUEST"
private const val CODE_ACCOUNT_MERGE_REQUIRED = "ACCOUNT_MERGE_REQUIRED"
private const val CODE_SERVICE_UNAVAILABLE = "SERVICE_UNAVAILABLE"

private suspend fun parseLinkResponse(
    response: HttpResponse,
    json: Json,
): CloudResult<AccountLinkResult> =
    when {
        response.status.isSuccess() -> {
            val mapped = response.body<LinkIdentityResponseDto>().toDomain()
            if (mapped != null) {
                CloudResult.Success(mapped)
            } else {
                CloudResult.Failure(CloudError.ServerError(statusCode = MALFORMED_RESPONSE_STATUS))
            }
        }

        response.status == HttpStatusCode.Conflict -> {
            val problem = parseProblemDetails(response, json)
            if (problem?.code == CODE_ACCOUNT_MERGE_REQUIRED) {
                CloudResult.Success(AccountLinkResult(outcome = LinkOutcome.MERGE_REQUIRED))
            } else {
                CloudResult.Failure(mapProblemDetails(response, problem))
            }
        }

        else -> {
            CloudResult.Failure(mapError(response, json))
        }
    }

private suspend fun mapError(
    response: HttpResponse,
    json: Json,
): CloudError = mapProblemDetails(response, parseProblemDetails(response, json))

private suspend fun mapSignInError(
    response: HttpResponse,
    json: Json,
): CloudError {
    val problem = parseProblemDetails(response, json)
    val status = response.status
    return when {
        problem?.code == CODE_NOT_FOUND || status == HttpStatusCode.NotFound -> {
            CloudError.AccountNotFound
        }

        problem?.code == CODE_UNAUTHORIZED || status == HttpStatusCode.Unauthorized -> {
            CloudError.SignInFailed
        }

        else -> {
            mapProblemDetails(response, problem)
        }
    }
}

private fun mapProblemDetails(
    response: HttpResponse,
    problem: ProblemDetailsDto?,
): CloudError {
    val status = response.status
    return when {
        problem?.code == CODE_UNAUTHORIZED || status == HttpStatusCode.Unauthorized -> {
            CloudError.SessionRevoked
        }

        problem?.code == CODE_RATE_LIMITED || status == HttpStatusCode.TooManyRequests -> {
            val retryAfter = response.headers[HttpHeaders.RetryAfter]?.trim()?.toLongOrNull()
            CloudError.RateLimited(retryAfterSeconds = retryAfter)
        }

        problem?.code == CODE_NOT_FOUND || status == HttpStatusCode.NotFound -> {
            CloudError.DeviceNotFound
        }

        problem?.code == CODE_INVALID_REQUEST || status == HttpStatusCode.BadRequest -> {
            CloudError.InvalidRequest
        }

        problem?.code == CODE_SERVICE_UNAVAILABLE -> {
            CloudError.ProviderUnavailable
        }

        else -> {
            CloudError.ServerError(
                statusCode = status.value,
                code = problem?.code,
            )
        }
    }
}

private suspend fun parseExportBody(response: HttpResponse): CloudResult<String> {
    val contentType = response.contentType()
    if (contentType == null || !contentType.match(ContentType.Application.Json)) {
        response.bodyAsChannel().cancel(null)
        return CloudResult.Failure(CloudError.ServerError(statusCode = MALFORMED_RESPONSE_STATUS))
    }
    val body =
        readTextCapped(
            response.bodyAsChannel(),
            CloudAccountApiClient.MAX_EXPORT_BODY_BYTES,
            contentLength = response.headers["Content-Length"]?.toLongOrNull(),
        )
    return if (body.isNullOrBlank()) {
        CloudResult.Failure(CloudError.ServerError(statusCode = MALFORMED_RESPONSE_STATUS))
    } else {
        CloudResult.Success(body)
    }
}

private suspend fun parseProblemDetails(
    response: HttpResponse,
    json: Json,
): ProblemDetailsDto? =
    if (!isJsonProblemContentType(response.contentType())) {
        null
    } else {
        try {
            val bodyText =
                readTextCapped(
                    response.bodyAsChannel(),
                    CloudAccountApiClient.MAX_PROBLEM_BODY_BYTES,
                    contentLength = response.headers["Content-Length"]?.toLongOrNull(),
                )
            if (bodyText.isNullOrBlank()) null else json.decodeFromString<ProblemDetailsDto>(bodyText)
        } catch (_: SerializationException) {
            null
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

private fun isJsonProblemContentType(contentType: ContentType?): Boolean =
    contentType != null &&
        (contentType.match(ContentType.Application.Json) || contentType.match(PROBLEM_JSON_CONTENT_TYPE))

private suspend fun readTextCapped(
    channel: ByteReadChannel,
    maxBytes: Int,
    contentLength: Long? = null,
): String? {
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
