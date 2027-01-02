# Design: Invite Links with Expiry and Revocation (#299)

See [`proposal.md`](proposal.md) for motivation and [`docs/design/shared-lists.md`](../../../docs/design/shared-lists.md) for the settled epic `#9` decisions. All 5 invite HTTP endpoints and wire DTOs are already defined in `api/openapi.yaml`; this design implements them without altering the OpenAPI contract or `docs/design/privacy-and-data-protection.md`.

## Context

- `:backend` already has `V6__add_sharing_membership_functions.sql` establishing `uq_category_memberships_single_owner`, transaction-local `pg_advisory_xact_lock(pg_catalog.hashtextextended(p_category_uid::text, 0))`, and `SECURITY DEFINER` helpers pinned to `SET search_path = pg_catalog, public, pg_temp` inside `features/sharing/`.
- `AppConfig` already enforces fail-fast multi-error validation and redacts secrets with `SecretValue`.
- `AccountDeletionWebRoutes` establishes the backend's strict CSP (`nonce`), `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, and `Cache-Control: no-store` pattern for public HTML endpoints.
- `:app` already has `features/sharing/` (`CategorySharingRepository`, `SharingApiClient`, `SharingDtos`, use cases), `FeatureFlag.CLOUD_ACCOUNT`, `MainActivity` (`launchMode="singleTask"`), and `MainViewModel` (holding `pendingNotificationAction`).

## Goals / Non-Goals

**Goals:**
- Enforce cryptographic bearer token secrecy (256-bit `SecureRandom`, URL `#fragment` transport, peppered HMAC-SHA256 storage, zero plaintext logging or `toString()` leaks).
- Enforce anti-enumeration uniformly (`404` across unknown, invalid, expired, revoked, exhausted, and tombstoned tokens on both preview and redeem).
- Serialize invite creation, revocation, redemption, unshare purge, and account-deletion cleanup under the same per-category advisory lock as V6.
- Keep Android deep-link token handoff strictly in memory and gated behind `FeatureFlag.CLOUD_ACCOUNT`.

**Non-Goals:**
- Sharing & member management Compose UI, Join Flow Compose sheet, EU / non-E2EE onboarding dialog, local member nicknames, and shared chip badges (`#300`).
- Moving tasks across the shared/private boundary (`#301`).
- Persisting invite tokens in Room, DataStore, or `SavedStateHandle`.

## Decisions

### 1. Database Schema & V6 Function Updates (`V7__create_category_invites.sql`)

```sql
CREATE TABLE category_invites (
    id UUID PRIMARY KEY,
    category_uid UUID NOT NULL CHECK (category_uid <> '00000000-0000-4000-8000-000000000001'::uuid),
    token_hash TEXT NOT NULL UNIQUE CHECK (length(token_hash) = 64 AND token_hash ~ '^[0-9a-f]{64}$'),
    role TEXT NOT NULL CHECK (role IN ('EDITOR', 'VIEWER')),
    created_by UUID NULL REFERENCES accounts (id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at TIMESTAMPTZ NOT NULL,
    max_uses INTEGER NULL CHECK (max_uses IS NULL OR max_uses BETWEEN 1 AND 1000),
    use_count INTEGER NOT NULL DEFAULT 0 CHECK (use_count >= 0),
    revoked_at TIMESTAMPTZ NULL,
    CHECK (expires_at > created_at),
    CHECK (max_uses IS NULL OR use_count <= max_uses)
);

CREATE INDEX idx_category_invites_category_active
    ON category_invites (category_uid, expires_at)
    WHERE revoked_at IS NULL;
```

