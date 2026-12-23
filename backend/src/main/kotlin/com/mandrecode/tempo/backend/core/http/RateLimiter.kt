package com.mandrecode.tempo.backend.core.http

import io.ktor.http.HttpHeaders
import io.ktor.server.application.ApplicationCall
import io.ktor.server.plugins.origin
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.security.MessageDigest
import java.security.SecureRandom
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
 * Uses an access-ordered LRU map bounded strictly by [maxTrackedKeys] with amortized periodic
 * pruning so high-cardinality floods cannot cause per-request full-map scans or lock out
 * legitimate callers with global fail-closed `429` responses.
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

    private val lock = Any()
    private val buckets =
        LinkedHashMap<String, ArrayDeque<Instant>>(INITIAL_BUCKET_CAPACITY, BUCKET_LOAD_FACTOR, true)
    private val pruneIntervalOps: Int = maxOf(maxTrackedKeys, MIN_PRUNE_INTERVAL_OPS)
    private var operationsSincePrune: Int = 0
    private var lastPruneAt: Instant? = null

    override fun check(key: String): RateLimitResult {
        val now = nowProvider()
        val cutoff = now - window
        return synchronized(lock) {
            operationsSincePrune++
            if (shouldPrune(now)) {
                pruneExpiredBuckets(cutoff, now)
            }
            val deque = getOrCreateBucket(key)
            evaluateBucket(deque, now, cutoff)
        }
    }

    private fun shouldPrune(now: Instant): Boolean {
        val last = lastPruneAt ?: return true
        return operationsSincePrune >= pruneIntervalOps || now - last >= window
    }

    private fun getOrCreateBucket(key: String): ArrayDeque<Instant> {
        val existing = buckets[key]
        if (existing != null) {
            return existing
        }
        while (buckets.size >= maxTrackedKeys) {
            val oldestKey = buckets.keys.firstOrNull() ?: break
            buckets.remove(oldestKey)
        }
        return ArrayDeque<Instant>().also { buckets[key] = it }
    }

    private fun evaluateBucket(
        deque: ArrayDeque<Instant>,
        now: Instant,
        cutoff: Instant,
    ): RateLimitResult {
        while (deque.isNotEmpty() && deque.first() <= cutoff) {
            deque.removeFirst()
        }
        return if (deque.size >= maxRequests) {
            val retryAfterMillis = ((deque.first() + window) - now).inWholeMilliseconds
            val roundedSeconds = (retryAfterMillis + MILLIS_PER_SECOND - 1) / MILLIS_PER_SECOND
            RateLimitResult.Denied(retryAfterSeconds = roundedSeconds.coerceAtLeast(1L))
        } else {
            deque.addLast(now)
            RateLimitResult.Allowed
        }
    }

    private fun pruneExpiredBuckets(
        cutoff: Instant,
        now: Instant,
    ) {
        val iterator = buckets.entries.iterator()
        while (iterator.hasNext()) {
            val deque = iterator.next().value
            if (deque.isEmpty() || deque.last() <= cutoff) {
                iterator.remove()
            }
        }
        operationsSincePrune = 0
        lastPruneAt = now
    }

    companion object {
        const val DEFAULT_MAX_TRACKED_KEYS = 10_000
        private const val MILLIS_PER_SECOND = 1000L
        private const val INITIAL_BUCKET_CAPACITY = 16
        private const val BUCKET_LOAD_FACTOR = 0.75f
        private const val MIN_PRUNE_INTERVAL_OPS = 256
    }
}

