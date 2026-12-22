# Tasks

## 1. Base Setup & Approved Dependencies

- [x] 1.1 Branch `feat/290-anonymous-account-auth` from `origin/main` and verify environment status (JDK 25, Docker availability).
- [x] 1.2 Create OpenSpec change `feat-290-anonymous-account-auth` (`proposal.md`, delta `specs/`, `design.md`, `tasks.md`) and validate with `openspec validate feat-290-anonymous-account-auth`.
- [x] 1.3 Add Ktor Client (`3.6.3`), `ktor-server-auth` (`3.6.3`), and `nimbus-jose-jwt` (`10.11.1`) to `gradle/libs.versions.toml` and update `docs/agents/TECH_STACK.md`, `docs/agents/BACKEND.md`, and `docs/design/sync-boundary.md` (adding `tempo_cloud_secret_prefs` as `Never, under any circumstances`).

## 2. Backend Implementation (`:backend`)

- [ ] 2.1 Extend `AppConfig` with redacted `AUTH_JWT_SECRET`, optional `AUTH_JWT_PREVIOUS_SECRET`, and `AUTH_TOKEN_PEPPER` (local defaults only in `LOCAL`, required in `TESTING`/`PRODUCTION`/unset), plus unit tests in `AppConfigTest`. Verify with `./gradlew :backend:test`.
- [ ] 2.2 Add Flyway migration `V2__add_device_token_rotation.sql` adding `previous_refresh_token_hash TEXT NULL` and `previous_refresh_token_expires_at TIMESTAMPTZ NULL` to `devices`, update `DevicesTable`, `Device`, `DeviceRepository`, and `PostgresDeviceRepository`, and add Testcontainers migration/RLS/rotation tests. Verify with `./gradlew :backend:test` in a Docker-enabled environment/CI.
- [ ] 2.3 Implement `core/http/RateLimiter.kt` (`RateLimiter` interface, rolling-window in-memory implementation, process-salted SHA-256 IP hashing helper, `429 ProblemDetails` + `Retry-After` response helper) with unit tests verifying window expiry, isolation, and non-logging of raw IPs. Verify with `./gradlew :backend:test`.
- [ ] 2.4 Implement JWT access-token service (`nimbus-jose-jwt`, HS256, 15m TTL, `kid` header, active + previous secret rotation, claims `sub`/`did`/`iss`/`iat`/`exp`) and opaque refresh-token service (`tmp_rt_<accountId>_<deviceId>_<32-byte-base64url>`, HMAC-SHA256 with `AUTH_TOKEN_PEPPER`, constant-time compare) with thorough unit tests. Verify with `./gradlew :backend:test`.
- [ ] 2.5 Wire Ktor `Authentication` (`ktor-server-auth`), `POST /v1/accounts`, `POST /v1/auth/refresh` (RLS-scoped rotation, 5m grace window, post-grace revocation), `GET /v1/account/devices`, and `DELETE /v1/account/devices/{deviceId}` (rate-limited by `accountId`), plus route tests via `testApplication` covering happy paths, rotation/reuse, 401/404/400/429 responses, and `ProblemDetails`. Verify with `./gradlew :backend:test :backend:detekt :backend:ktlintCheck :backend:koverVerify`.

## 3. Android Implementation (`:app`)

- [ ] 3.1 Add `FeatureFlag.CLOUD_ACCOUNT` (`activationIssue = 274`, `debug = true`, `release = false`) and `TEMPO_API_BASE_URL` `BuildConfig` (`http://10.0.2.2:8080` debug default, `-Ptempo.apiBaseUrl` override, empty release default), plus Ktor Client dependencies in `app/build.gradle.kts`. Verify with `./gradlew :app:compileDebugKotlin`.
- [ ] 3.2 Implement `KeystoreCloudCredentialStore` (`tempo_cloud_secret_prefs`, dual-alias AES-256-GCM wrapping matching `KeystoreBackupPassphraseStore`), exclude `tempo_cloud_secret_prefs.xml` in `backup_rules.xml` and `data_extraction_rules.xml`, bind in DI, and add unit tests covering save/read/rotate/clear and fail-closed invalidation. Verify with `./gradlew testDebugUnitTest`.
- [ ] 3.3 Implement Ktor Client API service and `CloudAccountRepository` (with `Mutex`-serialized `401` refresh and credential wipe on `401` from `/v1/auth/refresh`) plus `ktor-client-mock` unit tests including concurrent 401 refresh coalescing. Verify with `./gradlew testDebugUnitTest`.
- [ ] 3.4 Add feature-flagged **Settings → Cloud Account** UI (create account opt-in, device list, revoke device), `src/debug/` previews, and matching strings in `values/strings.xml` and `values-es/strings.xml`. Verify with `./gradlew testDebugUnitTest lintDebug`.

## 4. Integration & Quality Gate Verification

- [ ] 4.1 Run `openspec validate feat-290-anonymous-account-auth --strict` and fix any validation errors.
- [ ] 4.2 Run `./gradlew ktlintFormat`, `./gradlew ktlintCheck`, `./gradlew :app:detekt`, `./gradlew :backend:detekt`, `./gradlew testDebugUnitTest`, `./gradlew :backend:build`, `./gradlew :backend:koverVerify`, `./gradlew lintDebug`, and confirm CI runs Testcontainers integration tests if Docker is unavailable locally.

## Workflow follow-up

- Review PR diff against `main` per `AGENTS.md` Review Loop before marking ready.
- Archive `feat-290-anonymous-account-auth` via `openspec-archive-change` once implementation and required verification (including CI/Testcontainers) complete.
