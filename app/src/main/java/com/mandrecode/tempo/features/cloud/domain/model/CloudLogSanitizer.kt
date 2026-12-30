package com.mandrecode.tempo.features.cloud.domain.model

/**
 * Strict, pure-Kotlin ingestion sanitizer for cloud network activity and internal logs (#697).
 *
 * Guarantees tokens, credentials, cookies, emails, query strings, dynamic IDs, and arbitrary
 * user content are redacted BEFORE any entry is persisted or rendered.
 */
object CloudLogSanitizer {
    private const val MAX_PATH_LENGTH = 120
    private const val MAX_METHOD_LENGTH = 10
    private const val MAX_MESSAGE_LENGTH = 240
    private const val MAX_TAG_LENGTH = 32
    private const val MAX_CORRELATION_ID_LENGTH = 64
    private const val HTTP_OK_START = 200
    private const val HTTP_OK_END = 299
    private const val HTTP_CLIENT_ERROR_START = 400
    private const val HTTP_CLIENT_ERROR_END = 499
    private const val HTTP_UNAUTHORIZED = 401
    private const val HTTP_FORBIDDEN = 403
    private const val HTTP_RATE_LIMITED = 429
    private const val HTTP_SERVER_ERROR_START = 500

    private val CORRELATION_ID_REGEX = Regex("^[A-Za-z0-9._-]{1,$MAX_CORRELATION_ID_LENGTH}$")
    private val DEVICE_ID_PATH_REGEX = Regex("^(/v1/account/devices/)[^/]+(/.*)?$")
    private val UUID_REGEX =
        Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
    private val BEARER_REGEX = Regex("(?i)(bearer|basic)\\s+[A-Za-z0-9._~+/=-]+")
    private val JWT_REGEX = Regex("eyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]+")
    private val EMAIL_REGEX = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val SECRET_KV_REGEX =
        Regex(
            """(?i)(token|secret|password|authorization|cookie|id_?token|refresh_?token|""" +
                """access_?token|api_?key|session_?id)["']?\s*[:=]\s*["']?[^\s,"'\}]+""",
        )
    private val CONTROL_CHARS_REGEX = Regex("[\\p{Cntrl}]+")
    private val MULTI_SPACE_REGEX = Regex("\\s{2,}")

    fun sanitizePath(rawPath: String): String {
        val withoutQueryOrFragment = rawPath.substringBefore('?').substringBefore('#').trim()
        val normalized =
            if (withoutQueryOrFragment.startsWith('/')) withoutQueryOrFragment else "/$withoutQueryOrFragment"
        val collapsedDevices = normalized.replace(DEVICE_ID_PATH_REGEX, "$1{id}$2")
        val redactedUuids = collapsedDevices.replace(UUID_REGEX, "{id}")
        return redactedUuids
            .replace(CONTROL_CHARS_REGEX, "")
            .take(MAX_PATH_LENGTH)
    }

    fun sanitizeMethod(rawMethod: String): String =
        rawMethod
            .trim()
            .uppercase()
            .filter { it in 'A'..'Z' }
            .take(MAX_METHOD_LENGTH)
            .ifEmpty { "UNKNOWN" }

    fun sanitizeCorrelationId(raw: String?): String? = raw?.trim()?.takeIf { CORRELATION_ID_REGEX.matches(it) }

    fun sanitizeTag(raw: String): String =
        raw
            .trim()
            .filter { it.isLetterOrDigit() || it == '_' || it == '-' || it == '.' }
            .take(MAX_TAG_LENGTH)
            .ifEmpty { "App" }

    fun sanitizeLogMessage(raw: String): String =
        raw
            .replace(CONTROL_CHARS_REGEX, " ")
            .replace(BEARER_REGEX, "$1 [REDACTED]")
            .replace(JWT_REGEX, "[REDACTED_JWT]")
            .replace(EMAIL_REGEX, "[REDACTED_EMAIL]")
            .replace(SECRET_KV_REGEX, "$1=[REDACTED]")
            .replace(UUID_REGEX, "[REDACTED_ID]")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
            .take(MAX_MESSAGE_LENGTH)