- **RLS:** `ALTER TABLE category_invites ENABLE ROW LEVEL SECURITY;` and `FORCE ROW LEVEL SECURITY;` with a single owner-only policy matching `category_memberships` (`category_uid`, `account_id = public.app_current_account_id()`, `role = 'OWNER'`). Grant `SELECT, INSERT, UPDATE, DELETE` on `category_invites` to `tempo_app`.
- **Advisory lock reuse:** Every mutating invite helper acquires `pg_advisory_xact_lock(pg_catalog.hashtextextended(p_category_uid::text, 0))` — identical to V6 — guaranteeing serializability with `unshare_category_purge`, `remove_category_member`, `cleanup_shared_categories_for_deleting_account`, and `merge_category_memberships`.
- **New `SECURITY DEFINER` helpers** (`SET search_path = pg_catalog, public, pg_temp`, `REVOKE ALL FROM PUBLIC`, granted solely to `tempo_app`):
  1. `create_category_invite(p_invite_id UUID, p_category_uid UUID, p_token_hash TEXT, p_role TEXT, p_created_at TIMESTAMPTZ, p_expires_at TIMESTAMPTZ, p_max_uses INTEGER)` — requires active caller context (`42501`), rejects Inbox (`INBOX_FORBIDDEN`), locks `p_category_uid`, verifies live `sync_categories` row (`NOT_FOUND`), verifies caller role is `OWNER` (`FORBIDDEN`), inserts row, returns status.
  2. `list_category_invites(p_category_uid UUID, p_now TIMESTAMPTZ)` — requires active caller context (`42501`), verifies live `sync_categories` row and caller membership (`P0002` → `404`), verifies caller role is `OWNER` (`42501` or status → `403`), returns active invites only (`revoked_at IS NULL AND expires_at > p_now AND (max_uses IS NULL OR use_count < max_uses)`) ordered by `created_at DESC, id ASC`. Never selects `token_hash`.
  3. `revoke_category_invite(p_category_uid UUID, p_invite_id UUID, p_now TIMESTAMPTZ)` — requires active caller context, locks `p_category_uid`, checks live category + caller membership (`NOT_FOUND`), checks `OWNER` (`FORBIDDEN`), updates `revoked_at = p_now` where `id = p_invite_id AND category_uid = p_category_uid AND revoked_at IS NULL`. Returns `REVOKED` or `INVITE_NOT_FOUND` (consistent with `DELETE /members/{id}` returning `404` when absent/already removed).
  4. `preview_category_invite(p_token_hash TEXT, p_now TIMESTAMPTZ)` — unauthenticated helper invoked inside `inSystemTransaction` (explicitly no account context). Looks up active invite joined to live `sync_categories` (`revoked_at IS NULL AND expires_at > p_now AND (max_uses IS NULL OR use_count < max_uses)`), ensuring the category is not tombstoned. Returns only `(category_name, category_color, category_icon, role, expires_at)`. Zero `category_uid`, tasks, sections, members, or owner identifiers leave PostgreSQL.
  5. `redeem_category_invite(p_token_hash TEXT, p_now TIMESTAMPTZ)` — requires active caller context (`42501`). Looks up `category_uid` by `p_token_hash` (returns `INVALID_OR_INACTIVE` if missing so no lock is taken on junk tokens). Acquires `pg_advisory_xact_lock` on `category_uid`, then **re-reads** the invite row and live `sync_categories` row under the lock to prevent TOCTOU races with concurrent revocation, unshare, deletion, or `max_uses = 1` redemption.
     - First validates `revoked_at IS NULL`, `expires_at > p_now`, `max_uses IS NULL OR use_count < max_uses`, and live `sync_categories` row → else returns `INVALID_OR_INACTIVE` (`404`).
     - Next checks if caller already exists in `category_memberships` for `category_uid` → if so, returns `ALREADY_MEMBER` (`409`) **without incrementing `use_count`**.
     - Otherwise inserts `category_memberships(category_uid, v_caller, v_role, p_now, pg_current_xact_id(), nextval('public.sync_change_seq'))`, increments `use_count = use_count + 1`, and returns `(status = 'REDEEMED', category_uid, category_name, role, joined_at)`.
- **V6 helper updates (recreated via `CREATE OR REPLACE FUNCTION` in V7):**
  - `unshare_category_purge`: adds `DELETE FROM public.category_invites WHERE category_uid = p_category_uid;`.
  - `cleanup_shared_categories_for_deleting_account`: on sole-member purge, adds `DELETE FROM public.category_invites WHERE category_uid = v_membership.category_uid;`; on ownership transfer, revokes all active invites for that category (`UPDATE public.category_invites SET revoked_at = NOW() WHERE category_uid = v_membership.category_uid AND revoked_at IS NULL;`) before deleting the departing owner's membership row.
  - `merge_category_memberships`: rewrites `category_invites.created_by` from `p_source_account_id` to `p_target_account_id` under the category advisory lock so invites issued by the merged account are never orphaned as `NULL` when the source account is removed.

*Alternative considered:* Storing a plaintext prefix or returning `categoryUid` in preview. Rejected to preserve strict zero-leakage and anti-enumeration invariants in `api/openapi.yaml`.

