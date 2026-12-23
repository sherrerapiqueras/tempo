package com.mandrecode.tempo.backend.core.http

import io.ktor.http.HttpHeaders
import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.origin
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Outcome of checking a single key against a [RateLimiter].
 */
sealed interface RateLimitResult {
    data object Allowed : RateLimitResult

    data class Denied(
        val retryAfterSeconds: Long,
    ) : RateLimitResult
}

/**
 * Pluggable rate-limiter contract for throttling unauthenticated and sensitive routes.
 */
interface RateLimiter {
    fun check(key: String): RateLimitResult
}

/**
 * Thread-safe per-instance in-memory rolling-window [RateLimiter].
 *
 * Keys are pruned when expired and bounded by [maxTrackedKeys] to guard against unbounded memory
 * growth under high-cardinality traffic.
 */
class RollingWindowRateLimiter(
    private val maxRequests: Int,
    private val window: Duration,
    private val nowProvider: () -> Instant = { Clock.System.now() },
    private val maxTrackedKeys: Int = DEFAULT_MAX_TRACKED_KEYS,
) : RateLimiter {
    init {
        require(maxRequests > 0) { "maxRequests must be positive" }
        require(window.isPositive()) { "window must be positive" }
        require(maxTrackedKeys > 0) { "maxTrackedKeys must be positive" }
    }

    private val buckets = ConcurrentHashMap<String, ArrayDeque<Instant>>()

    override fun check(key: String): RateLimitResult {
        val now = nowProvider()
        val cutoff = now - window
        var result: RateLimitResult = RateLimitResult.Allowed

        if (buckets.size >= maxTrackedKeys && !buckets.containsKey(key)) {
            pruneExpiredBuckets(cutoff)
            if (buckets.size >= maxTrackedKeys && !buckets.containsKey(key)) {
                return RateLimitResult.Denied(retryAfterSeconds = FAIL_CLOSED_RETRY_AFTER_SECONDS)
            }
        }

        buckets.compute(key) { _, existing ->
            if (existing == null && buckets.size >= maxTrackedKeys) {
                result = RateLimitResult.Denied(retryAfterSeconds = FAIL_CLOSED_RETRY_AFTER_SECONDS)
                return@compute null
            }
            val deque = existing ?: ArrayDeque()
            while (deque.isNotEmpty() && deque.first() <= cutoff) {
                deque.removeFirst()
            }
            if (deque.size >= maxRequests) {
                val retryAfterMillis = ((deque.first() + window) - now).inWholeMilliseconds
                val roundedSeconds = (retryAfterMillis + MILLIS_PER_SECOND - 1) / MILLIS_PER_SECOND
                result = RateLimitResult.Denied(retryAfterSeconds = roundedSeconds.coerceAtLeast(1L))
            } else {
                deque.addLast(now)
            }
            deque
        }
        return result
    }

    private fun pruneExpiredBuckets(cutoff: Instant) {
        val iterator = buckets.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            buckets.computeIfPresent(entry.key) { _, deque ->
                while (deque.isNotEmpty() && deque.first() <= cutoff) {
                    deque.removeFirst()
                }
                deque.ifEmpty { null }
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_TRACKED_KEYS = 10_000
        private const val MILLIS_PER_SECOND = 1000L
        private const val FAIL_CLOSED_RETRY_AFTER_SECONDS = 1L
    }
}

/**
 * Computes a process-salted SHA-256 digest of the client IP address so raw IPs are never stored,
 * persisted, or written to logs.
 */
class ClientIpHasher(
    salt: ByteArray = generateRandomSalt(),
    private val trustedProxyHops: Int = DEFAULT_TRUSTED_PROXY_HOPS,
) {
    init {
        require(trustedProxyHops > 0) { "trustedProxyHops must be positive" }
    }

    private val processSalt = salt.copyOf()

    fun hashClientIp(
        forwardedForHeader: String?,
        remoteHost: String?,
    ): String {
        val clientIp = extractClientIp(forwardedForHeader, remoteHost)
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(processSalt)
        digest.update(clientIp.toByteArray(Charsets.UTF_8))
        return digest.digest().toHexString()
    }

    internal fun extractClientIp(
        forwardedForHeader: String?,
        remoteHost: String?,
    ): String {
        // Reverse proxies (e.g. Cloud Run) append the real client IP to the right of X-Forwarded-For;
        // taking the rightmost trusted hop prevents attackers from spoofing leftmost entries.
        val hops =
            forwardedForHeader
                ?.split(',')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
        val forwardedIp =
            if (hops.isNotEmpty()) {
                val targetIndex = (hops.size - trustedProxyHops).coerceAtLeast(0)
                hops[targetIndex]
            } else {
                null
            }
        return forwardedIp
            ?: remoteHost?.trim()?.takeIf { it.isNotEmpty() }
            ?: UNKNOWN_CLIENT_IP
    }

    companion object {
        const val DEFAULT_TRUSTED_PROXY_HOPS = 1
        private const val SALT_BYTES = 32
        private const val UNKNOWN_CLIENT_IP = "unknown"

        fun generateRandomSalt(): ByteArray = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }
    }
}

