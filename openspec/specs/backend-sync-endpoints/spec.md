# backend-sync-endpoints Specification

## Purpose

Provides authenticated server-side delta sync endpoints (`GET /v1/sync/pull` and `POST /v1/sync/push`) enabling multi-device and shared-list synchronization of 2.0 entities (`CATEGORY`, `TASK_SECTION`, `TASK`, and tombstones) with monotonic cursoring, idempotent push batches, deterministic 3-way field-level merge, delete-wins tombstones, and strict account authorization.

## Requirements

### Requirement: Paged delta pull with non-skipping monotonic cursor
`GET /v1/sync/pull` SHALL require `BearerAuth`, accept optional `cursor`, `limit` (`1..500`, default `100`), and `fullResync` (default `false`), and return `SyncPullResponse` with `Cache-Control: no-store`. Cursors SHALL be opaque, server-signed, and ordered monotonically so concurrent uncommitted transactions never cause missed changes.

#### Scenario: Incremental pull returns changes and tombstones in pages
- **WHEN** an authenticated member calls `GET /v1/sync/pull` with a valid `cursor` and `limit = 2` while 3 authorized changes exist after that cursor
- **THEN** the response returns `200 OK`, `Cache-Control: no-store`, `hasMore = true`, the first 2 change envelopes (upserts and tombstones), `tombstoneRetentionDays = 180`, current `memberships`, and a continuation cursor that yields the remaining 1 change with `hasMore = false` on the next call

#### Scenario: Concurrent out-of-order commits are never skipped
- **WHEN** transaction T1 starts modifying a shared row before transaction T2 commits another row, and a pull runs while T1 is still uncommitted
- **THEN** the pull MUST NOT advance its returned cursor past T1's transaction frontier, and a subsequent pull after T1 commits returns both T1's and T2's changes

#### Scenario: Newly joined category backfills existing rows despite a newer cursor
- **WHEN** an account with cursor C joins an existing shared category whose rows were last modified before C
- **THEN** the next incremental pull from C returns all current live rows and retained tombstones for that newly joined category across one or more pages until `hasMore = false`

#### Scenario: Full resync ignores stale cursors
- **WHEN** an authenticated account calls `GET /v1/sync/pull?fullResync=true` with an omitted or expired `cursor`
- **THEN** the server ignores `cursor`, streams the complete authorized snapshot of shared rows and retained tombstones, and returns a fresh cursor

### Requirement: Stale and invalid cursor handling
Incremental `GET /v1/sync/pull` requests (when `fullResync = false`) and `POST /v1/sync/push` requests carrying a non-null `cursor` SHALL reject cursors older than the 180-day tombstone retention window or purge watermark with `410 Gone` (`SYNC_CURSOR_EXPIRED`), and reject malformed or tampered cursors with `400 Bad Request` (`INVALID_REQUEST`).

#### Scenario: Expired cursor rejected on incremental pull
- **WHEN** a client sends `GET /v1/sync/pull?cursor=<expired>` without `fullResync=true`
- **THEN** the server returns `410 Gone` with `application/problem+json` and `code = "SYNC_CURSOR_EXPIRED"`

#### Scenario: Expired cursor rejects entire push batch without applying writes
- **WHEN** a client sends `POST /v1/sync/push` carrying a `cursor` older than 180 days or below the purge watermark
- **THEN** the server returns `410 Gone` with `code = "SYNC_CURSOR_EXPIRED"` and applies zero mutations from the batch

#### Scenario: Tampered or malformed cursor returns 400
- **WHEN** a client supplies a non-base64, malformed, or signature-invalid `cursor` to pull or push
- **THEN** the server returns `400 Bad Request` with `code = "INVALID_REQUEST"`

### Requirement: Idempotent push batches with per-item outcomes and payload limits
`POST /v1/sync/push` SHALL require `BearerAuth`, enforce a 1 MiB request body ceiling, validate `1..100` mutations, and deduplicate retries per `(accountId, idempotencyKey)` for 7 days. Replaying an identical request SHALL return the cached `SyncPushResponse` without re-applying mutations; reusing the same key with a different payload SHALL return `409 CONFLICT`.

#### Scenario: Replayed identical push returns cached result without double-applying
- **WHEN** a client retries `POST /v1/sync/push` with the same `idempotencyKey` and identical payload within 7 days
- **THEN** the server returns `200 OK` with the exact cached `SyncPushResponse`, leaving entity `version`s and row states unchanged

#### Scenario: Reused idempotency key with different payload returns 409
- **WHEN** a client submits a different request body using an `idempotencyKey` already recorded for that account within 7 days
- **THEN** the server returns `409 Conflict` with `code = "CONFLICT"` and applies zero mutations

#### Scenario: Push response cursor never skips unpulled concurrent changes
- **WHEN** Device A pushes from `cursor = C` after Device B already committed a change that Device A has not pulled yet
- **THEN** the push response returns a safe cursor that does NOT advance past Device B's unpulled change

### Requirement: Server-authoritative 3-way field-level merge and clock clamping
For `UPSERT` mutations on `CATEGORY`, `TASK_SECTION`, and `TASK`, the server SHALL apply sparse patches against `baseVersion`, merge non-overlapping concurrent field edits without data loss, enforce atomic field groups on `TASK` (`Completion`, `Recurrence`, `Placement`), and clamp `clientUpdatedAt` to `min(clientUpdatedAt, serverNow + 300_000 ms)` with `(effectiveUpdatedAt DESC, actorId DESC)` tie-breaking.

