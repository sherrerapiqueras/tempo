# Proposal

## Why

Issue `#296` (part of epic `#275`) delivers the server-side delta sync engine for Tempo & Habits in `:backend`. With the OpenAPI 3.1 contract (`#31`, `api/openapi.yaml`), PostgreSQL/RLS foundation (`#286`), auth/accounts (`#290`/`#292`/`#293`), and Android client sync prerequisites (`#659`) already merged on `origin/main`, `:backend` now needs `GET /v1/sync/pull` and `POST /v1/sync/push` so clients (`#294`) can exchange shared categories, sections, tasks, and tombstones safely without losing updates, duplicating recurring spawns, or leaking data across accounts.

## What Changes

- Add Flyway migration `V5__create_sync_tables.sql` introducing:
  - `category_memberships` (tenant-membership authorization root with `OWNER` / `EDITOR` / `VIEWER` roles and join watermark for newly joined shared lists)
  - `sync_categories`, `sync_task_sections`, `sync_tasks` (monotonic row `version`, per-field/group `field_meta JSONB`, fractional `rank`, `spawn_epoch`, and `(change_txid xid8, change_seq BIGINT)` change ordering)
  - `sync_tombstones` (180-day delete-wins records) and `sync_scope_removals` (per-category removal events when a task moves between shared categories)
  - `sync_push_idempotency` (account-scoped 7-day idempotency cache with canonical request SHA-256 hash)
  - `sync_purge_watermark` (server-side 180-day cursor expiry floor)
  - Mandatory `ENABLE` + `FORCE ROW LEVEL SECURITY` policies and least-privilege `tempo_app` DML grants on every new table
- Add the `:backend` `features/sync/` slice implementing:
  - `GET /v1/sync/pull` (Bearer-authenticated, opaque HMAC-signed monotonic cursor, `limit` `1..500`, `fullResync`, delta + newly joined category backfill + `memberships`, `Cache-Control: no-store`, `410 SYNC_CURSOR_EXPIRED` when stale)
  - `POST /v1/sync/push` (Bearer-authenticated, bounded 1 MiB body limit, `idempotencyKey` replay and `409 CONFLICT` payload-mismatch detection, `1..100` sparse-patch `UPSERT` / `DELETE` mutations, 3-way field-level merge with atomic groups, `+5 min` clock clamping, delete-wins tombstones and cascades, per-item `APPLIED | MERGED | TOMBSTONED | REJECTED` outcomes, safe non-advancing cursor)
  - Strict 2.0 sync boundary enforcement (`CATEGORY`, `TASK_SECTION`, `TASK` only; deferred 2.1/3.0 entity types return per-item `REJECTED`; seeded Inbox `00000000-0000-4000-8000-000000000001` returns per-item `REJECTED` with `INBOX_NOT_SHAREABLE`)
  - Rate limiting keyed by `accountId` and `BackendMetrics` emission (accepted pushes, resolved conflicts, rejected batches) with zero user content or account IDs logged
- Add unit tests and real-PostgreSQL 17 Testcontainers integration tests covering Flyway `V5`, membership-based RLS isolation, concurrent pushes/merges, cursor visibility under out-of-order commits, newly joined categories, idempotency replay/conflict, stale-cursor rejection, and full Ktor route contracts matching `api/openapi.yaml`

### Explicit Non-Goals

- Sharing, membership, and invite HTTP endpoints (`POST /v1/categories/{categoryUid}/share`, `/members`, `/leave`, `/invites`) — tracked in `#298` and `#299` (only the underlying `category_memberships` table and repository primitives needed for `#296` authorization and RLS are introduced here).
- Scheduled external cron/Cloud Scheduler job invoking tombstone/idempotency purge — `#296` exposes repository purge helpers and enforces the watermark table; runtime scheduling belongs to deployment/ops follow-up.
- Contract-test harness against `api/openapi.yaml` across `:app` and `:backend` (`#297`), Android sync engine (`#294`), realtime push notifications (`#311`), and 2.1/3.0 entity persistence (`SPACE`, habits, focus sessions, attachments, user settings).
- Multi-member account-deletion ownership transfer and `AccountExportContributor` formatting (deferred to `#298`; FK cascades only clean up the deleting account's own membership and idempotency rows for now).
- Changes to `api/openapi.yaml` or `:app` (none are required for `#296`).

## Capabilities

### New Capabilities
- `backend-sync-endpoints`: Server-side delta sync pull and idempotent push endpoints (`GET /v1/sync/pull`, `POST /v1/sync/push`), HMAC-signed `(xid8, seq)` cursoring, 3-way field-level merge with atomic groups and `+5 min` clock clamp, delete-wins tombstones and cascades, 180-day stale-cursor rejection, 2.0 sync boundary enforcement, and membership-based authorization.

### Modified Capabilities
- `backend-postgres-persistence`: Extend the migration-managed PostgreSQL schema and structural RLS guarantees with `V5__create_sync_tables.sql` (`category_memberships`, synced 2.0 entity tables, tombstones, scope removals, push idempotency cache, purge watermark, and membership-backed RLS policies).

## Impact

- **Affected modules:** `:backend` only (`backend/src/main/resources/db/migration/V5__create_sync_tables.sql`, new `features/sync/` slice, `AppDependencies.kt`, `core/http/Plugins.kt`, `core/http/ApiException.kt` if adding `SyncCursorExpiredException` / `ForbiddenException` / `ConflictException`, and `backend/src/test/...`).
- **APIs:** Activates `GET /v1/sync/pull` and `POST /v1/sync/push` already specified in `api/openapi.yaml` v1.0.0 with zero contract changes.
- **Dependencies:** Zero new Gradle or version-catalog dependencies (reuses existing Ktor, Exposed v1, `exposed-json`, `kotlinx-serialization-json`, `kotlinx-datetime`, Flyway, HikariCP, JUnit Jupiter, Truth, MockK, and Testcontainers).
- **CI:** Backend-only paths (`backend/**`, `openspec/**`), so `scripts/ci/classify-changed-paths.sh` runs only `⚙️ Backend CI` (ktlint, zero-baseline detekt, Redocly OpenAPI lint, `:backend:build`, `:backend:koverVerify`).
- **Confirmed decisions:** All 5 architectural decisions documented in `design.md` (§5) were confirmed by the user prior to implementation (1A reject new `CATEGORY` on push, 2 `OWNER`-only `CATEGORY` edits/deletes retaining memberships on delete, 3 `sync_scope_removals` for cross-category moves, 4 `deviceId` tie-breaker / `AUTH_TOKEN_PEPPER`-derived cursor HMAC / `FORBIDDEN` on unauthorized category writes, 5 strict `#296` scope without `/share` or external purge cron).
