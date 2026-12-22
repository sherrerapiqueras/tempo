package com.mandrecode.tempo.backend.features.health

/**
 * Dependency readiness check evaluated by `GET /health/ready`.
 *
 * Wired in `#286` to execute a lightweight PostgreSQL `SELECT 1` check.
 */
fun interface ReadinessCheck {
    suspend fun isReady(): Boolean
}
