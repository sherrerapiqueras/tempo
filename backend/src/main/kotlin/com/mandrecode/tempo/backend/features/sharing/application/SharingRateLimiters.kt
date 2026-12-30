package com.mandrecode.tempo.backend.features.sharing.application

import com.mandrecode.tempo.backend.core.http.RateLimiter
import com.mandrecode.tempo.backend.core.http.RollingWindowRateLimiter
import kotlin.time.Duration.Companion.minutes

/**
 * Grouped rolling-window rate limiters for authenticated sharing endpoints, keyed by `accountId`.
 */
data class SharingRateLimiters(
    val read: RateLimiter =
        RollingWindowRateLimiter(
            maxRequests = DEFAULT_READ_MAX,
            window = 1.minutes,
        ),
    val write: RateLimiter =
        RollingWindowRateLimiter(
            maxRequests = DEFAULT_WRITE_MAX,
            window = 1.minutes,
        ),
) {
    companion object {
        const val DEFAULT_READ_MAX = 120
        const val DEFAULT_WRITE_MAX = 30

        fun defaults(): SharingRateLimiters = SharingRateLimiters()
    }
}
