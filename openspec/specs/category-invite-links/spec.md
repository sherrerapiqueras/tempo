# category-invite-links Specification

## Purpose

Defines expiring and revocable category invite links, peppered HMAC-SHA256 bearer tokens in URL fragments, unauthenticated anti-enumeration previews, atomic redemption, web fallback and Digital Asset Links, and Android invite client and deep-link interception (#299).

## Requirements

### Requirement: Owner-only invite creation, active listing, and immediate revocation
The backend SHALL allow only the `OWNER` of an active, non-tombstoned, non-Inbox shared category to create expiring invite links (`POST /v1/categories/{categoryUid}/invites`), list active invites (`GET /v1/categories/{categoryUid}/invites`), and revoke an invite immediately (`DELETE /v1/categories/{categoryUid}/invites/{inviteId}`). All JSON responses MUST include `Cache-Control: no-store`.

#### Scenario: Owner creates an invite link with role, expiry, and use limit
- **WHEN** the `OWNER` sends `POST /v1/categories/{uid}/invites` with `role` in `EDITOR` or `VIEWER`, `expiresInSeconds` in `300..2592000` (default `604800`), and `maxUses` either `null` or in `1..1000`
- **THEN** the backend returns `201 Created` with `Cache-Control: no-store`, the invite metadata (`inviteId`, `categoryUid`, `role`, `createdAt`, `expiresAt`, `maxUses`, `useCount = 0`), the one-time raw `token`, and `inviteUrl = <INVITE_BASE_URL>/invite#<token>`

#### Scenario: Active invite listing omits raw tokens and inactive invites
- **WHEN** the `OWNER` calls `GET /v1/categories/{uid}/invites` while the category has active, expired, revoked, and exhausted invites
- **THEN** the backend returns `200 OK` with `Cache-Control: no-store` containing only non-revoked, non-expired, non-exhausted invites and zero raw `token` or `inviteUrl` values

#### Scenario: Revoking an invite takes effect immediately
- **WHEN** the `OWNER` calls `DELETE /v1/categories/{uid}/invites/{inviteId}` for an active invite
- **THEN** the backend returns `204 No Content`, omits the invite from subsequent listings, and rejects subsequent preview and redemption attempts using that invite's token with `404 Not Found`

#### Scenario: Revoking an unknown or already-revoked invite returns 404
- **WHEN** the `OWNER` calls `DELETE /v1/categories/{uid}/invites/{inviteId}` for an invite that does not exist, belongs to another category, or is already revoked
- **THEN** the backend returns `404 Not Found` with `code = "NOT_FOUND"`

#### Scenario: Non-owner, non-member, Inbox, and out-of-range requests are rejected
- **WHEN** an `EDITOR` or `VIEWER` calls create/list/revoke, or a non-member calls them, or the `OWNER` requests the seeded Inbox (`00000000-0000-4000-8000-000000000001`), or `expiresInSeconds`/`maxUses` are out of range
- **THEN** `EDITOR`/`VIEWER` receive `403 Forbidden`, non-members receive `404 Not Found`, Inbox requests receive `422 Unprocessable Entity` with `code = "INBOX_NOT_SHAREABLE"`, and out-of-range parameters receive `422 Unprocessable Entity` with `code = "VALIDATION_FAILED"`

### Requirement: Cryptographic token generation, peppered HMAC-SHA256 storage, and fragment-only URLs
Invite bearer tokens MUST be generated from a cryptographically secure random source with at least 256 bits of entropy, encoded as unpadded base64url strings, placed exclusively in the URL `#fragment` (`<INVITE_BASE_URL>/invite#<token>`), and persisted solely as keyed HMAC-SHA256 digests derived from the server pepper. Raw tokens MUST NOT be logged, stored in plaintext, or emitted by `toString()`.

#### Scenario: Database stores only peppered token digest
- **WHEN** an invite is created and the `category_invites` row is inspected directly
- **THEN** `token_hash` is a 64-character lowercase hex HMAC-SHA256 digest and does not contain the raw token string

#### Scenario: Invite URL keeps bearer token in fragment only
- **WHEN** an invite is created with `INVITE_BASE_URL=https://tempo.mandrecode.com`
- **THEN** `inviteUrl` begins with `https://tempo.mandrecode.com/invite#` followed by the raw token, with zero token characters in the path or query string

### Requirement: Unauthenticated anti-enumeration invite preview
The backend SHALL expose `POST /v1/invites/preview` without authentication, accepting the bearer token exclusively in the JSON request body. A valid active invite SHALL return only display metadata (`categoryName`, `categoryColor`, `categoryIcon`, `role`, `expiresAt`) with `Cache-Control: no-store` and zero `categoryUid`, tasks, sections, members, or owner PII.

#### Scenario: Valid invite returns minimal preview metadata
- **WHEN** an unauthenticated caller posts an active invite's `token` to `POST /v1/invites/preview`
- **THEN** the backend returns `200 OK` with `Cache-Control: no-store` containing only `categoryName`, `categoryColor`, `categoryIcon`, `role`, and `expiresAt`

#### Scenario: Invalid, unknown, expired, revoked, exhausted, or tombstoned tokens return identical 404
- **WHEN** a caller posts an unknown, syntactically invalid, expired, revoked, exhausted, or tombstoned-category invite token to `POST /v1/invites/preview`
- **THEN** the backend returns `404 Not Found` with the same `code = "NOT_FOUND"` and generic error message in every case

#### Scenario: Malformed JSON or missing/empty/oversized token returns 400
- **WHEN** a caller sends malformed JSON or a missing, blank, or oversized (`> 128` chars) `token` to `POST /v1/invites/preview`
- **THEN** the backend returns `400 Bad Request` with `code = "INVALID_REQUEST"`

### Requirement: Authenticated atomic invite redemption
The backend SHALL expose `POST /v1/invites/redeem` requiring `BearerAuth` and an active registered device, accepting the bearer token exclusively in the JSON request body. Redemption SHALL atomically verify invite validity, add the caller to `category_memberships` with the invite's role and fresh sync join cursor metadata (`joined_txid`, `joined_seq`), and increment `use_count`.

#### Scenario: Valid redemption grants membership visible on next sync pull
- **WHEN** an authenticated non-member redeems an active invite via `POST /v1/invites/redeem`
- **THEN** the backend returns `200 OK` with `Cache-Control: no-store`, `categoryUid`, `categoryName`, `role`, and `joinedAt`, increments `use_count` by 1, and makes the shared category visible in the caller's next `GET /v1/sync/pull`

#### Scenario: Concurrent redemptions enforce maxUses atomically
- **WHEN** two distinct non-member accounts simultaneously redeem an active invite with `maxUses = 1`
- **THEN** exactly one request succeeds with `200 OK` (`use_count = 1`), the other receives `404 Not Found`, and only one new membership row is created

#### Scenario: Existing member receives 409 without consuming a use
- **WHEN** an account that is already an `OWNER`, `EDITOR`, or `VIEWER` of the category redeems an active invite for that category
- **THEN** the backend returns `409 Conflict` with `code = "CONFLICT"` and `use_count` is NOT incremented

#### Scenario: Invalid or inactive token takes precedence over membership conflict check
- **WHEN** an existing member or non-member submits an unknown, invalid, expired, revoked, exhausted, or tombstoned-category token to `POST /v1/invites/redeem`
- **THEN** the backend returns `404 Not Found` with the same `code = "NOT_FOUND"` in every case

### Requirement: Database Row-Level Security and narrow helper isolation on category invites
The `category_invites` table MUST enforce `ENABLE ROW LEVEL SECURITY` and `FORCE ROW LEVEL SECURITY` restricting direct runtime access to the category's `OWNER`, with cross-account preview and redemption encapsulated inside narrow `SECURITY DEFINER` PostgreSQL helpers pinned to `SET search_path = pg_catalog, public, pg_temp` and granted solely to `tempo_app`.

#### Scenario: Non-owner and unset-context queries cannot read or mutate category_invites
- **WHEN** the runtime `tempo_app` role queries `category_invites` directly with no active account context or as an `EDITOR`, `VIEWER`, or non-member
- **THEN** zero invite rows are returned and mutations are rejected by RLS

### Requirement: Backend web invite fallback and Digital Asset Links
The backend SHALL serve an unauthenticated HTML fallback page at `GET /invite` and Digital Asset Links metadata at `GET /.well-known/assetlinks.json`. The `/invite` response MUST apply strict security headers (`Content-Security-Policy` with per-response nonce, `default-src 'none'`, `connect-src 'none'`, `frame-ancestors 'none'`, `X-Frame-Options: DENY`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`, `Cache-Control: no-store`) and MUST never echo or log invite tokens.

#### Scenario: Fallback HTML handles fragment client-side without leaking tokens
- **WHEN** a browser requests `GET /invite`
- **THEN** the backend returns `200 OK` `text/html; charset=utf-8` with the strict CSP and security headers, containing a nonce-authorized script that reads `window.location.hash`, validates base64url token syntax, wires *"Open in Tempo"* to `tempo://invite#<token>`, and provides a Google Play fallback link

#### Scenario: Digital Asset Links reflects configured Android package and fingerprints
- **WHEN** a client requests `GET /.well-known/assetlinks.json`
- **THEN** the backend returns `200 OK` `application/json` with `Cache-Control: public, max-age=3600` containing `delegate_permission/common.handle_all_urls` statements for the configured release and optional debug package names and SHA-256 certificate fingerprints

### Requirement: Android invite client, domain use cases, and deep-link interception
On Android, the app SHALL provide pure-Kotlin invite domain models (redacting raw tokens in `toString()`), link parsing, repository, and use cases, plus an HTTP invite client and `MainActivity` deep-link handling for `https://<inviteLinkHost>/invite#<token>` (App Links) and `tempo://invite#<token>`.

#### Scenario: Deep link parser accepts fragment tokens and rejects query-only or malformed links
- **WHEN** `InviteLinkParser` parses `https://<inviteLinkHost>/invite#<validToken>`, `tempo://invite#<validToken>`, `https://<inviteLinkHost>/invite?token=<validToken>`, or `https://<inviteLinkHost>/invite#`
- **THEN** the two fragment links return the extracted token, while the query-only and empty-fragment links return `null`

#### Scenario: Feature flag gates deep-link handoff and token stays in memory only
- **WHEN** `MainActivity` receives a valid invite deep link in `onCreate` or `onNewIntent`
- **THEN** if `FeatureFlag.CLOUD_ACCOUNT` is enabled, the raw token is stored only in memory on `MainViewModel.pendingInviteToken` (never persisted in `SavedStateHandle` and never logged) and `intent.data` is cleared; if the flag is disabled, the intent is ignored

#### Scenario: Default invite creation enforces Inbox guard and settled defaults
- **WHEN** `CreateCategoryInviteUseCase` is invoked with default parameters for a valid category or for the seeded Inbox
- **THEN** defaults resolve to role `EDITOR`, expiry `7 days` (`604800` seconds), and `maxUses = 1`, while seeded Inbox calls fail locally without issuing a network request

#### Scenario: Successful invite redemption triggers immediate sync
- **WHEN** `CategoryInviteRepositoryImpl.redeemInvite` succeeds on a valid invite token
- **THEN** the repository triggers `syncScheduler.requestImmediateSync()` after the network call returns and yields the redeemed category metadata
