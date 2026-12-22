package com.mandrecode.tempo.backend.core.db

import kotlinx.coroutines.CancellationException
import org.slf4j.LoggerFactory
import java.sql.SQLException

/**
 * Database readiness probe backed by `SELECT 1`.
 *
 * Designed to wire directly into `#287`'s `/health/ready` `ReadinessCheck` functional interface
 * (`ReadinessCheck(databaseHealthCheck::isReady)`).
 */
class DatabaseHealthCheck(
    private val databaseClient: DatabaseClient,
) {
    private val logger = LoggerFactory.getLogger(DatabaseHealthCheck::class.java)

    /**
     * Returns `true` when PostgreSQL responds to `SELECT 1`, or `false` if the database is
     * unreachable or the connection pool is unavailable. Coroutine cancellation is always
     * propagated.
     */
    suspend fun isReady(): Boolean =
        try {
            databaseClient.isHealthy()
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: SQLException) {
            logger.warn("Database readiness probe failed with SQLState={}", ex.sqlState, ex)
            false
        } catch (ex: IllegalStateException) {
            logger.warn("Database readiness probe failed: {}", ex.message, ex)
            false
        }
}