/**
 * Grouped rate limiters for account and authentication endpoints.
 */
data class AccountRateLimiters(
    val accountCreate: RateLimiter,
    val tokenRefresh: RateLimiter,
    val deviceRevoke: RateLimiter,
    val accountLink: RateLimiter =
        RollingWindowRateLimiter(
            maxRequests = DEFAULT_ACCOUNT_LINK_MAX,
            window = 1.minutes,
        ),
    val authSignIn: RateLimiter =
        RollingWindowRateLimiter(
            maxRequests = DEFAULT_AUTH_SIGN_IN_MAX,
            window = 1.minutes,
        ),
    val accountExport: RateLimiter =
        RollingWindowRateLimiter(
            maxRequests = DEFAULT_ACCOUNT_EXPORT_MAX,
            window = 1.minutes,
        ),
    val accountDelete: RateLimiter =
        RollingWindowRateLimiter(
            maxRequests = DEFAULT_ACCOUNT_DELETE_MAX,
            window = 1.minutes,
        ),
    val webAccountDelete: RateLimiter =
        RollingWindowRateLimiter(
            maxRequests = DEFAULT_WEB_ACCOUNT_DELETE_MAX,
            window = 1.minutes,
        ),
    val ipHasher: ClientIpHasher = ClientIpHasher(),
) {
    companion object {
        const val DEFAULT_ACCOUNT_CREATE_MAX = 10
        const val DEFAULT_TOKEN_REFRESH_MAX = 30
        const val DEFAULT_DEVICE_REVOKE_MAX = 20
        const val DEFAULT_ACCOUNT_LINK_MAX = 10
        const val DEFAULT_AUTH_SIGN_IN_MAX = 10
        const val DEFAULT_ACCOUNT_EXPORT_MAX = 5
        const val DEFAULT_ACCOUNT_DELETE_MAX = 5
        const val DEFAULT_WEB_ACCOUNT_DELETE_MAX = 5

        fun defaults(): AccountRateLimiters =
            AccountRateLimiters(
                accountCreate =
                    RollingWindowRateLimiter(
                        maxRequests = DEFAULT_ACCOUNT_CREATE_MAX,
                        window = 1.minutes,
                    ),
                tokenRefresh =
                    RollingWindowRateLimiter(
                        maxRequests = DEFAULT_TOKEN_REFRESH_MAX,
                        window = 1.minutes,
                    ),
                deviceRevoke =
                    RollingWindowRateLimiter(
                        maxRequests = DEFAULT_DEVICE_REVOKE_MAX,
                        window = 1.minutes,
                    ),
                accountLink =
                    RollingWindowRateLimiter(
                        maxRequests = DEFAULT_ACCOUNT_LINK_MAX,
                        window = 1.minutes,
                    ),
                authSignIn =
                    RollingWindowRateLimiter(
                        maxRequests = DEFAULT_AUTH_SIGN_IN_MAX,
                        window = 1.minutes,
                    ),
                accountExport =
                    RollingWindowRateLimiter(
                        maxRequests = DEFAULT_ACCOUNT_EXPORT_MAX,
                        window = 1.minutes,
                    ),
                accountDelete =
                    RollingWindowRateLimiter(
                        maxRequests = DEFAULT_ACCOUNT_DELETE_MAX,
                        window = 1.minutes,
                    ),
                webAccountDelete =
                    RollingWindowRateLimiter(
                        maxRequests = DEFAULT_WEB_ACCOUNT_DELETE_MAX,
                        window = 1.minutes,
                    ),
            )
    }
}

/**
 * Enforces [limiter] for [key], throwing [RateLimitedException] when the rolling window is full.
 */
fun enforceRateLimit(
    limiter: RateLimiter,
    key: String,
) {
    val result = limiter.check(key)
    if (result is RateLimitResult.Denied) {
        throw RateLimitedException(retryAfterSeconds = result.retryAfterSeconds)
    }
}

/**
 * Extracts a process-salted SHA-256 client IP key from trusted `X-Forwarded-For` or connection host.
 */
fun ApplicationCall.clientIpRateLimitKey(hasher: ClientIpHasher): String =
    hasher.hashClientIp(
        forwardedForHeader = request.headers[HttpHeaders.XForwardedFor],
        remoteHost = request.origin.remoteHost,
    )