#### Scenario: Disjoint concurrent edits merge without overwriting each other
- **WHEN** Device A updates `title` and Device B concurrently updates `description` from the same `baseVersion`
- **THEN** the server merges both fields (`status = MERGED`), increments the row `version`, and returns the canonical task carrying both updates

#### Scenario: Same-field concurrent edits resolve by clamped LWW and tie-breaker
- **WHEN** two concurrent pushes modify `title` from a stale `baseVersion`, with one client's clock set 1 year in the future
- **THEN** the future timestamp is clamped to `serverNow + 300_000 ms`, the winner is chosen by `(effectiveUpdatedAt, actorId)`, and the loser receives `status = MERGED` with the winning canonical record

#### Scenario: Incomplete atomic field group patch is rejected per item
- **WHEN** a `TASK` `UPSERT` patch supplies `isCompleted` without `completedAt` (or a partial `Recurrence` or `Placement` group)
- **THEN** that item returns `status = REJECTED` with `error.code = "VALIDATION_FAILED"` while valid sibling items in the batch still succeed

#### Scenario: Concurrent UUIDv5 recurring spawn with baseVersion 0 merges cleanly
- **WHEN** two devices concurrently push `UPSERT` with `baseVersion = 0` for the same deterministic recurring-spawn `uid`
- **THEN** the second push is treated as a 3-way merge against `baseVersion = 0` (`status = MERGED`) instead of failing or creating a duplicate task

### Requirement: Delete-wins tombstones, cascades, and scope removals
Once an entity is tombstoned, later or concurrent `UPSERT` mutations for that `(uid, entityType)` SHALL be discarded and return `status = TOMBSTONED` with the tombstone envelope. Deleting a section SHALL keep its tasks with `sectionUid = null`; deleting a parent task SHALL cascade tombstones to descendant subtasks; moving a task between two shared categories SHALL emit a per-category removal for members who lose visibility.

#### Scenario: Stale upsert loses to committed tombstone
- **WHEN** an `UPSERT` arrives for a `(uid, entityType)` that already has a server tombstone
- **THEN** the server discards the patch, returns `status = TOMBSTONED` with the tombstone envelope (`deleted = true`, `payload = null`), and keeps the row deleted

#### Scenario: Deleting a section unsections its tasks without deleting them
- **WHEN** a `TASK_SECTION` is deleted while tasks exist in (or concurrently target) that section
- **THEN** the section is tombstoned and those tasks survive with `sectionUid = null` and updated `version`

#### Scenario: Deleting a parent task cascades tombstones to subtasks
- **WHEN** a parent `TASK` is deleted via push
- **THEN** all descendant subtasks are deleted and tombstoned atomically in the same transaction, and any task referencing a deleted task via `nextInstanceUid` has that link cleared

#### Scenario: Moving a task between shared categories removes it for source-only members
- **WHEN** an editor belonging to both Category A and Category B moves a task from A to B
- **THEN** the task lives in B with an incremented `version`, and a subsequent pull by a member belonging only to A emits a removal envelope (`deleted = true`) without creating a global tombstone that blocks the task in B

### Requirement: Sync boundary enforcement and role-based authorization
The sync endpoints SHALL enforce the 2.0 sync boundary and category membership permissions on every row. Deferred entity types (`SPACE`, `HABIT`, `HABIT_CHAIN`, `HABIT_COMPLETION`, `HABIT_CHAIN_MEMBER`, `FOCUS_SESSION`, `TASK_ATTACHMENT`, `USER_SETTINGS`) SHALL be rejected per item, seeded Inbox `00000000-0000-4000-8000-000000000001` SHALL be rejected with `INBOX_NOT_SHAREABLE`, and unauthorized accounts or `VIEWER` members SHALL never read or mutate another account's shared data.

#### Scenario: Non-2.0 entity types are rejected per item
- **WHEN** a push batch contains a `HABIT` or `SPACE` mutation alongside a valid `TASK` mutation
- **THEN** the deferred item returns `status = REJECTED` with `error.code = "VALIDATION_FAILED"` and the valid `TASK` mutation still succeeds

#### Scenario: Seeded Inbox UID is rejected
- **WHEN** a push batch contains a `CATEGORY` mutation with `uid = 00000000-0000-4000-8000-000000000001` or a task/section targeting that `categoryUid`
- **THEN** that item returns `status = REJECTED` with `error.code = "INBOX_NOT_SHAREABLE"`

#### Scenario: Cross-account access and viewer writes are blocked
- **WHEN** a non-member pulls or pushes mutations targeting a category owned by another account, or a `VIEWER` pushes any mutation to a shared category
- **THEN** pull returns zero rows from that category and push returns `status = REJECTED` with `error.code = "FORBIDDEN"` without modifying any row

### Requirement: Privacy-preserving rate limiting and sync metrics
`GET /v1/sync/pull` and `POST /v1/sync/push` SHALL enforce rolling-window rate limits keyed by `accountId` (returning `429 RATE_LIMITED` with `Retry-After`) and emit structured `BackendMetrics` events for accepted pushes, resolved conflicts, and rejected batches without logging request bodies, task content, cursors, or account IDs.

#### Scenario: Sync push emits metrics without sensitive content
- **WHEN** a valid push batch applies mutations and resolves a merge conflict
- **THEN** `BackendMetrics` records accepted push count and conflict resolution strategy using only bounded low-cardinality labels and numeric counts
