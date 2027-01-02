package com.mandrecode.tempo.backend.features.sharing.application

import com.mandrecode.tempo.backend.core.http.ClientIpHasher
import com.mandrecode.tempo.backend.core.http.RateLimiter
import com.mandrecode.tempo.backend.core.http.RollingWindowRateLimiter
import kotlin.time.Duration.Companion.minutes

/**
 * Grouped rolling-window rate limiters for category invite API and web fallback endpoints (`#299`).
 */
data class InviteRateLimiters(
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
    val preview: RateLimiter =
        RollingWindowRateLimiter(
            maxRequests = DEFAULT_PREVIEW_MAX,
            window = 1.minutes,
        ),
    val redeemAccount: RateLimiter =
        RollingWindowRateLimiter(
            maxRequests = DEFAULT_REDEEM_ACCOUNT_MAX,
            window = 1.minutes,
        ),
    val redeemIp: RateLimiter =
        RollingWindowRateLimiter(
            maxRequests = DEFAULT_REDEEM_IP_MAX,
            window = 1.minutes,
        ),
    val webFallback: RateLimiter =
        RollingWindowRateLimiter(
            maxRequests = DEFAULT_WEB_FALLBACK_MAX,
            window = 1.minutes,
        ),
    val ipHasher: ClientIpHasher = ClientIpHasher(),
) {
    companion object {
        const val DEFAULT_READ_MAX = 60
        const val DEFAULT_WRITE_MAX = 20
        const val DEFAULT_PREVIEW_MAX = 20
        const val DEFAULT_REDEEM_ACCOUNT_MAX = 10
        const val DEFAULT_REDEEM_IP_MAX = 20
        const val DEFAULT_WEB_FALLBACK_MAX = 30

        fun defaults(trustedProxyHops: Int = ClientIpHasher.DEFAULT_TRUSTED_PROXY_HOPS): InviteRateLimiters =
            InviteRateLimiters(
                ipHasher = ClientIpHasher(trustedProxyHops = trustedProxyHops),
            )
    }
}
