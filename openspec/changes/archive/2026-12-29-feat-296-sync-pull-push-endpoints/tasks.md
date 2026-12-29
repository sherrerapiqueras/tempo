# Tasks

> All 5 design decisions in `design.md` (§5) are confirmed.

## 1. Branch, Migration & RLS Foundation

- [x] 1.1 Create branch `feat/296-sync-pull-push-endpoints` from `origin/main` (`git fetch origin && git checkout -b feat/296-sync-pull-push-endpoints origin/main`) and verify `git status` is clean aside from the OpenSpec change directory.
- [x] 1.2 Add `backend/src/main/resources/db/migration/V5__create_sync_tables.sql` creating `sync_change_seq`, `category_memberships`, `sync_categories`, `sync_task_sections`, `sync_tasks`, `sync_tombstones`, `sync_scope_removals`, `sync_push_idempotency`, and `sync_purge_watermark` with `CHECK` constraints (including Inbox UID exclusion), indexes, `ENABLE` + `FORCE ROW LEVEL SECURITY` policies, and least-privilege `tempo_app` grants; verify with `FlywayMigrationIntegrationTest` against real PostgreSQL 17.
- [x] 1.3 Add Exposed SQL table definitions under `features/sync/data/table/` matching `V5__create_sync_tables.sql` and add `SyncRowLevelSecurityIntegrationTest` (`@Tag("integration")`, Testcontainers `postgres:17-alpine`) proving non-members observe zero rows, `VIEWER` writes fail with SQLSTATE `42501`, `OWNER`/`EDITOR` succeed on authorized categories, cross-category moves require write membership in both categories, `sync_push_idempotency` isolates accounts, and pool reuse leaks zero tenant context.

## 2. Domain Models, Cursor Codec, Validation & Merge Engine

- [x] 2.1 Add pure-Kotlin sync domain models (`CategoryRole`, `SyncEntityType`, `SyncCursor`, `FieldMeta`, `SyncCategory`, `SyncTaskSection`, `SyncTask`, `SyncTombstone`, `SyncScopeRemoval`, `SyncMergeResult`) and repository interfaces (`SyncRepository`, `CategoryMembershipRepository`, `SyncIdempotencyRepository`) under `features/sync/domain/`, adding `ForbiddenException`, `ConflictException`, and `SyncCursorExpiredException` to `core/http/ApiException.kt`; verify with `./gradlew :backend:compileKotlin`.
- [x] 2.2 Implement `SyncCursorCodec` (domain-separated HMAC-SHA256 base64url encoder/decoder supporting idle and paging cursors within 512 chars, rejecting tampered/malformed cursors) and add unit tests covering round-trip, paging fields, length bound, wrong signature, and malformed inputs.
- [x] 2.3 Implement `SyncPatchValidator` (strict `JsonObject` presence parsing distinguishing omitted vs explicit `null`, `additionalProperties: false`, 2.0 entity allowlist, Inbox UID `00000000-0000-4000-8000-000000000001` rejection, OpenAPI lengths/patterns, ISO local date-time and `YYYY-MM-DD`, `rank`, unique `repeatDays`, atomic field group completeness) and add unit tests covering every valid and invalid patch edge case.
- [x] 2.4 Implement `SyncMergeEngine` (fast path, 3-way field/group merge, `+5 min` clock clamp, `(effectiveUpdatedAt DESC, actorId DESC)` tie-breaker using `deviceId`, `baseVersion = 0` existing-row UUIDv5 merge, and no-op non-bumping merges) and add unit tests verifying disjoint merge, clamped future clock, exact-ms tie-break, atomic groups, and spawn collisions.

## 3. PostgreSQL Repositories & Delta Pull/Push Queries

- [x] 3.1 Implement `PostgresCategoryMembershipRepository` and `PostgresSyncIdempotencyRepository` (advisory lock serialization, 7-day TTL lookup, SHA-256 hash check, expired-row replacement, `purgeExpiredIdempotencyKeys`) and verify CRUD/expiry/isolation with Testcontainers integration tests.
- [x] 3.2 Implement `PostgresSyncRepository` with:
  - `(change_txid xid8, change_seq BIGINT)` writes (`pg_current_xact_id()`, `nextval('sync_change_seq')`) and deterministic sorted `SELECT ... FOR UPDATE` category locking
  - Snapshot-safe pull query (`change_txid < pg_snapshot_xmin(pg_current_snapshot())`) supporting pagination, `fullResync`, newly joined category backfill via `joined_txid`/`joined_seq`, tombstones, and scope removals
  - Delete-wins tombstone writes, section-delete unsectioning, `WITH RECURSIVE` parent-task delete cascade + dangling `nextInstanceUid` clearing, category-delete cascade, and cross-category move `sync_scope_removals`
  - `purgeExpiredTombstones` helper advancing `sync_purge_watermark`
  Verify all query paths with Testcontainers integration tests against real PostgreSQL 17.

