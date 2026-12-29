package com.mandrecode.tempo.backend.features.sync.application

import com.mandrecode.tempo.backend.core.http.RateLimiter
import com.mandrecode.tempo.backend.core.http.RollingWindowRateLimiter
import kotlin.time.Duration.Companion.minutes

/**
 * Grouped rolling-window rate limiters for authenticated sync endpoints, keyed by `accountId`.
 */
data class SyncRateLimiters(
    val syncPull: RateLimiter =
        RollingWindowRateLimiter(
            maxRequests = DEFAULT_SYNC_PULL_MAX,
            window = 1.minutes,
        ),
    val syncPush: RateLimiter =
        RollingWindowRateLimiter(
            maxRequests = DEFAULT_SYNC_PUSH_MAX,
            window = 1.minutes,
        ),
) {
    companion object {
        const val DEFAULT_SYNC_PULL_MAX = 120
        const val DEFAULT_SYNC_PUSH_MAX = 60

        fun defaults(): SyncRateLimiters = SyncRateLimiters()
    }
}
