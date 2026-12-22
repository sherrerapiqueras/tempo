package com.mandrecode.tempo.backend.core.observability

import com.mandrecode.tempo.backend.core.http.ErrorCode
import net.logstash.logback.argument.StructuredArguments.kv
import org.slf4j.Logger
import org.slf4j.LoggerFactory

/**
 * Default [BackendMetrics] implementation that emits Cloud Logging-friendly structured JSON metric
 * events via SLF4J + `StructuredArguments.kv(...)`, requiring zero background scrapers or extra
 * runtime containers on scale-to-zero Cloud Run.
 */
class StructuredLogBackendMetrics(
    private val logger: Logger = LoggerFactory.getLogger(METRICS_LOGGER_NAME),
) : BackendMetrics {
    override fun recordSyncPushAccepted(entityCount: Int) {
        val safeEntityCount = entityCount.coerceAtLeast(0)
        logger.info(
            "metric {} entity_count={}",
            MetricNames.SYNC_PUSHES_ACCEPTED,
            safeEntityCount,
            kv(MetricFields.EVENT_TYPE, MetricFields.EVENT_TYPE_METRIC),
            kv(MetricFields.METRIC_NAME, MetricNames.SYNC_PUSHES_ACCEPTED),
            kv(MetricFields.METRIC_VALUE, COUNTER_INCREMENT),
            kv(MetricFields.ENTITY_COUNT, safeEntityCount),
        )
    }

    override fun recordSyncConflictResolved(strategy: String) {
        val safeStrategy = MetricLabels.sanitize(strategy)
        logger.info(
            "metric {} strategy={}",
            MetricNames.SYNC_CONFLICTS_RESOLVED,
            safeStrategy,
            kv(MetricFields.EVENT_TYPE, MetricFields.EVENT_TYPE_METRIC),
            kv(MetricFields.METRIC_NAME, MetricNames.SYNC_CONFLICTS_RESOLVED),
            kv(MetricFields.METRIC_VALUE, COUNTER_INCREMENT),
            kv(MetricFields.STRATEGY, safeStrategy),
        )
    }

    override fun recordSyncBatchRejected(errorCode: ErrorCode) {
        logger.info(
            "metric {} error_code={}",
            MetricNames.SYNC_BATCHES_REJECTED,
            errorCode.name,
            kv(MetricFields.EVENT_TYPE, MetricFields.EVENT_TYPE_METRIC),
            kv(MetricFields.METRIC_NAME, MetricNames.SYNC_BATCHES_REJECTED),
            kv(MetricFields.METRIC_VALUE, COUNTER_INCREMENT),
            kv(MetricFields.ERROR_CODE, errorCode.name),
        )
    }

    override fun recordDbPoolSnapshot(snapshot: DbPoolSnapshot) {
        logger.info(
            "metric {} active={} idle={} total={} waiting={}",
            MetricNames.DB_POOL_SNAPSHOT,
            snapshot.activeConnections,
            snapshot.idleConnections,
            snapshot.totalConnections,
            snapshot.threadsAwaitingConnection,
            kv(MetricFields.EVENT_TYPE, MetricFields.EVENT_TYPE_METRIC),
            kv(MetricFields.METRIC_NAME, MetricNames.DB_POOL_SNAPSHOT),
            kv(MetricFields.METRIC_VALUE, snapshot.threadsAwaitingConnection),
            kv(MetricFields.POOL_ACTIVE, snapshot.activeConnections),
            kv(MetricFields.POOL_IDLE, snapshot.idleConnections),
            kv(MetricFields.POOL_TOTAL, snapshot.totalConnections),
            kv(MetricFields.POOL_WAITING, snapshot.threadsAwaitingConnection),
        )
    }

    override fun recordDbQueryDuration(
        operation: String,
        durationMs: Long,
        success: Boolean,
    ) {
        val safeOperation = MetricLabels.sanitize(operation)
        val safeDurationMs = durationMs.coerceAtLeast(0L)
        logger.info(
            "metric {} operation={} duration_ms={} success={}",
            MetricNames.DB_QUERY_DURATION_MS,
            safeOperation,
            safeDurationMs,
            success,
            kv(MetricFields.EVENT_TYPE, MetricFields.EVENT_TYPE_METRIC),
            kv(MetricFields.METRIC_NAME, MetricNames.DB_QUERY_DURATION_MS),
            kv(MetricFields.METRIC_VALUE, safeDurationMs),
            kv(MetricFields.OPERATION, safeOperation),
            kv(MetricFields.DURATION_MS, safeDurationMs),
            kv(MetricFields.SUCCESS, success),
        )
    }

    companion object {
        const val METRICS_LOGGER_NAME = "com.mandrecode.tempo.backend.metrics"
        private const val COUNTER_INCREMENT = 1
    }
}
