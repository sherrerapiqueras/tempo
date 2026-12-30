package com.mandrecode.tempo.infrastructure.cloud

import com.mandrecode.tempo.features.cloud.domain.model.CloudLogSanitizer
import com.mandrecode.tempo.features.cloud.domain.model.CloudNetworkActivityEntry
import com.mandrecode.tempo.features.cloud.domain.repository.CloudActivityLogStore
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Clock

/**
 * OkHttp interceptor capturing strictly sanitized HTTP metadata for Tempo's activity log (#697).
 *
 * Security invariants:
 * - Never reads `Authorization`, `Cookie`, or any header except `Content-Length` and `X-Request-Id`.
 * - Never reads, peeks, or buffers request or response bodies.
 * - Sanitizes method, path, correlation ID, and error summary before storing.
 */
@Singleton
class CloudNetworkActivityInterceptor internal constructor(
    private val activityLogStore: CloudActivityLogStore,
    private val clock: Clock = Clock.System,
) : Interceptor {
    @Inject
    constructor(
        activityLogStore: CloudActivityLogStore,
    ) : this(
        activityLogStore = activityLogStore,
        clock = Clock.System,
    )

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val method = CloudLogSanitizer.sanitizeMethod(request.method)
        val sanitizedPath = CloudLogSanitizer.sanitizePath(request.url.encodedPath)
        val (operation, direction) = CloudLogSanitizer.classifyOperation(method, sanitizedPath)
        val requestBytes = runCatching { request.body?.contentLength()?.takeIf { it >= 0L } }.getOrNull()
        val startNanos = System.nanoTime()
        val startTime = clock.now()

        return try {
            val response = chain.proceed(request)
            val durationMs = ((System.nanoTime() - startNanos) / NANOS_PER_MILLISECOND).coerceAtLeast(0L)
            val responseBytes =
                response.header(HEADER_CONTENT_LENGTH)?.toLongOrNull()?.takeIf { it >= 0L }
                    ?: runCatching { response.body.contentLength().takeIf { it >= 0L } }.getOrNull()
            val correlationId = CloudLogSanitizer.sanitizeCorrelationId(response.header(HEADER_REQUEST_ID))
            activityLogStore.recordNetworkActivity(
                CloudNetworkActivityEntry(
                    id = UUID.randomUUID().toString(),
                    timestamp = startTime,
                    operation = operation,
                    direction = direction,
                    method = method,
                    sanitizedPath = sanitizedPath,
                    statusCode = response.code,
                    outcome = CloudLogSanitizer.classifyOutcome(response.code),
                    durationMs = durationMs,
                    requestBytes = requestBytes,
                    responseBytes = responseBytes,
                    correlationId = correlationId,
                    errorSummary = null,
                ),
            )
            response
        } catch (ioError: IOException) {
            val durationMs = ((System.nanoTime() - startNanos) / NANOS_PER_MILLISECOND).coerceAtLeast(0L)
            activityLogStore.recordNetworkActivity(
                CloudNetworkActivityEntry(
                    id = UUID.randomUUID().toString(),
                    timestamp = startTime,
                    operation = operation,
                    direction = direction,
                    method = method,
                    sanitizedPath = sanitizedPath,
                    statusCode = null,
                    outcome = CloudLogSanitizer.classifyOutcome(null),
                    durationMs = durationMs,
                    requestBytes = requestBytes,
                    responseBytes = null,
                    correlationId = null,
                    errorSummary = ioError::class.simpleName ?: "IOException",
                ),
            )
            throw ioError
        }
    }

    companion object {
        private const val NANOS_PER_MILLISECOND = 1_000_000L
        private const val HEADER_CONTENT_LENGTH = "Content-Length"
        private const val HEADER_REQUEST_ID = "X-Request-Id"
    }
}