### 2. Token Codec & Peppered Hashing (`InviteTokenCodec`)

- Generates 32 random bytes (`SecureRandom`) encoded with `Base64.getUrlEncoder().withoutPadding()` → 43-character `[A-Za-z0-9_-]` token (256 bits of entropy).
- Computes HMAC-SHA256 keyed with `AppConfig.authTokenPepper` over the domain-separated message `"tempo-category-invite-v1:" + token`, formatted as 64-character lowercase hex. Domain separation guarantees invite hashes cannot collide with refresh token hashes derived from the same pepper.
- Raw token wrapper / DTOs (`CreatedCategoryInvite`, `CategoryInviteCreatedResponseDto`, `InviteTokenRequestDto`) override `toString()` to redact `token` and `inviteUrl` (which embeds `#<token>`).
- Strict syntax pre-check in `InviteTokenCodec.isValidTokenSyntax(raw)`: non-empty, length `1..128` for request validation (`400` if violated), and `^[A-Za-z0-9_-]{22,128}$` before hashing/DB lookup (syntactically malformed strings within `1..128` chars still return uniform `404` for anti-enumeration, matching `api/openapi.yaml`).

### 3. Anti-Enumeration & HTTP Error Mapping

| Scenario | Endpoint(s) | Status & `ErrorCode` |
|:---|:---|:---|
| Malformed JSON, missing/empty/`> 128` char `token` | preview, redeem | `400 INVALID_REQUEST` |
| Unknown, bad syntax (`1..128`), expired, revoked, exhausted, tombstoned category | preview, redeem | `404 NOT_FOUND` (identical detail string) |
| Active invite, caller already `OWNER`/`EDITOR`/`VIEWER` | redeem | `409 CONFLICT` (`use_count` unchanged) |
| Seeded Inbox `categoryUid` | create | `422 INBOX_NOT_SHAREABLE` |
| Invalid `role`, `expiresInSeconds` outside `300..2592000`, `maxUses` outside `1..1000` | create | `422 VALIDATION_FAILED` |
| Caller is `EDITOR`/`VIEWER` on category | create, list, revoke | `403 FORBIDDEN` |
| Caller is non-member or category deleted/unshared | create, list, revoke | `404 NOT_FOUND` |
| Invite missing, belongs to other category, or already revoked | revoke | `404 NOT_FOUND` |
| Revoked device session / missing or invalid JWT | create, list, revoke, redeem | `401 UNAUTHORIZED` |
| Rolling-window limit exceeded | all invite & `/invite` routes | `429 RATE_LIMITED` + `Retry-After` |

Note: `InviteService` uses `validateCreateRequest` and `InviteRoutes` validates UUID path parameters (`categoryUid`, `inviteId`) via the existing `requireUuidParam` helper from `SharingRoutes.kt`.

### 4. Transaction Boundaries & Android Side Effects

- **`POST /v1/invites/preview`:** Runs in `databaseClient.inSystemTransaction` (explicitly clears `app.current_account_id`) and calls only `preview_category_invite(tokenHash, now)`.
- **`POST`/`GET`/`DELETE /v1/categories/{categoryUid}/invites*` and `POST /v1/invites/redeem`:** Run in `databaseClient.inAccountTransaction(principal.accountId)` (with `readOnlySnapshot = true` on `list`), checking `requireActiveDevice(scope, principal.deviceId)` first.
- **Rate limits (`InviteRateLimiters`):**
  - `preview` (unauthenticated, salted IP): e.g. `20 / min`.
  - `webFallback` (`GET /invite`, salted IP): e.g. `30 / min`.
  - `redeem` (authenticated, **dual** `accountId` AND salted IP): e.g. `10 / min` per account and `20 / min` per IP.
  - `read` (`list`, `accountId`): `60 / min`.
  - `write` (`create`/`revoke`, `accountId`): `20 / min`.
  - Uses `ClientIpHasher(trustedProxyHops = config.trustedProxyHops)` shared with `AccountRateLimiters` via `AppDependencies`.
- **Android side-effect separation:** `CategoryInviteRepositoryImpl.redeemInvite` executes the Ktor HTTP call outside any Room transaction; only after `InviteResult.Success` is returned and mapped to domain does it invoke `syncScheduler.schedulePeriodicIfActive()` and `syncScheduler.requestImmediateSync()` (best-effort, non-blocking, bypassing the foreground cooldown). Reminder/recurrence state is unaffected directly by redemption — incoming tasks arrive through the existing sync engine (`#294`/`#298`), which owns Room transactions and post-commit scheduler calls.

