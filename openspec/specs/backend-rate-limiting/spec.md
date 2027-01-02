# backend-rate-limiting Specification

## Purpose

Defines the pluggable rolling-window rate limiter, privacy-preserving process-salted IP and account keying, bounded key-capacity protection, and RFC 9457 `429 Too Many Requests` error contract for `:backend`.

## Requirements

### Requirement: Rolling-window rate limiting interface
The backend SHALL provide a pluggable `RateLimiter` interface with a thread-safe per-instance in-memory rolling-window implementation that tracks request timestamps within a configured window, enforces a bounded maximum key count, and reports whether a request is allowed along with the retry delay in seconds.

#### Scenario: Requests within the configured window are allowed
- **WHEN** a key makes requests up to the configured limit within the rolling window
- **THEN** each request is allowed without throttling

#### Scenario: Requests exceeding the window limit are rejected with retry delay
- **WHEN** a key exceeds the configured limit within the rolling window
- **THEN** the limiter denies the request and returns a positive `Retry-After` duration in seconds until the oldest recorded hit leaves the window

#### Scenario: Requests succeed again after the rolling window elapses
- **WHEN** time advances past the rolling window for earlier timestamps
- **THEN** expired hits are pruned and subsequent requests from the key are allowed again

#### Scenario: Unexpired key capacity fails closed without unbounded growth
- **WHEN** `maxTrackedKeys` unexpired keys are already tracked and a request arrives for a new key
- **THEN** the limiter fails closed with a positive `Retry-After` delay without inserting an unbounded bucket or evicting active tracked keys

### Requirement: Privacy-preserving rate-limit keying
Unauthenticated routes (`POST /v1/accounts`, `POST /v1/auth/refresh`) SHALL key rate limits by a process-salted SHA-256 hash of the rightmost trusted `X-Forwarded-For` client IP hop (defaulting to `trustedProxyHops = 1` and falling back to the connection remote host when absent), never logging or persisting raw IP addresses. Authenticated sensitive routes (`DELETE /v1/account/devices/{deviceId}`) SHALL key rate limits by `accountId`.

#### Scenario: Unauthenticated rate limiting ignores spoofed leading hops and never logs raw client IP
- **WHEN** an unauthenticated request arrives with `X-Forwarded-For: 1.2.3.4, 203.0.113.10`
- **THEN** the limiter hashes the rightmost trusted hop (`203.0.113.10`) with a per-process random salt before tracking state, and logs never contain the raw IP address

#### Scenario: Authenticated device revocation is keyed by accountId
- **WHEN** an authenticated account sends repeated `DELETE /v1/account/devices/{deviceId}` requests past its per-account limit
- **THEN** only that `accountId` is throttled and other accounts remain unaffected

### Requirement: RFC 9457 rate-limit error response
When a request is denied by the rate limiter, the backend SHALL respond with HTTP `429 Too Many Requests`, a `Retry-After` header in whole seconds, and an RFC 9457 `ProblemDetails` payload with `code = "RATE_LIMITED"` and `retryable = true`.

#### Scenario: Throttled request returns 429 ProblemDetails and Retry-After
- **WHEN** a route rejects a request due to rate limiting
- **THEN** the response has status `429`, header `Retry-After` >= `1`, `Content-Type: application/problem+json`, `code = "RATE_LIMITED"`, `retryable = true`, and `correlationId` matching `X-Request-Id`

### Requirement: Rate limiting for category invite endpoints
The backend SHALL enforce rolling-window rate limits across all invite API and web fallback endpoints: process-salted client IP keying for unauthenticated `POST /v1/invites/preview` and `GET /invite`, dual `accountId` plus process-salted client IP keying for authenticated `POST /v1/invites/redeem`, and `accountId` keying for owner invite creation, listing, and revocation endpoints.

#### Scenario: Unauthenticated preview and web fallback throttle by salted client IP
- **WHEN** a single client IP exceeds the rolling-window limit on `POST /v1/invites/preview` or `GET /invite`
- **THEN** subsequent requests from that IP receive `429 Too Many Requests` with `Retry-After >= 1` while other IPs remain unaffected and no raw IP is logged

#### Scenario: Redeem enforces both accountId and salted client IP limits
- **WHEN** a single caller exceeds either the per-account or per-IP rolling-window limit on `POST /v1/invites/redeem`
- **THEN** the backend responds with `429 Too Many Requests`, `Retry-After >= 1`, `code = "RATE_LIMITED"`, and `retryable = true`

#### Scenario: Owner invite management routes throttle by accountId
- **WHEN** an authenticated account exceeds the rolling-window limit on `POST`, `GET`, or `DELETE /v1/categories/{categoryUid}/invites`
- **THEN** only that `accountId` is throttled with `429 Too Many Requests` and other accounts remain unaffected
