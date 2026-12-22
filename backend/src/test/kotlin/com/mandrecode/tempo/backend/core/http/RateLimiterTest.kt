package com.mandrecode.tempo.backend.core.http

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class RateLimiterTest {
    @Test
    fun `rolling window allows up to limit, denies with positive Retry-After, and resets after window`() {
        var now = Instant.parse("2026-06-01T12:00:00Z")
        val limiter =
            RollingWindowRateLimiter(
                maxRequests = 2,
                window = 60.seconds,
                nowProvider = { now },
            )

        assertThat(limiter.check("key-a")).isEqualTo(RateLimitResult.Allowed)
        now += 15.seconds
        assertThat(limiter.check("key-a")).isEqualTo(RateLimitResult.Allowed)

        now += 5.seconds
        val denied = limiter.check("key-a")
        assertThat(denied).isEqualTo(RateLimitResult.Denied(retryAfterSeconds = 40L))

        // Different key is isolated.
        assertThat(limiter.check("key-b")).isEqualTo(RateLimitResult.Allowed)

        // Advance past the first hit (t=0 + 60s = 12:01:00Z).
        now = Instant.parse("2026-06-01T12:01:00Z")
        assertThat(limiter.check("key-a")).isEqualTo(RateLimitResult.Allowed)

        // Second hit (t=15s) still within window until 12:01:15Z.
        now = Instant.parse("2026-06-01T12:01:14.200Z")
        assertThat(limiter.check("key-a")).isEqualTo(RateLimitResult.Denied(retryAfterSeconds = 1L))
    }

    @Test
    fun `rolling window rejects invalid constructor arguments`() {
        assertThrows<IllegalArgumentException> {
            RollingWindowRateLimiter(maxRequests = 0, window = 10.seconds)
        }
        assertThrows<IllegalArgumentException> {
            RollingWindowRateLimiter(maxRequests = 5, window = 0.seconds)
        }
        assertThrows<IllegalArgumentException> {
            RollingWindowRateLimiter(maxRequests = 5, window = 10.seconds, maxTrackedKeys = 0)
        }
    }

    @Test
    fun `rolling window fails closed at maxTrackedKeys when unexpired and recovers after expiry`() {
        var now = Instant.parse("2026-06-01T12:00:00Z")
        val limiter =
            RollingWindowRateLimiter(
                maxRequests = 1,
                window = 10.seconds,
                nowProvider = { now },
                maxTrackedKeys = 2,
            )

        assertThat(limiter.check("k1")).isEqualTo(RateLimitResult.Allowed)
        assertThat(limiter.check("k2")).isEqualTo(RateLimitResult.Allowed)

        // While k1 and k2 are both unexpired, a new key k3 fails closed without evicting tracked keys.
        assertThat(limiter.check("k3")).isEqualTo(RateLimitResult.Denied(retryAfterSeconds = 1L))
        assertThat(limiter.check("k1")).isEqualTo(RateLimitResult.Denied(retryAfterSeconds = 10L))

        // After the window elapses, expired buckets are pruned and new keys are allowed again.
        now += 11.seconds
        assertThat(limiter.check("k3")).isEqualTo(RateLimitResult.Allowed)
        assertThat(limiter.check("k1")).isEqualTo(RateLimitResult.Allowed)
    }

    @Test
    fun `ClientIpHasher hashes rightmost trusted X-Forwarded-For hop with process salt and never exposes raw IP`() {
        val rawIp = "203.0.113.10"
        val hasherA = ClientIpHasher(salt = ByteArray(32) { 1 })
        val hasherB = ClientIpHasher(salt = ByteArray(32) { 2 })
        val twoHopHasher = ClientIpHasher(salt = ByteArray(32) { 1 }, trustedProxyHops = 2)

        val hash1 = hasherA.hashClientIp("1.2.3.4, $rawIp", "198.51.100.9")
        val hash2 = hasherA.hashClientIp("5.6.7.8, $rawIp, ", "198.51.100.9")
        val hashSingle = hasherA.hashClientIp("  $rawIp  ", "198.51.100.9")
        val hashDifferentSalt = hasherB.hashClientIp("1.2.3.4, $rawIp", "198.51.100.9")

        assertThat(hash1).isEqualTo(hash2)
        assertThat(hash1).isEqualTo(hashSingle)
        assertThat(hash1).isNotEqualTo(hashDifferentSalt)
        assertThat(hash1).hasLength(64)
        assertThat(hash1).doesNotContain(rawIp)
        assertThat(hash1).doesNotContain("1.2.3.4")

        // Supports multi-hop proxy chains and clamps to index 0 when fewer hops exist.
        assertThat(twoHopHasher.extractClientIp("1.2.3.4, $rawIp, 10.0.0.1", "198.51.100.9")).isEqualTo(rawIp)
        assertThat(twoHopHasher.extractClientIp(rawIp, "198.51.100.9")).isEqualTo(rawIp)
        assertThrows<IllegalArgumentException> { ClientIpHasher(trustedProxyHops = 0) }

        // Falls back to remoteHost when header is absent/blank/commas-only, and "unknown" if both absent.
        assertThat(hasherA.extractClientIp(" , , ", "198.51.100.9")).isEqualTo("198.51.100.9")
        assertThat(hasherA.extractClientIp("   ", "198.51.100.9")).isEqualTo("198.51.100.9")
        assertThat(hasherA.extractClientIp(null, null)).isEqualTo("unknown")
    }

    @Test
    fun `enforceRateLimit throws RateLimitedException when denied`() {
        val limiter = RollingWindowRateLimiter(maxRequests = 1, window = 30.seconds)
        enforceRateLimit(limiter, "acct-1")
        val error =
            assertThrows<RateLimitedException> {
                enforceRateLimit(limiter, "acct-1")
            }
        assertThat(error.errorCode).isEqualTo(ErrorCode.RATE_LIMITED)
        assertThat(error.retryable).isTrue()
        assertThat(error.retryAfterSeconds).isAtLeast(1L)
    }
}
