## Context

Issue #292 builds directly on #290 (`feat/290-anonymous-account-auth`, anonymous device accounts + HS256 JWT + opaque refresh tokens + rate limiting) and #291 (`feat/291-block-store-cloud-secrets`, E2EE Block Store transfer). Tempo must remain local-first, anonymous by default, and store **zero email addresses or personal profile data** on its backend.

## Goals / Non-Goals

**Goals:**
- Link an optional Google identity (plus an Apple-ready seam) to an existing anonymous account using only the opaque verified `(provider, provider_subject)` pair.
- Recover an existing linked account on a fresh device via `POST /v1/auth/sign-in` without losing registered devices or breaking RLS.
- Handle linking a provider identity already attached to a different account safely: silent switch when source has no cloud data, explicit `409 ACCOUNT_MERGE_REQUIRED` confirmation when source has cloud data, atomic merge via `merge_account_core` when confirmed.
- Keep `tempo_app` strictly `NOBYPASSRLS` by encapsulating cross-account resolution and merge in narrow `SECURITY DEFINER` PostgreSQL functions owned by `tempo_migrator` with pinned `search_path`.
- Gate all Android UI/flows behind `FeatureFlag.CLOUD_ACCOUNT` with `TEMPO_GOOGLE_WEB_CLIENT_ID` BuildConfig override.

**Non-Goals:**
- Storing email, name, or avatar URL on the backend.
- Implementing live Apple Sign-In UI or production Apple JWKS verification beyond the `AppleIdTokenVerifier` seam.
- Merging shared-list domain tables that do not exist yet (exposed via `AccountMergeParticipant` interface for Phase 4/5).

## Decisions

### 1. Database Schema & Narrow `SECURITY DEFINER` Functions (`V3__create_linked_identities.sql`)
- Table `linked_identities`:
  - `id UUID PRIMARY KEY`
  - `account_id UUID NOT NULL REFERENCES accounts (id) ON DELETE CASCADE`
  - `provider TEXT NOT NULL CHECK (provider IN ('google', 'apple'))`
  - `provider_subject TEXT NOT NULL CHECK (length(trim(provider_subject)) > 0)`
  - `created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()`
  - `UNIQUE (provider, provider_subject)`
  - `UNIQUE (account_id, provider)`
- `ALTER TABLE linked_identities ENABLE ROW LEVEL SECURITY;` and `FORCE ROW LEVEL SECURITY;` with policy checking `account_id = app_current_account_id()`.
- Explicit `SELECT, INSERT, UPDATE, DELETE` grants on `linked_identities` to `tempo_app`.
- Narrow `SECURITY DEFINER` functions owned by `tempo_migrator`, `SET search_path = public`, `REVOKE ALL FROM PUBLIC`, `GRANT EXECUTE TO tempo_app`:
  - `resolve_account_by_linked_identity(p_provider TEXT, p_subject TEXT) RETURNS UUID`: looks up the single owning `account_id` for a verified `(provider, provider_subject)` without opening unrestricted cross-tenant reads to `tempo_app`.
  - `merge_account_core(p_source_account_id UUID, p_target_account_id UUID) RETURNS VOID`: atomically reassigns `devices` from source to target, moves non-conflicting `linked_identities` (skipping providers already present on target), and deletes `accounts WHERE id = p_source_account_id` (cascading any remaining source-owned rows). Rejects equal/null UUIDs.

### 2. OIDC Token Verification (`OidcTokenVerifier`)
- Reuse `com.nimbusds:nimbus-jose-jwt` (`10.11.1`, already in `gradle/libs.versions.toml`).
- `GoogleIdTokenVerifier`: fetches and caches Google's JWKS (supporting key rotation on unknown `kid` with throttled refresh), verifies RS256 signature, checks `iss` (`https://accounts.google.com` or `accounts.google.com`), verifies `aud` matches one of configured `GOOGLE_OAUTH_CLIENT_IDS` (comma-separated env var; optional/empty locally disables Google verification cleanly with a structured error), checks `exp` (with small clock skew), and returns ONLY the opaque `sub` claim. Never logs raw ID tokens or `email` claims.
- `AppleIdTokenVerifier`: clean seam/stub returning a structured error when Apple linking is unconfigured.