### 5. Web Fallback (`GET /invite`) & Digital Asset Links (`GET /.well-known/assetlinks.json`)

- **`GET /invite`:**
  - Sets `SkipProblemStatusPagesKey` on HTML responses where needed, per-response 16-byte random CSP nonce, `Content-Security-Policy: default-src 'none'; script-src 'nonce-<n>'; style-src 'nonce-<n>'; connect-src 'none'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'`, `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`, and `Cache-Control: no-store`.
  - Inline script (authorized by nonce) reads `window.location.hash`, strips `#`, checks `/^[A-Za-z0-9_-]{22,128}$/`, and updates the *"Open in Tempo"* anchor `href` to `"tempo://invite#" + token` via DOM API (never `innerHTML`). When no valid fragment is present, it displays an invalid/missing link hint while still showing the Google Play button.
- **`GET /.well-known/assetlinks.json`:**
  - Returns `200 OK`, `Content-Type: application/json`, `Cache-Control: public, max-age=3600`.
  - Emits one `relation: ["delegate_permission/common.handle_all_urls"]` statement per non-empty target: release package (`androidAppLinksPackage`) with `androidAppLinksSha256Fingerprints`, and `<androidAppLinksPackage>.debug` with `androidAppLinksDebugSha256Fingerprints` (when non-empty).

### 6. `AppConfig` Extensions & Deployment Pass-Through

- `INVITE_BASE_URL`: default `http://localhost:8080` in `LOCAL`, `https://tempo.mandrecode.com` in `TESTING`/`PRODUCTION`. Parse with `java.net.URI`; reject blank, missing host, userinfo, non-root path, query, fragment, and non-`https` scheme outside `LOCAL`. Strip trailing `/`.
- `ANDROID_APP_LINKS_PACKAGE`: default `com.mandrecode.tempo`; validate Android package regex `^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$`.
- `ANDROID_APP_LINKS_SHA256_FINGERPRINTS` & `ANDROID_APP_LINKS_DEBUG_SHA256_FINGERPRINTS`: optional comma-separated list validated against `^([0-9A-Fa-f]{2}:){31}[0-9A-Fa-f]{2}$`, normalized to uppercase.
- `deploy-backend.yml`: conditionally append `INVITE_BASE_URL`, `ANDROID_APP_LINKS_PACKAGE`, `ANDROID_APP_LINKS_SHA256_FINGERPRINTS`, and `ANDROID_APP_LINKS_DEBUG_SHA256_FINGERPRINTS` to `ENV_VARS` when corresponding GitHub repository `vars` are non-empty (matching the existing `GOOGLE_WEB_CLIENT_ID` pattern).

### 7. Android Deep-Link & Layer Design

- **Build & Manifest:**
  - `app/build.gradle.kts`: set `manifestPlaceholders["inviteLinkHost"]` from `providers.gradleProperty("tempo.inviteLinkHost").orElse("tempo.mandrecode.com")` and expose `BuildConfig.INVITE_LINK_HOST`.
  - `app/src/main/AndroidManifest.xml` on `MainActivity`:
    1. App Links filter with `android:autoVerify="true"`, `ACTION_VIEW`, `CATEGORY_DEFAULT`, `CATEGORY_BROWSABLE`, `android:scheme="https"`, `android:host="${inviteLinkHost}"`, `android:path="/invite"`.
    2. Custom scheme fallback filter with `ACTION_VIEW`, `CATEGORY_DEFAULT`, `CATEGORY_BROWSABLE`, `android:scheme="tempo"`, `android:host="invite"`.
- **Pure-Kotlin Domain (`features/sharing/domain/`):**
  - `CategoryInviteModels.kt`: `CategoryInvite`, `CreatedCategoryInvite` (redacts `token` and `inviteUrl`), `InvitePreview`, `RedeemedCategoryInvite`, `InviteError`, `InviteResult<T>`.
  - `InviteLinkParser.kt`: parses `https://<inviteLinkHost>/invite#<token>` (and `http://` only when `allowInsecureHttp = true` in debug), plus `tempo://invite#<token>`. Validates path/host/fragment strictly and rejects query-string tokens, blank fragments, or tokens failing `^[A-Za-z0-9_-]{22,128}$`.
  - `CategoryInviteRepository.kt` & `CategoryInviteUseCases.kt`: `CreateCategoryInviteUseCase` (defaults: `role = ShareableRole.EDITOR`, `expiresInSeconds = 604_800`, `maxUses = 1`; rejects `INBOX_CATEGORY_UID` locally), `ListCategoryInvitesUseCase`, `RevokeCategoryInviteUseCase`, `PreviewCategoryInviteUseCase`, `RedeemCategoryInviteUseCase`, `ParseInviteLinkUseCase`.
