package com.mandrecode.tempo.backend.core.observability

import com.zaxxer.hikari.HikariDataSource
import com.zaxxer.hikari.HikariPoolMXBean

/**
 * Samples HikariCP pool statistics from [HikariPoolMXBean] and records them via [BackendMetrics].
 *
 * Gracefully handles an unavailable (`null`) MXBean (for example before pool initialization or
 * after pool shutdown) by returning `null` without throwing or emitting partial metrics.
 */
class HikariPoolMetricsCollector(
    private val mxBeanProvider: () -> HikariPoolMXBean?,
    private val metrics: BackendMetrics,
) {
    constructor(
        dataSource: HikariDataSource,
        metrics: BackendMetrics,
    ) : this(
        mxBeanProvider = { dataSource.hikariPoolMXBean },
        metrics = metrics,
    )

    fun captureSnapshot(): DbPoolSnapshot? {
        val mxBean = mxBeanProvider() ?: return null
        return DbPoolSnapshot(
            activeConnections = mxBean.activeConnections.coerceAtLeast(0),
            idleConnections = mxBean.idleConnections.coerceAtLeast(0),
            totalConnections = mxBean.totalConnections.coerceAtLeast(0),
            threadsAwaitingConnection = mxBean.threadsAwaitingConnection.coerceAtLeast(0),
        )
    }

    fun collectAndRecord(): DbPoolSnapshot? {
        val snapshot = captureSnapshot() ?: return null
        metrics.recordDbPoolSnapshot(snapshot)
        return snapshot
    }
}
