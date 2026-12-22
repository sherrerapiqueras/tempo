package com.mandrecode.tempo.backend.core.observability

import java.util.UUID

/**
 * Request correlation ID validation and generation utilities.
 */
object CorrelationId {
    const val HEADER_NAME = "X-Request-Id"
    const val MDC_KEY = "correlationId"
    const val MAX_LENGTH = 128

    private val SAFE_PATTERN = Regex("^[A-Za-z0-9._-]+$")

    fun isValid(value: String?): Boolean {
        if (value.isNullOrEmpty() || value.length > MAX_LENGTH) {
            return false
        }
        return SAFE_PATTERN.matches(value)
    }

    fun sanitizeOrNull(value: String?): String? = value?.takeIf(::isValid)

    fun generate(): String = UUID.randomUUID().toString()
}