## 4. DTOs, Application Service, Ktor Routes & Wiring

- [x] 4.1 Add `@Serializable` DTOs under `features/sync/dto/` matching `api/openapi.yaml` (`SyncPullResponse`, `SyncPushRequest`, `SyncPushResponse`, `SyncPushMutation`, `SyncRecordEnvelope`, `SyncPushItemResult`, `SyncItemError`, `CategoryRecord`, `TaskSectionRecord`, `TaskRecord`, `CategoryMembershipSummary`) and verify JSON serialization/deserialization unit tests against OpenAPI examples (including explicit `null` patch fields and discriminated `UPSERT`/`DELETE`).
- [x] 4.2 Implement `SyncService` and `SyncRateLimiters` (`syncPull`, `syncPush` keyed by `accountId`), verifying active caller device inside the transaction, enforcing 180-day cursor expiry (`410 SYNC_CURSOR_EXPIRED`), safe non-advancing push response cursor, idempotency replay / `409 CONFLICT`, per-item outcome reporting, and `BackendMetrics` calls with zero sensitive logging; verify with unit tests using fakes/MockK.
- [x] 4.3 Add `Route.syncRoutes(...)` under `features/sync/routes/` (`GET /v1/sync/pull`, `POST /v1/sync/push` inside `authenticate(AUTH_SCHEME_BEARER)`, `Cache-Control: no-store`, bounded 1 MiB body reader on push), wire into `AppDependencies.kt` and `core/http/Plugins.kt`, and add `SyncRoutesTest` via Ktor `testApplication` covering auth (`401`), query param validation (`limit` `1..500`, `fullResync`), body cap, `400`/`409`/`410`/`422`/`429`, `X-Request-Id`, and `Cache-Control: no-store`.

## 5. End-to-End Integration Tests & Quality Gates

- [x] 5.1 Add `SyncIntegrationTest` (`@Tag("integration")`, real PostgreSQL 17 Testcontainers + Ktor `testApplication`) verifying:
  - Paged pull with tombstones and `hasMore` continuation
  - Out-of-order concurrent commit visibility (pull never skips uncommitted `xid8`)
  - Newly joined category backfill despite newer cursor
  - Stale cursor `410 SYNC_CURSOR_EXPIRED` on incremental pull/push and bypass via `fullResync=true`
  - Idempotent replay returning cached response and `409 CONFLICT` on mismatched payload
  - Safe push response cursor never skipping concurrent writes from another device
  - Concurrent pushes to the same task (disjoint 3-way merge, clamped LWW clash, concurrent `baseVersion = 0` UUIDv5 spawn)
  - Delete-wins tombstone vs stale upsert, section delete unsectioning, parent task cascade, cross-category move scope removal for source-only member
  - Cross-account isolation, `VIEWER` rejection, deferred entity rejection, and Inbox UID `INBOX_NOT_SHAREABLE` rejection
- [x] 5.2 Run `openspec validate feat-296-sync-pull-push-endpoints --strict`, `./gradlew :backend:ktlintFormat`, `./gradlew :backend:ktlintCheck`, `./gradlew :backend:detekt`, `./gradlew :backend:build`, `./gradlew :backend:koverVerify`, and `npx --yes @redocly/cli@2.99.0 lint api/openapi.yaml --config=api/redocly.yaml`; confirm zero errors, zero baseline file under `backend/`, and coverage >= 80% line / 70% branch.
- [x] 5.3 Update `docs/agents/BACKEND.md` package/endpoint notes to document `V5__create_sync_tables.sql` and `features/sync/` and verify all referenced paths exist.

## Workflow follow-up

- Run the repo's PR review loop (`AGENTS.md` -> Review Loop) against `main`, address every finding, and re-run `:backend` verification checks.
- Update task checkboxes and archive `feat-296-sync-pull-push-endpoints` via `openspec-archive-change` in the same PR before the final green CI run.
