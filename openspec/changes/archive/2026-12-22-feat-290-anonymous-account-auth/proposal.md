# Proposal

## Why

Tempo's cloud collaboration features (milestone 2.0, #274) require a privacy-preserving account and device identity model before shared lists and sync can ship. Users must be able to opt into cloud features without supplying an email address, phone number, or third-party identity, while keeping strict per-account PostgreSQL Row-Level Security (RLS) isolation, safe token rotation, and local-first defaults on Android.

Originating issue: **#290** (parent milestone: **#274**).

## What Changes

- **Backend anonymous account and device auth (`:backend`)**:
  - Issue 15-minute stateless HS256 JWT access tokens via `nimbus-jose-jwt` with `kid` header and signing-key rotation (`AUTH_JWT_SECRET` + optional `AUTH_JWT_PREVIOUS_SECRET`).
  - Issue non-expiring opaque refresh tokens formatted as `tmp_rt_<accountId>_<deviceId>_<32-byte-base64url>` so refresh verification runs strictly inside `DatabaseClient.inAccountTransaction(accountId)` under PostgreSQL RLS.
  - Store only HMAC-SHA256 digests of refresh tokens (keyed with `AUTH_TOKEN_PEPPER`) and verify digests in constant time.
  - Add Flyway migration `V2__add_device_token_rotation.sql` adding `previous_refresh_token_hash` and `previous_refresh_token_expires_at` to `devices` to support rotation with a 5-minute grace window and reuse detection that revokes the device row after the grace window expires.
  - Expose routes:
    - `POST /v1/accounts` (unauthenticated, rate-limited by hashed client IP)
    - `POST /v1/auth/refresh` (unauthenticated, rate-limited by hashed client IP)
    - `GET /v1/account/devices` (authenticated via Bearer JWT)
    - `DELETE /v1/account/devices/{deviceId}` (authenticated via Bearer JWT, rate-limited by `accountId`)
- **Backend auth configuration (`:backend`)**:
  - Extend `AppConfig` with `AUTH_JWT_SECRET`, optional `AUTH_JWT_PREVIOUS_SECRET`, and `AUTH_TOKEN_PEPPER` wrapped in `SecretValue` with fail-fast validation and redaction.
- **Backend rate limiting (`:backend`)**:
  - Introduce a `RateLimiter` interface and a per-instance in-memory rolling-window implementation under `core/http/RateLimiter.kt`.
  - Key unauthenticated routes by a process-salted SHA-256 hash of the trusted `X-Forwarded-For` client IP (never logged or persisted) and authenticated sensitive routes by `accountId`.
  - Return HTTP `429` RFC 9457 `ProblemDetails` (`code = RATE_LIMITED`, `retryable = true`) with a `Retry-After` header.
- **Android opt-in cloud account client (`:app`)**:
  - Add Ktor Client dependencies (`ktor-client-core`, `ktor-client-okhttp`, `ktor-client-content-negotiation`, `ktor-client-mock` at `3.6.3`) and `TEMPO_API_BASE_URL` `BuildConfig` field (`http://10.0.2.2:8080` debug default, `-Ptempo.apiBaseUrl` override, empty release default).
  - Add `FeatureFlag.CLOUD_ACCOUNT` (`activationIssue = 274`, `debug = true`, `release = false`).
  - Add `KeystoreCloudCredentialStore` backed by `tempo_cloud_secret_prefs` using dual-alias AES-256-GCM wrapping under Android Keystore, excluded from Auto Backup and device-to-device transfer (`backup_rules.xml`, `data_extraction_rules.xml`) and recorded as `Never, under any circumstances` in `docs/design/sync-boundary.md`.
  - Add `CloudAccountRepository` with `Mutex`-serialized `401` token refresh handling.
  - Add feature-flagged **Settings → Cloud Account** UI with debug previews and localized strings across all `values-*/strings.xml` locales.

### Non-Goals

- Email/password login, OAuth/Passkey sign-in, or cross-device account recovery (handled separately / later milestones).
- Syncing tasks, categories, sections, or tombstones (deferred to sync issues under #274).
- Distributed/shared rate limiting (Redis/Cloud Armor); per-instance rolling-window limiting is the baseline for #290.
- Enabling `FeatureFlag.CLOUD_ACCOUNT` in release builds (stays `false` until #274 ships).

## Capabilities

### New Capabilities

- `anonymous-account-auth`: Anonymous account creation, HS256 JWT access tokens with key rotation, opaque RLS-friendly refresh tokens with HMAC-SHA256 hashing, 5-minute rotation grace window with reuse revocation, and device listing/revocation endpoints.
- `backend-rate-limiting`: Per-instance rolling-window HTTP rate limiting keyed by process-salted SHA-256 client IP hashes or `accountId`, returning RFC 9457 `429 RATE_LIMITED` responses with `Retry-After`.
- `android-cloud-account`: Android opt-in cloud account client with Keystore-protected credential storage, Ktor HTTP client configuration, Mutex-serialized 401 refresh, `CLOUD_ACCOUNT` feature flag, and Settings UI.

### Modified Capabilities

- `backend-configuration`: Extend runtime configuration with redacted `AUTH_JWT_SECRET`, optional `AUTH_JWT_PREVIOUS_SECRET`, and `AUTH_TOKEN_PEPPER` keys validated at startup.
- `backend-postgres-persistence`: Extend the `devices` table via `V2__add_device_token_rotation.sql` with `previous_refresh_token_hash` and `previous_refresh_token_expires_at` columns for refresh-token rotation and reuse detection.

## Impact

- **Backend (`:backend`)**: `AppConfig`, `AppDependencies`, `Application.module`, `core/http/RateLimiter.kt`, `features/accounts/` (domain/data/auth/routes), `V2__add_device_token_rotation.sql`, new dependencies `ktor-server-auth` and `nimbus-jose-jwt`.
- **Android (`:app`)**: `gradle/libs.versions.toml`, `app/build.gradle.kts`, `FeatureFlag.kt`, `BuildFeatureFlags`, `backup_rules.xml`, `data_extraction_rules.xml`, cloud account data/domain/infrastructure layers, Settings UI + `src/debug/` previews, `values/strings.xml` and `values-es/strings.xml`.
- **Docs**: `docs/agents/TECH_STACK.md`, `docs/agents/BACKEND.md`, `docs/design/sync-boundary.md`.
- **Shared catalog**: `gradle/libs.versions.toml` adds Ktor Client (`3.6.3`), `ktor-server-auth` (`3.6.3`), and `nimbus-jose-jwt` (`10.11.1`).
