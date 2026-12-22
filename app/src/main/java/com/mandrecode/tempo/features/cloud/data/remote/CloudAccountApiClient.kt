package com.mandrecode.tempo.features.cloud.data.remote

import com.mandrecode.tempo.core.di.CloudApiBaseUrl
import com.mandrecode.tempo.features.cloud.data.mapper.toCredential
import com.mandrecode.tempo.features.cloud.data.mapper.toDomain
import com.mandrecode.tempo.features.cloud.domain.model.CloudCredential
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import io.ktor.client.HttpClient
import io.ktor.client.call.body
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
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess
import io.ktor.serialization.ContentConvertException
import io.ktor.util.network.UnresolvedAddressException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Ktor HTTP client for the anonymous cloud account endpoints (#290).
 *
 * Performs zero network calls when [baseUrl] is blank. Branches strictly on HTTP status and
 * RFC 9457 `ProblemDetails.code`, never exposing raw error details or tokens.
 */
@Singleton
class CloudAccountApiClient
    @Inject
    constructor(
        private val httpClient: HttpClient,
        @param:CloudApiBaseUrl private val baseUrl: String,
    ) {
        private val normalizedBaseUrl: String = baseUrl.trim().trimEnd('/')

        private val json =
            Json {
                ignoreUnknownKeys = true
                isLenient = true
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
                    CloudResult.Failure(mapError(response))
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
                    CloudResult.Failure(mapError(response))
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
                    CloudResult.Failure(mapError(response))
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
                    CloudResult.Failure(mapError(response))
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
            } catch (_: SerializationException) {
                CloudResult.Failure(CloudError.ServerError(statusCode = MALFORMED_RESPONSE_STATUS))
            } catch (_: IllegalArgumentException) {
                CloudResult.Failure(CloudError.ServerError(statusCode = MALFORMED_RESPONSE_STATUS))
            }
        }

        private suspend fun mapError(response: HttpResponse): CloudError {
            val problem = parseProblemDetails(response)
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

                else -> {
                    CloudError.ServerError(
                        statusCode = status.value,
                        code = problem?.code,
                    )
                }
            }
        }

        private suspend fun parseProblemDetails(response: HttpResponse): ProblemDetailsDto? =
            runCatching {
                val bodyText = response.bodyAsText()
                if (bodyText.isBlank()) null else json.decodeFromString<ProblemDetailsDto>(bodyText)
            }.getOrNull()

        companion object {
            const val ACCOUNTS_PATH = "/v1/accounts"
            const val REFRESH_PATH = "/v1/auth/refresh"
            const val DEVICES_PATH = "/v1/account/devices"
            private const val BEARER_PREFIX = "Bearer "
            private const val EMPTY_JSON_OBJECT = "{}"
            private const val MALFORMED_RESPONSE_STATUS = 502
            private const val CODE_UNAUTHORIZED = "UNAUTHORIZED"
            private const val CODE_RATE_LIMITED = "RATE_LIMITED"
            private const val CODE_NOT_FOUND = "NOT_FOUND"
            private const val CODE_INVALID_REQUEST = "INVALID_REQUEST"
        }
    }