/**
 * Computes a process-salted SHA-256 digest of the canonicalized client IP address so raw IPs are
 * never stored, persisted, or written to logs.
 *
 * IPv4 addresses are canonicalized directly (including IPv4-mapped IPv6 addresses), while IPv6
 * addresses are bucketed to their `/64` prefix so alternate encodings and address cycling within a
 * `/64` subnet cannot bypass rate limits.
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
        val canonicalIp = canonicalizeIp(clientIp)
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(processSalt)
        digest.update(canonicalIp.toByteArray(Charsets.UTF_8))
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

    internal fun canonicalizeIp(rawHost: String): String {
        val candidate = stripBracketsAndZone(rawHost)
        val address = parseIpLiteralOrNull(candidate)
        return when (address) {
            is Inet4Address -> "v4:${address.hostAddress}"
            is Inet6Address -> formatIpv6Prefix64(address)
            else -> candidate.lowercase()
        }
    }

    private fun stripBracketsAndZone(rawHost: String): String {
        val trimmed = rawHost.trim()
        val unwrapped =
            if (trimmed.startsWith('[')) {
                val closingBracket = trimmed.indexOf(']')
                if (closingBracket > 1) trimmed.substring(1, closingBracket) else trimmed
            } else {
                trimmed
            }
        val zoneIndex = unwrapped.indexOf('%')
        return if (zoneIndex >= 0) unwrapped.substring(0, zoneIndex) else unwrapped
    }

    private fun parseIpLiteralOrNull(candidate: String): InetAddress? =
        if (candidate.isEmpty()) {
            null
        } else {
            tryParseIpLiteral(candidate) ?: tryParseIpv4WithoutPort(candidate)
        }

    // Handle IPv4 literals with an attached ":port" suffix without performing DNS lookups.
    private fun tryParseIpv4WithoutPort(candidate: String): InetAddress? {
        val colonIndex = candidate.indexOf(':')
        val hasSingleColon = colonIndex > 0 && candidate.indexOf(':', colonIndex + 1) == -1
        return if (hasSingleColon) {
            tryParseIpLiteral(candidate.substring(0, colonIndex))
        } else {
            null
        }
    }

    private fun tryParseIpLiteral(value: String): InetAddress? =
        try {
            InetAddress.ofLiteral(value)
        } catch (_: IllegalArgumentException) {
            null
        }

    private fun formatIpv6Prefix64(address: Inet6Address): String {
        val prefixBytes = address.address.copyOf()
        for (i in IPV6_PREFIX_BYTES until prefixBytes.size) {
            prefixBytes[i] = 0
        }
        return "v6:${InetAddress.getByAddress(prefixBytes).hostAddress}/64"
    }

    companion object {
        const val DEFAULT_TRUSTED_PROXY_HOPS = 1
        private const val SALT_BYTES = 32
        private const val IPV6_PREFIX_BYTES = 8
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
    val deviceList: RateLimiter =
        RollingWindowRateLimiter(
            maxRequests = DEFAULT_DEVICE_LIST_MAX,
            window = 1.minutes,
        ),
    val accountSummary: RateLimiter =
        RollingWindowRateLimiter(
            maxRequests = DEFAULT_ACCOUNT_SUMMARY_MAX,
            window = 1.minutes,
        ),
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
        const val DEFAULT_DEVICE_LIST_MAX = 60
        const val DEFAULT_ACCOUNT_SUMMARY_MAX = 60
        const val DEFAULT_ACCOUNT_LINK_MAX = 10
        const val DEFAULT_AUTH_SIGN_IN_MAX = 10
        const val DEFAULT_ACCOUNT_EXPORT_MAX = 5
        const val DEFAULT_ACCOUNT_DELETE_MAX = 5
        const val DEFAULT_WEB_ACCOUNT_DELETE_MAX = 5

        fun defaults(trustedProxyHops: Int = ClientIpHasher.DEFAULT_TRUSTED_PROXY_HOPS): AccountRateLimiters =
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
                deviceList =
                    RollingWindowRateLimiter(
                        maxRequests = DEFAULT_DEVICE_LIST_MAX,
                        window = 1.minutes,
                    ),
                accountSummary =
                    RollingWindowRateLimiter(
                        maxRequests = DEFAULT_ACCOUNT_SUMMARY_MAX,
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
                ipHasher = ClientIpHasher(trustedProxyHops = trustedProxyHops),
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
 * Extracts a process-salted SHA-256 client IP key from all `X-Forwarded-For` headers or connection host.
 */
fun ApplicationCall.clientIpRateLimitKey(hasher: ClientIpHasher): String =
    hasher.hashClientIp(
        forwardedForHeader = request.headers.getAll(HttpHeaders.XForwardedFor)?.joinToString(","),
        remoteHost = request.origin.remoteHost,
    )
