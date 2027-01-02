# Proposal: Invite Links with Expiry and Revocation (#299)

Originating GitHub issue: **#299** (part of epic **#9** — *Shared lists*; implements private, expiring shares required by **#10**).
Design reference: [`docs/design/shared-lists.md`](../../../docs/design/shared-lists.md).

## Why

Category ownership and membership roles (`OWNER`, `EDITOR`, `VIEWER`) are now implemented (`#298`), and `api/openapi.yaml` already defines the five invite endpoints, but owners have no way to generate expiring, revocable invite links and recipients have no way to preview or redeem an invite or land in Tempo via a deep link. Shipping `#299` delivers the complete backend invite lifecycle, privacy-preserving fragment-based invite URLs, web fallback / App Links verification endpoints, and Android invite client + deep-link interception needed before the sharing and join UI (`#300`).

## What Changes

- **Backend (`:backend`):**
  - Add Flyway migration `V7__create_category_invites.sql`:
    - Create `category_invites` (`id`, `category_uid` rejecting the seeded Inbox `00000000-0000-4000-8000-000000000001`, unique `token_hash`, `role` in `('EDITOR', 'VIEWER')`, nullable `created_by` FK `ON DELETE SET NULL`, `created_at`, `expires_at`, nullable `max_uses` in `1..1000`, `use_count`, `revoked_at`) with `ENABLE` + `FORCE ROW LEVEL SECURITY` (owner-only direct access) and `tempo_app` DML grants.
    - Add narrow `SECURITY DEFINER` SQL helpers (`SET search_path = pg_catalog, public, pg_temp`, advisory-locked per `category_uid`, `REVOKE ALL FROM PUBLIC`, granted solely to `tempo_app`): `create_category_invite`, `list_category_invites`, `revoke_category_invite`, `preview_category_invite`, and `redeem_category_invite`.
    - Update `unshare_category_purge` to delete `category_invites` for the unshared category, and update `cleanup_shared_categories_for_deleting_account` to delete `category_invites` on sole-member purge and revoke active invites created by the departing owner on ownership transfer.
  - Add the invite vertical slice inside `features/sharing/` (keeping sharing cohesive with `#298`):
    - `InviteTokenCodec`: generates 32-byte (256-bit) `SecureRandom` base64url (unpadded, 43-char) tokens and computes domain-separated HMAC-SHA256 hex digests keyed with `AppConfig.authTokenPepper`. Raw tokens are never persisted, logged, or exposed in `toString()`.
    - `InviteService`, `InviteRepository` / `PostgresInviteRepository`, `InviteDtos`, `InviteRateLimiters`, and `InviteRoutes` implementing all 5 OpenAPI 3.1 endpoints:
      1. `POST /v1/categories/{categoryUid}/invites` (owner-only, `201 Created`, one-time `token` + `inviteUrl = <INVITE_BASE_URL>/invite#<token>`, `Cache-Control: no-store`).
      2. `GET /v1/categories/{categoryUid}/invites` (owner-only, `200 OK`, active non-revoked/non-expired/non-exhausted invites only, zero raw tokens, `Cache-Control: no-store`).
      3. `DELETE /v1/categories/{categoryUid}/invites/{inviteId}` (owner-only, `204 No Content`, immediate revocation).
      4. `POST /v1/invites/preview` (unauthenticated, salted-IP rate-limited, `200 OK`, returns only `categoryName`, `categoryColor`, `categoryIcon`, `role`, and `expiresAt` — zero `categoryUid`, tasks, sections, members, or owner PII; uniform `404` for unknown/invalid/expired/revoked/exhausted/tombstoned tokens; `400` only for malformed JSON or missing/empty/oversized `token`).
      5. `POST /v1/invites/redeem` (authenticated with active device, dual `accountId` + salted-IP rate-limited, `200 OK`, atomic `use_count` increment + `category_memberships` insert with `joined_txid`/`joined_seq`; uniform `404` for unknown/invalid/expired/revoked/exhausted/tombstoned tokens; `409 Conflict` solely when the invite is active and the caller is already a member or owner, without incrementing `use_count`).
    - `InviteWebRoutes`:
      - `GET /invite`: lightweight unauthenticated HTML fallback page with strict CSP (nonce-authorized inline script, `default-src 'none'`, `connect-src 'none'`, `frame-ancestors 'none'`), `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, `Cache-Control: no-store`, zero token echo or logging. Reads `window.location.hash`, validates base64url token shape, wires *"Open in Tempo"* to `tempo://invite#<token>`, and links to Google Play.
      - `GET /.well-known/assetlinks.json`: unauthenticated Digital Asset Links JSON (`application/json`, `Cache-Control: public, max-age=3600`) driven by `AppConfig` package and SHA-256 certificate fingerprints.
  - Extend `AppConfig` with fail-fast validation for `INVITE_BASE_URL`, `ANDROID_APP_LINKS_PACKAGE`, `ANDROID_APP_LINKS_SHA256_FINGERPRINTS`, and `ANDROID_APP_LINKS_DEBUG_SHA256_FINGERPRINTS`, plus optional pass-through in `.github/workflows/deploy-backend.yml` when GitHub `vars` are configured.
