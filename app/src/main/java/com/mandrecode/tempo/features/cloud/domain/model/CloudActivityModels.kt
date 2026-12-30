package com.mandrecode.tempo.features.cloud.domain.model

import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlin.time.Instant

/** High-level user-facing classification of a Tempo backend API call (#697). */
enum class CloudOperationType {
    CREATE_ACCOUNT,
    FETCH_ACCOUNT_SUMMARY,
    DELETE_ACCOUNT,
    EXPORT_ACCOUNT_DATA,
    LINK_GOOGLE_ACCOUNT,
    SIGN_IN_GOOGLE,
    REFRESH_SESSION,
    LIST_DEVICES,
    REVOKE_DEVICE,
    SYNC_PULL,
    SYNC_PUSH,
    OTHER,
}

/** Primary direction of data flow for a recorded Tempo API call (#697). */
enum class CloudActivityDirection {
    OUTBOUND,
    INBOUND,
}

/** Safe outcome bucket for a recorded Tempo API call (#697). */
enum class CloudRequestOutcome {
    SUCCESS,
    CLIENT_ERROR,
    AUTH_ERROR,
    RATE_LIMITED,
    SERVER_ERROR,
    NETWORK_ERROR,
}

/** Severity level for a Tempo-owned internal log entry (#697). */
enum class CloudLogLevel {
    INFO,
    WARN,
    ERROR,
}

/**
 * Sanitized HTTP metadata recorded by Tempo's own interceptor (#697).
 *
 * Contains zero headers, zero query parameters, zero request/response bodies, and zero user data.
 */
data class CloudNetworkActivityEntry(
    val id: String,
    val timestamp: Instant,
    val operation: CloudOperationType,
    val direction: CloudActivityDirection,
    val method: String,
    val sanitizedPath: String,
    val statusCode: Int?,
    val outcome: CloudRequestOutcome,
    val durationMs: Long,
    val requestBytes: Long?,
    val responseBytes: Long?,
    val correlationId: String?,
    val errorSummary: String?,
)

/**
 * Sanitized internal Tempo lifecycle event (sync/auth/account) (#697).
 */
data class CloudAppLogEntry(
    val id: String,
    val timestamp: Instant,
    val level: CloudLogLevel,
    val tag: String,
    val message: String,
)

/** Reactive snapshot of persisted cloud activity logs, ordered newest-first (#697). */
data class CloudActivitySnapshot(
    val networkEntries: ImmutableList<CloudNetworkActivityEntry> = persistentListOf(),
    val appLogs: ImmutableList<CloudAppLogEntry> = persistentListOf(),
) {
    val isEmpty: Boolean get() = networkEntries.isEmpty() && appLogs.isEmpty()
}