### 3. `AccountMergeParticipant` Extension Seam
- `interface AccountMergeParticipant { suspend fun hasCloudData(accountId: UUID): Boolean; suspend fun mergeInto(sourceAccountId: UUID, targetAccountId: UUID) }`
- Injected as `List<AccountMergeParticipant>` into account linking service (default empty list until Phase 4/5 registers shared-list tables).
- Before switching/merging across accounts, evaluates `participants.any { it.hasCloudData(sourceAccountId) }`. When `confirmMerge == true`, runs participant merges alongside `merge_account_core`.

### 4. API Contract & Outcomes
- `GET /v1/account` (Bearer JWT, active caller device verified) -> `200 OK`: `{ accountId, createdAt, linkedProviders: ["google"], deviceCount }`.
- `POST /v1/account/link` (Bearer JWT, rate-limited per `accountId`, body `{ provider, idToken, confirmMerge: Boolean = false }`):
  - Provider identity unlinked -> insert inside `inAccountTransaction(caller.accountId)`, return `200 OK` `{ outcome: "LINKED", accountId, linkedProviders }`.
  - Already linked to `caller.accountId` -> idempotent `200 OK` `{ outcome: "ALREADY_LINKED", accountId, linkedProviders }`.
  - Linked to different `targetAccountId`:
    - If `!hasCloudData(source)` -> atomically switch caller's device to `targetAccountId` and delete empty source account, issue fresh tokens for `(targetAccountId, caller.deviceId)`, return `200 OK` `{ outcome: "SWITCHED", accountId: targetAccountId, deviceId: caller.deviceId, accessToken, refreshToken, tokenType: "Bearer", expiresAt, linkedProviders }`.
    - If `hasCloudData(source) && !confirmMerge` -> return `409 Conflict` RFC 9457 `ProblemDetails` (`code = "ACCOUNT_MERGE_REQUIRED"`, `retryable = false`), no state mutated.
    - If `confirmMerge == true` -> atomically merge participants + `merge_account_core(source, target)`, issue fresh tokens for `(targetAccountId, caller.deviceId)`, return `200 OK` `{ outcome: "MERGED", ... }`.
- `POST /v1/auth/sign-in` (unauthenticated, rate-limited by salted client IP hash, body `{ provider, idToken }`):
  - Verifies OIDC token, resolves `targetAccountId` via `resolve_account_by_linked_identity`.
  - If `null` -> `404 NOT_FOUND`.
  - Otherwise registers a new device under `targetAccountId` and returns `200 OK` with fresh `AuthTokensResponse` (`accountId`, `deviceId`, `accessToken`, `refreshToken`, `tokenType: "Bearer"`, `expiresAt`).

### 5. Android Credential Manager Integration
- Uses `androidx.credentials:credentials:1.6.0`, `credentials-play-services-auth:1.6.0`, and `com.google.android.libraries.identity.googleid:googleid:1.2.1`.
- `TEMPO_GOOGLE_WEB_CLIENT_ID` BuildConfig field (default `""`, overridable via `-Ptempo.googleWebClientId=...`).
- Sends **only** `{ provider, idToken, confirmMerge }` (or `{ provider, idToken }` for sign-in) to the backend. An optional display label returned by Credential Manager may be cached strictly device-locally (e.g., inside `KeystoreCloudCredentialStore` or excluded prefs, never sent over the network or logged).
- Surfaces explicit merge confirmation dialog on `409 ACCOUNT_MERGE_REQUIRED`.

## Risks / Trade-offs

- **`SECURITY DEFINER` surface area** -> Keep both SQL functions minimal, pin `SET search_path = public`, revoke `PUBLIC` execute, grant only to `tempo_app`, and cover cross-account isolation/merge semantics with real PostgreSQL 17 Testcontainers tests.
- **Unconfigured `GOOGLE_OAUTH_CLIENT_IDS` / `TEMPO_GOOGLE_WEB_CLIENT_ID` in dev builds** -> Fail gracefully with structured error / disabled button message instead of crashing startup or local-first features.
