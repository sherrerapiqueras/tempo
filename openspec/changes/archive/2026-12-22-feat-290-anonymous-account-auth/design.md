# Design

## Context

Issue #290 establishes the anonymous account and device authentication layer for milestone #274. The backend already provides `AppConfig` with `SecretValue` redaction, RFC 9457 `ProblemDetails`/`ErrorCode` (`UNAUTHORIZED`, `RATE_LIMITED`, `NOT_FOUND`, `INVALID_REQUEST`), `DatabaseClient` with `inAccountTransaction(accountId)` / `inSystemTransaction`, and Flyway `V1__create_accounts_and_devices.sql` with RLS enforced on `accounts` and `devices` under `tempo_app` (`NOBYPASSRLS`). Android already provides `FeatureFlag` / `BuildFeatureFlags` and the dual-alias AES-256-GCM Keystore pattern (`KeystoreBackupPassphraseStore`).

See `proposal.md` for motivation and scope.

## Goals / Non-Goals

**Goals:**
- Provide stateless HS256 JWT access tokens with zero-downtime key rotation via `kid`.
- Keep refresh-token verification strictly inside PostgreSQL RLS via account-prefixed opaque tokens.
- Defend against refresh-token theft while remaining resilient to concurrent/flaky mobile refreshes via a 5-minute grace window and post-grace revocation.
- Protect unauthenticated and sensitive authenticated endpoints with privacy-preserving per-instance rate limiting.
- Keep Android strictly local-first, feature-flagged off in release, and safe against backup/transfer leakage of cloud credentials.

**Non-Goals:**
- Distributed rate limiting across multiple backend replicas (follow-up if horizontal scaling requires it).
- Account linking, email/passkey sign-in, or sync data endpoints.
- Any Android/backend shared KMP module (OpenAPI contract remains the only coupling).

## Decisions