    fun classifyOperation(
        method: String,
        sanitizedPath: String,
    ): Pair<CloudOperationType, CloudActivityDirection> =
        when (sanitizeMethod(method) to sanitizedPath) {
            "POST" to "/v1/accounts" -> {
                CloudOperationType.CREATE_ACCOUNT to CloudActivityDirection.OUTBOUND
            }

            "GET" to "/v1/account" -> {
                CloudOperationType.FETCH_ACCOUNT_SUMMARY to CloudActivityDirection.INBOUND
            }

            "DELETE" to "/v1/account" -> {
                CloudOperationType.DELETE_ACCOUNT to CloudActivityDirection.OUTBOUND
            }

            "GET" to "/v1/account/export" -> {
                CloudOperationType.EXPORT_ACCOUNT_DATA to CloudActivityDirection.INBOUND
            }

            "POST" to "/v1/account/link" -> {
                CloudOperationType.LINK_GOOGLE_ACCOUNT to CloudActivityDirection.OUTBOUND
            }

            "POST" to "/v1/auth/sign-in" -> {
                CloudOperationType.SIGN_IN_GOOGLE to CloudActivityDirection.OUTBOUND
            }

            "POST" to "/v1/auth/refresh" -> {
                CloudOperationType.REFRESH_SESSION to CloudActivityDirection.OUTBOUND
            }

            "GET" to "/v1/account/devices" -> {
                CloudOperationType.LIST_DEVICES to CloudActivityDirection.INBOUND
            }

            "DELETE" to "/v1/account/devices/{id}" -> {
                CloudOperationType.REVOKE_DEVICE to CloudActivityDirection.OUTBOUND
            }

            "GET" to "/v1/sync/pull" -> {
                CloudOperationType.SYNC_PULL to CloudActivityDirection.INBOUND
            }

            "POST" to "/v1/sync/push" -> {
                CloudOperationType.SYNC_PUSH to CloudActivityDirection.OUTBOUND
            }

            else -> {
                val direction =
                    if (sanitizeMethod(method) == "GET") {
                        CloudActivityDirection.INBOUND
                    } else {
                        CloudActivityDirection.OUTBOUND
                    }
                CloudOperationType.OTHER to direction
            }
        }

    fun classifyOutcome(statusCode: Int?): CloudRequestOutcome =
        when {
            statusCode == null -> CloudRequestOutcome.NETWORK_ERROR
            statusCode in HTTP_OK_START..HTTP_OK_END -> CloudRequestOutcome.SUCCESS
            statusCode == HTTP_UNAUTHORIZED || statusCode == HTTP_FORBIDDEN -> CloudRequestOutcome.AUTH_ERROR
            statusCode == HTTP_RATE_LIMITED -> CloudRequestOutcome.RATE_LIMITED
            statusCode in HTTP_CLIENT_ERROR_START..HTTP_CLIENT_ERROR_END -> CloudRequestOutcome.CLIENT_ERROR
            statusCode >= HTTP_SERVER_ERROR_START -> CloudRequestOutcome.SERVER_ERROR
            else -> CloudRequestOutcome.NETWORK_ERROR
        }

    fun formatNetworkEntryLine(entry: CloudNetworkActivityEntry): String {
        val statusPart = entry.statusCode?.toString() ?: "NET_ERR"
        val reqPart = entry.requestBytes?.let { " req=${it}B" }.orEmpty()
        val resPart = entry.responseBytes?.let { " res=${it}B" }.orEmpty()
        val cidPart = entry.correlationId?.let { " cid=$it" }.orEmpty()
        val errPart = entry.errorSummary?.let { " err=$it" }.orEmpty()
        return "${entry.timestamp} [HTTP] ${entry.method} ${entry.sanitizedPath} -> " +
            "$statusPart (${entry.durationMs}ms)$reqPart$resPart$cidPart$errPart"
    }

    fun formatAppLogLine(entry: CloudAppLogEntry): String =
        "${entry.timestamp} [APP/${entry.level.name}] " +
            "${entry.tag}: ${entry.message}"

    fun formatRawLogExport(snapshot: CloudActivitySnapshot): String {
        val lines = mutableListOf<Pair<Long, String>>()
        snapshot.networkEntries.forEach { entry ->
            lines += entry.timestamp.toEpochMilliseconds() to formatNetworkEntryLine(entry)
        }
        snapshot.appLogs.forEach { entry ->
            lines += entry.timestamp.toEpochMilliseconds() to formatAppLogLine(entry)
        }
        return lines
            .sortedBy { it.first }
            .joinToString(separator = "\n") { it.second }
    }
}
