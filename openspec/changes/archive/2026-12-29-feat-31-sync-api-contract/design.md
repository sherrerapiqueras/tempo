## Context

The governing specifications are already merged on `main`:
- `docs/design/sync-boundary.md` (`#278`): 2.0 syncs shared `categories`, `task_sections`, `tasks`, and provenance-filtered `tombstones`; rejects Inbox `uid` `00000000-0000-4000-8000-000000000001`; enforces 180-day tombstone purge and stale-cursor rejection.
- `docs/design/conflict-resolution.md` (`#29`): server-authoritative 3-way field-level merge, sparse patches + `baseVersion`, atomic field groups, clamped LWW (`+5 min` skew tolerance), delete-wins tombstones, fractional `rank: String`, deterministic UUIDv5 recurring spawns + `spawnEpoch`, idempotency keys per push batch.
- `docs/agents/BACKEND.md` & live `:backend` (`#287`, `#290`, `#292`, `#293`): health probes, accounts/auth/link/export/delete routes, and RFC 9457 `ProblemDetails` with 12 `ErrorCode` enum values.
- `openspec/changes/feat-324-spaces/proposal.md`: `spaceUid` is user-scoped metadata and must never travel inside a shared category payload.

## Goals / Non-Goals

**Goals:**
- Single hand-written OpenAPI 3.1.0 contract (`api/openapi.yaml`) reviewed in PRs with zero route-annotation codegen.
- Exact 1:1 parity with all currently implemented `:backend` endpoints and DTOs.
- Complete delta sync, conflict-merge, sharing, membership, and invite endpoint contracts for 2.0.
- Additive 2.1 (`SPACE`) and 3.0 full-account-sync entity schemas referenced cleanly with zero unused components.
- Fast, blocking CI validation via pinned `@redocly/cli@2.99.0` without touching Gradle or `libs.versions.toml`.

**Non-Goals:**
- Implementing Ktor sync/sharing routes (`#296`, `#298`, `#299`).
- Adding contract tests (`#297`) or Android client sync code (`#294`, `#659`).
- Realtime WebSocket/SSE/FCM push (`#311`, 2.1/3.0).

## Decisions

### 1. Hand-written OpenAPI 3.1.0 validated by `@redocly/cli@2.99.0`
- Uses native OpenAPI 3.1 / JSON Schema 2020-12 nullability (`type: [string, "null"]`) instead of OpenAPI 3.0 `nullable: true`.
- `api/redocly.yaml` extends `recommended`, enforces `no-unresolved-refs: error`, `no-unused-components: error`, `operation-operationId: error`, and disables `info-license` since the repository does not carry an OSS license file.
- `backend-check` runs `npx --yes @redocly/cli@2.99.0 lint api/openapi.yaml --config=api/redocly.yaml`. No Node setup step is required because `ubuntu-latest` ships Node 20+, and `scripts/ci/classify-changed-paths.sh` already routes `api/**` to `backend-check`.

### 2. Delta Sync (`GET /v1/sync/pull`, `POST /v1/sync/push`)
- `GET /v1/sync/pull` uses query params `cursor` (opaque base64url monotonic server cursor), `limit` (`1..500`, default `100`), and `fullResync` (default `false`). Returns `cursor`, `hasMore`, `serverTime`, `tombstoneRetentionDays` (`180`), `changes`, and `memberships`.
- `POST /v1/sync/push` accepts `idempotencyKey` (UUID), optional `cursor` (enforcing 180-day stale-cursor rejection with `410 SYNC_CURSOR_EXPIRED`), and `1..100` mutations (`uid`, `entityType`, `operation: UPSERT | DELETE`, `baseVersion`, `clientUpdatedAt`, optional sparse `patch`). Returns per-item outcomes (`APPLIED | MERGED | TOMBSTONED | REJECTED`) so clients can retire journal entries individually without head-of-line blocking.
- Atomic field groups are enforced structurally in the spec descriptions and patch semantics (`tasks`: Completion, Recurrence, Placement; `settings` 3.0: Completed-task retention).

### 3. Invite Preview & Redemption Keep Bearer Tokens Out of URLs
- `POST /v1/invites/preview` is unauthenticated and rate-limited, taking `{ "token": "..." }` in the JSON body so bearer invite tokens never appear in URL paths, access logs, or `ProblemDetails.instance`. Returns only safe list preview metadata (`categoryName`, `categoryColor`, `categoryIcon`, `role`, `expiresAt`), `Cache-Control: no-store`, and `404 NOT_FOUND` uniformly on unknown, expired, revoked, or exhausted tokens.
- `POST /v1/invites/redeem` requires `BearerAuth` and takes `{ "token": "..." }` in the JSON body. Clients ensure an anonymous account first via `POST /v1/accounts` (preserving the same 1-tap UX while keeping authentication, auditing, and rate limiting clean and uniform). Returns `404 NOT_FOUND` uniformly for unknown, expired, revoked, or exhausted tokens; `409 CONFLICT` is reserved solely for callers who are already members/owners of the category.

### 4. Exact Parity with Existing `:backend` Routes + Additive 2.1/3.0 Schemas
- Existing DTOs (`HealthResponse`, `AuthTokensResponse`, `RefreshTokenRequest`, `SignInRequest`, `AccountSummaryResponse`, `AccountLinkRequest`, `AccountLinkResponse`, `DeviceListResponse`, `DeviceSummaryDto`, `AccountExportResponse`, `ProblemDetails`, all 12 `ErrorCode` values) are modeled verbatim.
- `SyncEntityType`, `SyncRecordEnvelope`, and `SyncEntityPatch` include 2.0 (`CATEGORY`, `TASK_SECTION`, `TASK`), 2.1 (`SPACE`), and 3.0 (`HABIT`, `HABIT_CHAIN`, `HABIT_COMPLETION`, `HABIT_CHAIN_MEMBER`, `FOCUS_SESSION`, `TASK_ATTACHMENT`, `USER_SETTINGS`) schemas so every component is actively referenced and future milestones remain additive.

## Risks / Trade-offs

- **CI workflow edit triggers both halves:** Editing `.github/workflows/ci.yml` causes both Android and Backend CI to run on this PR; `:app` remains untouched and `:backend` only adds `Cache-Control: no-store` via `respondNoStore` in `AccountRoutes.kt` (+ test assertions), keeping all checks green.
- **Manual `info.version` discipline:** Bump `info.version` in spec PRs (`api/README.md`) independently of Android `release-please` SemVer.
- **Future contract-test verification:** `#297` will assert serialized `:backend` and `:app` DTOs directly against `api/openapi.yaml` examples/schemas.