### 1. Access tokens: 15-minute HS256 JWT with `nimbus-jose-jwt` and `kid` rotation
- **Choice**: `com.nimbusds:nimbus-jose-jwt` (`10.11.1`, shared with #292) signing HS256 JWTs with `kid` header (`current` key derived deterministically from active secret hash prefix, plus optional previous key from `AUTH_JWT_PREVIOUS_SECRET`), claims `sub` = `accountId`, `did` = `deviceId`, `iss` = `"tempo-backend"`, `iat`, `exp` = `iat + 15m`.
- **Rationale**: Lightweight, mature JOSE library already chosen for #292. Short TTL (15m) limits blast radius of leaked access tokens without DB lookups on every API request. Using `kid` allows zero-downtime rotation: deploy with new `AUTH_JWT_SECRET` and old secret in `AUTH_JWT_PREVIOUS_SECRET`, wait >15m, remove previous secret.
- **Alternative considered**: `auth0/java-jwt` — rejected because `nimbus-jose-jwt` is already planned for #292 (avoids duplicate JWT libraries).

### 2. Refresh tokens: non-expiring opaque token with embedded routing prefix
- **Choice**: Format `tmp_rt_<accountId>_<deviceId>_<32-byte-base64url>` (unpadded URL-safe Base64 of 32 `SecureRandom` bytes). Only the HMAC-SHA256 digest (keyed with `AUTH_TOKEN_PEPPER`, wrapped in `SecretValue`) is stored in PostgreSQL; comparisons use `MessageDigest.isEqual` (constant-time).
- **Rationale**: Because `devices` enforces RLS (`account_id = app_current_account_id()`), an unauthenticated refresh endpoint needs `accountId` before querying. Embedding `<accountId>` and `<deviceId>` avoids any `SECURITY DEFINER` function, lookup table, or bypassing RLS — `POST /v1/auth/refresh` runs strictly inside `DatabaseClient.inAccountTransaction(accountId)`.
- **Alternative considered**: Global `refresh_token_hash` lookup outside RLS — rejected to preserve structural tenant isolation.

### 3. Rotation and 5-minute grace window (`V2__add_device_token_rotation.sql`)
- **Choice**: Flyway `V2__add_device_token_rotation.sql` adds `previous_refresh_token_hash TEXT NULL` and `previous_refresh_token_expires_at TIMESTAMPTZ NULL` to `devices`.
  - Current hash matches: rotate to a new token, move current hash into `previous_refresh_token_hash`, set `previous_refresh_token_expires_at = now + 5m`, update `last_seen_at = now`.
  - Previous hash matches and `now < previous_refresh_token_expires_at`: concurrent/dropped-response retry — rotate to a fresh token (advancing `last_seen_at`, preserving rotation atomically).
  - Previous hash matches and `now >= previous_refresh_token_expires_at`: reuse detected — delete the device row (revoking it) and return `401 UNAUTHORIZED`.
- **Transaction boundary**: Device lookup, comparison, rotation/update, or revocation execute within a single `inAccountTransaction(accountId)` so concurrent refresh requests serialize on the `devices` row (using row locking where appropriate) and cannot both fail spuriously.
- **Invariant**: Plaintext refresh tokens are never persisted or logged. `previous_refresh_token_hash` is null on freshly created devices and populated on rotation.

### 4. Backend configuration & secret validation
- **Choice**: Extend `AppConfig` with `authJwtSecret: SecretValue`, `authJwtPreviousSecret: SecretValue?`, and `authTokenPepper: SecretValue`.
  - Local defaults exist only when `TEMPO_ENV=local` (clearly labeled dev-only placeholders).
  - `TESTING`, `PRODUCTION`, and unset `TEMPO_ENV` require explicit non-blank `AUTH_JWT_SECRET` and `AUTH_TOKEN_PEPPER` (optional `AUTH_JWT_PREVIOUS_SECRET`). All missing/invalid keys are collected into a single `AppConfigException`.
  - All secret fields are redacted in `toString()` / `toSafeSummary()`.

### 5. Per-instance rolling-window rate limiting (`core/http/RateLimiter.kt`)
- **Choice**: `RateLimiter` interface returning allowed/denied + retry-after seconds, backed by an in-memory rolling-window implementation (`ConcurrentHashMap` + synchronized per-key deque/prune).
  - Unauthenticated routes (`POST /v1/accounts`, `POST /v1/auth/refresh`): keyed by process-salted SHA-256 hash of the first hop in trusted `X-Forwarded-For` (falling back to `origin.remoteHost`). The salt is generated randomly per process start via `SecureRandom`. Raw IPs are never logged or stored.
  - Authenticated sensitive routes (`DELETE /v1/account/devices/{deviceId}`): keyed by `accountId`.
  - Denied requests return `429` `ProblemDetails` (`RATE_LIMITED`, `retryable = true`) + `Retry-After` header.
- **Alternative considered**: Storing hashed IP in DB or logs — rejected for privacy minimization.

### 6. Android credential storage, HTTP client, and Mutex-serialized refresh
- **Choice**:
  - `KeystoreCloudCredentialStore` mirrors `KeystoreBackupPassphraseStore`: `tempo_cloud_secret_prefs`, alternating dual Keystore aliases with AES-256-GCM, synchronous `commit()` before retiring old alias, fail-closed `null` on decryption failure, full cleanup on `clear()`.
  - Excluded from `backup_rules.xml`, `data_extraction_rules.xml` (`cloud-backup` and `device-transfer`), and documented as `Never, under any circumstances` in `docs/design/sync-boundary.md`.
  - Ktor Client (`3.6.3`: `ktor-client-core`, `ktor-client-okhttp`, `ktor-client-content-negotiation`, `ktor-client-mock` for unit tests) configured with `TEMPO_API_BASE_URL` (`http://10.0.2.2:8080` debug default, `-Ptempo.apiBaseUrl` Gradle property override, `""` release default).
  - `CloudAccountRepository` wraps authenticated calls with a `Mutex`-serialized refresh path: if two coroutines hit `401` with the same stale token, the first refreshes under the lock and updates stored tokens; the second observes the token already changed and retries directly without issuing a redundant refresh. A `401` from `/v1/auth/refresh` clears stored credentials.
  - `FeatureFlag.CLOUD_ACCOUNT` (`activationIssue = 274`, `debug = true`, `release = false`) gates both UI visibility in Settings and any network call.

## Risks / Trade-offs

- **[In-memory rate limiting resets on restart / scales per instance]** → Acceptable baseline for #290 behind Cloud Run; `RateLimiter` interface allows swapping in Redis/shared limiter or Cloud Armor rules without changing route code.
- **[Unrecoverable Keystore invalidation on device restore/biometric reset]** → `KeystoreCloudCredentialStore` returns `null` rather than crashing; user can explicitly re-opt-in to a new anonymous account.
- **[`X-Forwarded-For` spoofing if deployed outside a trusted proxy]** → Documented assumption: Cloud Run's load balancer prepends/controls the trusted client IP header; fallback uses `remoteHost`.
- **[Docker unavailable in current local dev host]** → Testcontainers integration tests cannot execute on a host without Docker; CI and Docker-enabled environments must run `./gradlew :backend:build` / `:backend:test` to verify Flyway V2 and real-PostgreSQL RLS behavior before merge.
- **[HS256 secret length]** → Reject blank secrets; document 32+ byte CSPRNG entropy requirement for production secrets.

## Migration Plan

1. Pre-deploy migration `V2__add_device_token_rotation.sql` adds two nullable columns (expand-only, safe with running `V1` instances).
2. Configure `AUTH_JWT_SECRET` and `AUTH_TOKEN_PEPPER` (and optional `AUTH_JWT_PREVIOUS_SECRET`) in Cloud Run before deploying the new revision.
3. Rollback: previous revision ignores the two new nullable columns cleanly; no destructive schema changes.
4. Android: ships behind `FeatureFlag.CLOUD_ACCOUNT` (`release = false`), so production users see zero behavior change until #274 flips the flag.
