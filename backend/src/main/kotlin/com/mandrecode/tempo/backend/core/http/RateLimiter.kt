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
        }

        buckets.compute(key) { _, existing ->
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
    }
}

/**
 * Computes a process-salted SHA-256 digest of the client IP address so raw IPs are never stored,
 * persisted, or written to logs.
 */
class ClientIpHasher(
    salt: ByteArray = generateRandomSalt(),
) {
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
        val forwardedIp =
            forwardedForHeader
                ?.split(',')
                ?.firstOrNull()
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        return forwardedIp
            ?: remoteHost?.trim()?.takeIf { it.isNotEmpty() }
            ?: UNKNOWN_CLIENT_IP
    }

    companion object {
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
    val ipHasher: ClientIpHasher = ClientIpHasher(),
) {
    companion object {
        const val DEFAULT_ACCOUNT_CREATE_MAX = 10
        const val DEFAULT_TOKEN_REFRESH_MAX = 30
        const val DEFAULT_DEVICE_REVOKE_MAX = 20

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