- **Android (`:app`):**
  - Add pure-Kotlin invite domain models (`CategoryInvite`, `CreatedCategoryInvite`, `InvitePreview`, `RedeemedCategoryInvite` with redacted token `toString()`), `InviteLinkParser` (accepting `https://<inviteLinkHost>/invite#<token>`, debug `http://` matching host, and `tempo://invite#<token>`, rejecting query-only/empty/invalid tokens), `CategoryInviteRepository`, and use cases (`CreateCategoryInviteUseCase` defaulting to `EDITOR` / 7 days / `maxUses = 1` with local Inbox guard, `ListCategoryInvitesUseCase`, `RevokeCategoryInviteUseCase`, `PreviewCategoryInviteUseCase`, `RedeemCategoryInviteUseCase`, `ParseInviteLinkUseCase`).
  - Add data layer (`InviteApiClient`, `InviteDtos`, `CategoryInviteRepositoryImpl`, bound in `RepositoryModule`): `previewInvite` runs unauthenticated when `FeatureFlag.CLOUD_ACCOUNT` is enabled; `redeemInvite` requires auth and triggers `syncScheduler.requestImmediateSync()` after success.
  - Wire Android deep links: `manifestPlaceholders["inviteLinkHost"]` in `app/build.gradle.kts`, Android App Links (`android:autoVerify="true"` for `https://${inviteLinkHost}/invite`) + custom scheme (`tempo://invite`) intent filters on `MainActivity` in `AndroidManifest.xml`, and `MainActivity.handleIntent` + in-memory `MainViewModel.pendingInviteToken` handoff (gated by `FeatureFlag.CLOUD_ACCOUNT`, clearing `intent.data`, never logging tokens or persisting them in `SavedStateHandle`).
- **Explicit non-goals:**
  - Sharing & member management Compose sheet, system share sheet integration, Join Flow Compose sheet with EU / non-E2EE privacy notice and anonymous account auto-provisioning, device-local member nicknames, shared chip indicator badge, and `VIEWER` read-only banner (`#300`).
  - Moving tasks into or out of shared categories, move-out confirmation dialog, `nextInstanceId` severing, and re-entry `uid` regeneration (`#301`).
  - Changes to `api/openapi.yaml` or `docs/design/privacy-and-data-protection.md` (existing contract and zero-PII posture are preserved).

## Capabilities

### New Capabilities
- `category-invite-links`: Expiring, revocable bearer invite links for shared categories — creation, active listing, immediate revocation, unauthenticated anti-enumeration preview, authenticated atomic redemption, `category_invites` RLS and `SECURITY DEFINER` helpers, `/invite` HTML fallback and `/.well-known/assetlinks.json`, and Android invite client, use cases, and deep-link interception.

### Modified Capabilities
- `category-sharing-ownership`: Updates unshare purge (`DELETE /v1/categories/{uid}/share`) and account-deletion lifecycle rules (`DELETE /v1/account`) so `category_invites` are purged on unshare and sole-member deletion and active invites created by a departing owner are revoked on ownership transfer.
- `backend-configuration`: Adds `INVITE_BASE_URL`, `ANDROID_APP_LINKS_PACKAGE`, `ANDROID_APP_LINKS_SHA256_FINGERPRINTS`, and `ANDROID_APP_LINKS_DEBUG_SHA256_FINGERPRINTS` with fail-fast validation and safe summary output.
- `backend-rate-limiting`: Adds invite endpoint rate limiting (salted client IP keying for unauthenticated `POST /v1/invites/preview` and `GET /invite`, dual `accountId` + salted client IP keying for `POST /v1/invites/redeem`, and `accountId` keying for owner invite management endpoints).

## Impact

- `:backend`: `V7__create_category_invites.sql`, `core/config/AppConfig.kt`, `core/http/Plugins.kt`, `AppDependencies.kt`, `features/sharing/` (new invite domain/data/application/dto/routes files), `.github/workflows/deploy-backend.yml`, and unit/contract/Testcontainers integration tests.
- `:app`: `app/build.gradle.kts`, `app/src/main/AndroidManifest.xml`, `MainActivity.kt`, `core/ui/MainViewModel.kt`, `core/di/RepositoryModule.kt`, `features/sharing/` (new invite domain/data files), and unit/contract tests.
- Zero Room schema changes.
- Zero OpenAPI schema changes (`api/openapi.yaml` already defines all 5 invite endpoints and schemas).
