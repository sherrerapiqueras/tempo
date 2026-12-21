package com.mandrecode.tempo.backend.core.observability

import com.mandrecode.tempo.backend.core.http.ErrorCode

/**
 * Privacy-preserving operational metrics contract for `:backend`.
 *
 * Implementations MUST record only numeric counts/durations, booleans, error codes, and bounded
 * low-cardinality labels — never user content, account IDs, task titles, tokens, or high-cardinality
 * identifiers. Kept behind an interface so the default structured-log backend can be swapped for
 * Micrometer/Prometheus if `:backend` later migrates off Cloud Run.
 */
interface BackendMetrics {
    fun recordSyncPushAccepted(entityCount: Int)

    fun recordSyncConflictResolved(strategy: String)

    fun recordSyncBatchRejected(errorCode: ErrorCode)

    fun recordDbPoolSnapshot(snapshot: DbPoolSnapshot)

    fun recordDbQueryDuration(
        operation: String,
        durationMs: Long,
        success: Boolean,
    )
}

/**
 * Snapshot of HikariCP runtime connection pool state.
 */
data class DbPoolSnapshot(
    val activeConnections: Int,
    val idleConnections: Int,
    val totalConnections: Int,
    val threadsAwaitingConnection: Int,
) {
    init {
        require(activeConnections >= 0) { "activeConnections must be non-negative" }
        require(idleConnections >= 0) { "idleConnections must be non-negative" }
        require(totalConnections >= 0) { "totalConnections must be non-negative" }
        require(threadsAwaitingConnection >= 0) { "threadsAwaitingConnection must be non-negative" }
    }
}

/**
 * Stable metric names emitted in structured metric events and referenced by Cloud Monitoring
 * log-based metric filters.
 */
object MetricNames {
    const val SYNC_PUSHES_ACCEPTED = "tempo.sync.pushes_accepted"
    const val SYNC_CONFLICTS_RESOLVED = "tempo.sync.conflicts_resolved"
    const val SYNC_BATCHES_REJECTED = "tempo.sync.batches_rejected"
    const val DB_POOL_SNAPSHOT = "tempo.db.pool.snapshot"
    const val DB_QUERY_DURATION_MS = "tempo.db.query.duration_ms"
}

/**
 * Explicit allowlist of structured JSON field names emitted by [StructuredLogBackendMetrics] and
 * serialized by [LogFormatEncoder] in JSON mode.
 */
object MetricFields {
    const val EVENT_TYPE = "event_type"
    const val EVENT_TYPE_METRIC = "metric"
    const val METRIC_NAME = "metric_name"
    const val METRIC_VALUE = "metric_value"
    const val ENTITY_COUNT = "entity_count"
    const val STRATEGY = "strategy"
    const val ERROR_CODE = "error_code"
    const val OPERATION = "operation"
    const val DURATION_MS = "duration_ms"
    const val SUCCESS = "success"
    const val POOL_ACTIVE = "pool_active"
    const val POOL_IDLE = "pool_idle"
    const val POOL_TOTAL = "pool_total"
    const val POOL_WAITING = "pool_waiting"

    val ALLOWLISTED_KEYS: Set<String> =
        setOf(
            EVENT_TYPE,
            METRIC_NAME,
            METRIC_VALUE,
            ENTITY_COUNT,
            STRATEGY,
            ERROR_CODE,
            OPERATION,
            DURATION_MS,
            SUCCESS,
            POOL_ACTIVE,
            POOL_IDLE,
            POOL_TOTAL,
            POOL_WAITING,
        )
}

/**
 * Sanitizes low-cardinality metric labels (`strategy`, `operation`) to prevent PII, log injection,
 * or unbounded UUID/identifier cardinality from entering structured metrics.
 */
object MetricLabels {
    const val UNKNOWN = "unknown"
    const val MAX_LENGTH = 64

    private val SAFE_LABEL_PATTERN = Regex("^[a-z0-9._-]+$")
    private val UUID_PATTERN =
        Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")

    fun sanitize(raw: String?): String {
        val normalized = raw?.trim()?.lowercase()
        val isValid =
            !normalized.isNullOrEmpty() &&
                normalized.length <= MAX_LENGTH &&
                SAFE_LABEL_PATTERN.matches(normalized) &&
                !UUID_PATTERN.matches(normalized)
        return if (isValid) checkNotNull(normalized) else UNKNOWN
    }
}