- **Data (`features/sharing/data/`):**
  - `InviteDtos.kt` matching `api/openapi.yaml` verbatim (with `token`/`inviteUrl` redacted in `toString()`).
  - `InviteApiClient.kt` enforcing `https://` in non-debug builds, returning `InviteError.Disabled` when `baseUrl` is blank, calling `POST /v1/invites/preview` without an `Authorization` header, and calling the other 4 endpoints with `BearerAuth`.
  - `CategoryInviteRepositoryImpl.kt` bound in `RepositoryModule.kt`. Uses `CloudAccountRepository` for access token retrieval (matching `CategorySharingRepositoryImpl`) and checks `FeatureFlag.CLOUD_ACCOUNT` before network calls.
- **`MainActivity` & `MainViewModel` Handoff:**
  - `MainViewModel` exposes `pendingInviteToken: StateFlow<String?>` with `setPendingInviteToken(token)` and `consumePendingInviteToken()` backed **strictly in memory** (never written to `SavedStateHandle`, preventing token persistence in OS state bundles).
  - `MainActivity.handleIntent(intent)` checks `intent.action == Intent.ACTION_VIEW` and `intent.data != null`: when `featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT)`, parses with `InviteLinkParser` (using `BuildConfig.INVITE_LINK_HOST`, `allowInsecureHttp = BuildConfig.DEBUG`); on match, clears `intent.data = null` and passes the token to `mainViewModel.setPendingInviteToken(token)` (never logging the URI or token). Notice: `#300` will attach the Join Flow Compose sheet to `pendingInviteToken`.

## Risks / Trade-offs

- **Risk:** In-memory per-instance rate limiters reset on Cloud Run cold start or scale across instances. → **Mitigation:** Accepted baseline for 2.0 (`backend-rate-limiting`); combined with 256-bit `SecureRandom` tokens, brute-force enumeration remains infeasible.
- **Risk:** `ANDROID_APP_LINKS_SHA256_FINGERPRINTS` not yet populated in testing/production causes App Links auto-verification to fall back to the browser. → **Mitigation:** `GET /invite` renders the lightweight HTML page with *"Open in Tempo"* (`tempo://invite#<token>`) and Google Play links so invite links still work cleanly before signing fingerprints are configured.
- **Risk:** Calling `POST /v1/invites/redeem` with an expired/revoked token by an existing member could leak whether they are a member if checked in the wrong order. → **Mitigation:** `redeem_category_invite` strictly validates active invite state and live category existence **before** checking existing membership.
- **Risk:** Process death between tapping an invite link and opening the Join sheet drops `pendingInviteToken`. → **Mitigation:** Deliberate security trade-off — bearer invite tokens must never be persisted to `SavedStateHandle` bundles; the user can simply re-tap the invite link.
- **Risk:** `tempo.mandrecode.com` DNS/hosting routing may not yet point to the Cloud Run service in testing. → **Mitigation:** `INVITE_BASE_URL` and `manifestPlaceholders["inviteLinkHost"]` are configurable per environment, and `tempo://invite#<token>` works unconditionally.

## Migration Plan

1. Deploy `V7__create_category_invites.sql` via the pre-deploy Flyway Cloud Run Job (`MigrateMainKt`). It is purely additive (`CREATE TABLE`, new functions, and backward-compatible `CREATE OR REPLACE` updates to V6 purge/cleanup helpers that only touch the new empty table when no invites exist).
2. Deploy the new `:backend` revision with optional `INVITE_BASE_URL` / App Links env vars.
3. Ship `:app` changes gated behind `FeatureFlag.CLOUD_ACCOUNT` (debug on, release off until 2.0 rollout).
4. **Rollback:** Reverting the `:backend` revision leaves `category_invites` unused and harmless; the table has no foreign-key references from existing V5/V6 tables. Reverting `:app` removes deep-link filters cleanly.
