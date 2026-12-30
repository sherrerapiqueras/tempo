# android-sync-engine Specification

## Purpose

Runs Tempo & Habits' opt-in milestone 2.0 delta sync loop on Android (`:app`), draining the local `pending_changes` journal with sparse 3-way field patches and persisted idempotency keys, atomically applying pulled deltas and conflict outcomes without echoing back into the journal, recovering from `410 SYNC_CURSOR_EXPIRED` via staged full resync, isolating local-only users from all sync traffic, and exposing observable sync state without blocking or interrupting the UI.

## Requirements

### Requirement: Zero sync activity without an enabled cloud account
The sync engine SHALL remain completely inert whenever `FeatureFlag.CLOUD_ACCOUNT` is disabled, no local cloud account credential exists, or `TEMPO_API_BASE_URL` is blank. Local-only users SHALL perform zero sync network requests, schedule no background sync workers, and keep their `pending_changes` journal untouched.

#### Scenario: Local-only user edits tasks and backgrounds app
- **WHEN** `FeatureFlag.CLOUD_ACCOUNT` is enabled but `currentAccount` is `null` and the user creates, edits, and deletes tasks
- **THEN** zero HTTP requests are issued to `/v1/sync/pull` or `/v1/sync/push`, no sync WorkManager jobs are enqueued, and sync status reports `IDLE`

#### Scenario: Account cleared, revoked, or switched resets sync metadata only
- **WHEN** the active cloud account is cleared (account deletion, device revocation, or refresh `401`), or replaced by a different `accountId`
- **THEN** scheduled sync workers are cancelled and `sync_state`, `synced_category_memberships`, `sync_in_flight_batch`, `sync_full_resync_staging`, and `synced_records` are cleared (and `tombstones.syncedAt` is reset to `NULL`), while all live local Room rows remain intact

### Requirement: Strict 2.0 sync boundary and tombstone provenance on push
Before building push mutations from `pending_changes`, the sync engine SHALL enforce `docs/design/sync-boundary.md` and `docs/design/conflict-resolution.md`:
- Non-2.0 entity types (`habits`, `habit_chains`, `task_attachments`, `focus_sessions`) SHALL never be uploaded; their journal rows SHALL be acknowledged individually by `(uid, entityType, seq)`.
- The seeded Inbox category (`00000000-0000-4000-8000-000000000001`) and rows belonging to it SHALL never be uploaded; their journal rows SHALL be acknowledged individually.
- `CATEGORY` upserts SHALL be uploaded only for categories present in `synced_category_memberships` with role `OWNER` (never with `baseVersion = 0`).
- `TASK_SECTION` and `TASK` upserts SHALL be uploaded only when their `categoryUid` is present in `synced_category_memberships` with role `OWNER` or `EDITOR`.
- A previously synced `TASK` (or descendant subtask) moved from a shared category into an unshared category SHALL emit a `DELETE` mutation for the shared scope so private tasks stop appearing for other members.
- `DELETE` mutations SHALL be uploaded only when `(uid, entityType)` exists in `synced_records`; deletions of rows unknown to the server SHALL never be uploaded and their journal entries SHALL be acknowledged individually.

#### Scenario: Unshared category, Inbox, and habit edits never leave the device
- **WHEN** `pending_changes` contains upserts for a habit, the Inbox category, and a task in an unshared category alongside an edit to a task in a shared `EDITOR` category
- **THEN** only the shared task mutation is sent in `POST /v1/sync/push`, and the skipped entries are acknowledged individually by `(uid, entityType, seq)`

#### Scenario: Deleting an unsynced row does not leak a tombstone
- **WHEN** the user deletes a task whose `(uid, "tasks")` is absent from `synced_records`
- **THEN** no `DELETE` mutation is sent to the server and the journal entry is acknowledged

#### Scenario: Moving a synced task to an unshared category emits DELETE
- **WHEN** a task present in `synced_records` is moved into an unshared local category
- **THEN** the push batch emits a `DELETE` mutation for that task's `uid` (and any synced descendant subtasks) rather than uploading the private destination category

### Requirement: Sparse 3-way field patches with atomic field groups
For every qualifying `UPSERT`, the sync engine SHALL diff the current Room row (with local foreign keys mapped to `uid`s and `isDefault` omitted) against `synced_records.lastSyncedSnapshotJson`. Newly created rows absent from `synced_records` SHALL send a full record with `baseVersion = 0` and `createdAt`. Previously synced rows SHALL send only changed scalar fields plus `baseVersion = serverVersion`; if any field in an atomic group (`Completion`: `isCompleted`, `completedAt`; `Recurrence`: `periodicity`, `periodicityInterval`, `repeatDays`, `monthDayOption`, `periodicityEndDate`; `Placement`: `categoryUid`, `sectionUid`) changed, all fields in that group SHALL be included. If zero fields differ from the snapshot, the journal entry SHALL be acknowledged without issuing a mutation.

#### Scenario: Editing a task title sends a sparse patch
- **WHEN** a previously synced task has only its `title` changed locally
- **THEN** the pushed patch contains `title` only (omitting unchanged fields and `createdAt`) with `baseVersion = synced_records.serverVersion`

#### Scenario: Completing a task sends the entire Completion atomic group
- **WHEN** a previously synced task has `isCompleted` and `completedAt` updated locally
- **THEN** the pushed patch includes both `isCompleted` and `completedAt` together, and no unrelated unchanged groups

#### Scenario: Push batches respect limits and dependency order
- **WHEN** more than 100 mutations or mutations exceeding 900 KiB UTF-8 are queued
- **THEN** the engine splits them into sequential batches obeying `1..100` mutations and `< 1 MiB` body size, ordering `CATEGORY` before `TASK_SECTION`, parent `TASK` before subtask `TASK`

### Requirement: Durable push idempotency across retries and process death
Before issuing `POST /v1/sync/push`, the sync engine SHALL persist the batch's `idempotencyKey`, exact serialized JSON request body, `cursor` used (always a completed pull cursor or `null`), and the pushed `(uid, entityType, seq, operation)` entries in `sync_in_flight_batch`. Retries after network interruption, timeout, `5xx`, `429`, or process death SHALL replay that exact persisted `idempotencyKey` and JSON body until the server acknowledges it, returns `410 SYNC_CURSOR_EXPIRED`, or returns a permanent non-retryable batch error (such as `409 CONFLICT` on replay mismatch).

#### Scenario: Interrupted push replays identical idempotency key and payload
- **WHEN** the server commits a push batch but the client loses the connection before receiving the response, and the process restarts before the retry runs
- **THEN** the next sync cycle replays the persisted `sync_in_flight_batch` with the exact same `idempotencyKey` and JSON bytes rather than minting a new key or rebuilding the payload

#### Scenario: Batch cursor is never an in-progress pull page cursor
- **WHEN** a paged pull has returned `hasMore = true` with an intermediate cursor
- **THEN** any `POST /v1/sync/push` request omits that intermediate cursor and sends only the last completed pull cursor (or `null` if no pull has completed yet)

### Requirement: Individual journal retirement without losing concurrent edits
Push responses SHALL be processed per item inside a single Room transaction alongside clearing `sync_in_flight_batch`:
- `APPLIED` and `MERGED`: update `synced_records` with the server's canonical `version` and snapshot. If `pending_changes` still holds the exact pushed `(uid, entityType, seq)`, apply the canonical server record locally (under echo suppression) and acknowledge that journal entry. If a newer local edit changed `seq` while the push was in flight, preserve the newer local row and its pending journal entry while updating only `synced_records`.
- `TOMBSTONED`: remove the local row (unsectioning tasks if `TASK_SECTION`, cascading subtasks if parent `TASK`), record/update the local tombstone with `syncedAt = record.updatedAt`, delete from `synced_records`, and acknowledge `(uid, entityType, seq)`.
- `REJECTED` with `error.retryable == true`: leave the journal entry pending and schedule backoff retry.
- `REJECTED` with `error.retryable == false`: acknowledge `(uid, entityType, seq)` so it never retries forever, record the permanent error code in `sync_state`, and trigger a pull when `error.code == "FORBIDDEN"`.

#### Scenario: Concurrent edit during push is never overwritten or lost
- **WHEN** task A is pushed at `seq = 10`, the user edits task A locally creating `seq = 11` before the response arrives, and the server returns `MERGED` for task A
- **THEN** `synced_records` advances to the server's returned version and canonical snapshot, the user's newer local edits and `pending_changes` row (`seq = 11`) remain intact, and the next push diffs against the new canonical snapshot

#### Scenario: Permanent item rejection does not retry indefinitely
- **WHEN** a push returns `status = REJECTED` with `error.code = "VALIDATION_FAILED"` and `retryable = false` for one item while a sibling item returns `APPLIED`
- **THEN** the `APPLIED` item updates `synced_records` and retires, the permanently rejected item retires its journal row without further retries, and `sync_state` records the failure metadata for UI surfacing

### Requirement: Atomic remote delta application without journal echo
Pulled pages (and canonical push outcomes) SHALL be applied inside a single Room transaction with `sync_apply_guard` active so `JournalSchema` triggers do not re-enqueue applied changes into `pending_changes` and `identity_update` triggers do not overwrite server-clamped `updatedAt` values. `CATEGORY` records SHALL preserve existing local `isDefault` (defaulting to `false` on insert). `TASK_SECTION` deletions SHALL clear `sectionId = NULL` on surviving tasks before deleting the section. `TASK` deletions SHALL cascade to local descendant subtasks. Dangling `nextInstanceUid` references SHALL be nulled rather than failing the transaction. Reminder and widget refresh side effects SHALL execute only after the Room transaction commits.

#### Scenario: Process death mid-pull leaves Room consistent
- **WHEN** a pulled page fails partway through applying tasks and tombstones
- **THEN** SQLite rolls back the entire page transaction and leaves `completedCursor` unchanged, so the next sync cleanly re-fetches and applies the page

#### Scenario: Applied remote task does not echo back to server
- **WHEN** a remote task upsert with `updatedAt` earlier than a skewed local row is applied via pull
- **THEN** the local row matches the server snapshot and `updatedAt`, `synced_records` stores the server version and snapshot, and zero new rows are added to `pending_changes`

#### Scenario: Reminder scheduling runs only after commit
- **WHEN** a pull transaction inserts or updates a task with a `reminderDate` or deletes a reminded task
- **THEN** `TaskReminderScheduler` updates or cancels alarms only after the Room transaction commits, never inside the transaction

### Requirement: Staged full resync on 410 SYNC_CURSOR_EXPIRED
When `GET /v1/sync/pull` (incremental) or `POST /v1/sync/push` returns `410 Gone` with `code = "SYNC_CURSOR_EXPIRED"`, the sync engine SHALL clear `sync_in_flight_batch`, discard the expired `completedCursor`, initiate a paged full resync starting with `GET /v1/sync/pull?fullResync=true`, and pass `fullResync=false` with the continuation `cursor` on subsequent pages until `hasMore = false`. Pages SHALL be staged in `sync_full_resync_staging` and swapped atomically in a single Room transaction once `hasMore = false`, where server state wins for previously synced shared rows (rows in `synced_records` absent from the server snapshot are deleted locally with synced tombstones; unshared categories, Inbox, non-2.0 entities, and unsynced brand-new local creates in still-shared categories are preserved).

#### Scenario: Multi-page full resync after 180+ days offline
- **WHEN** an incremental pull returns `410 SYNC_CURSOR_EXPIRED` and the server streams a 2-page full snapshot (`hasMore = true` then `hasMore = false`)
- **THEN** page 1 requests `fullResync=true` with no cursor, page 2 requests `fullResync=false` with page 1's cursor, previously synced shared tasks omitted from the snapshot are deleted locally only when page 2 commits atomically, unshared local data stays untouched, and `completedCursor` advances to page 2's cursor

#### Scenario: Process death between full resync pages resumes cleanly
- **WHEN** the process is killed after staging page 1 of a full resync
- **THEN** the next sync resumes from `pendingPullCursor` without deleting any live local rows prematurely

#### Scenario: Repeated mid-snapshot expiry is bounded
- **WHEN** a full resync continuation page also returns `410 SYNC_CURSOR_EXPIRED`
- **THEN** the engine clears staging and restarts from page 1 at most twice per run before returning a retryable failure

### Requirement: Reliable WorkManager scheduling, debounced triggers, and backoff
When a cloud account is active and the feature flag is enabled, the sync engine SHALL run via a `HiltWorker` (`SyncWorker`) constrained to `NetworkType.CONNECTED` with exponential backoff:
- Periodic background sync (default interval 15 minutes, `ExistingPeriodicWorkPolicy.KEEP`).
- Debounced on-demand sync after local `pending_changes` mutations (default 5-second coalesce window so rapid bursts produce one push) and on app foreground (`MainActivity.onResume`, throttled by a 30-second cooldown).
- Proper distinction between transient failures (`NetworkError`, timeouts, `429 RATE_LIMITED` respecting `Retry-After`, `5xx`, `SERVICE_UNAVAILABLE`) triggering `Result.retry()` up to a bounded attempt cap, and permanent failures (`INVALID_REQUEST`, `VALIDATION_FAILED`, `CONFLICT`, `FORBIDDEN`, `INBOX_NOT_SHAREABLE`, `SessionRevoked`, `Disabled`, `NotSignedIn`) returning `Result.failure()` or `Result.success()` without infinite retry.
- Authentication refresh SHALL reuse `CloudAccountRepositoryImpl`'s single-flight `Mutex`-serialized refresh path.

#### Scenario: Burst of local edits coalesces into one push
- **WHEN** the user creates and edits a shared task five times within 2 seconds
- **THEN** the debounced on-demand trigger schedules a single sync run that pushes one coalesced mutation

#### Scenario: Permanent batch error does not trigger infinite WorkManager retries
- **WHEN** a push fails with `400 INVALID_REQUEST` or `401 SessionRevoked` (after refresh fails)
- **THEN** the worker does not return `Result.retry()`; on `SessionRevoked`, sync metadata is cleared and scheduled sync work is cancelled

### Requirement: Membership loss stops syncing without deleting local rows
When a completed pull or full resync omits a previously synced `categoryUid` from `memberships`, the sync engine SHALL remove its membership and synced metadata, delete the local category, sections, and tasks inside `sync_apply_guard` (without local tombstones), fall back `isDefault` to Inbox, and cancel reminders post-commit.

#### Scenario: Unshared category stops syncing safely
- **WHEN** a completed pull returns `memberships` without a previously synced category `C`
- **THEN** `C` is removed from `synced_category_memberships`, `synced_records` and `pending_changes` entries for `C` and its sections/tasks are cleared, `C`'s local rows are deleted without local tombstones, and reminder alarms for `C`'s tasks are cancelled post-commit

#### Scenario: Owner unsharing preserves owner local copy
- **WHEN** the `OWNER` calls `unshareCategory(C)` via `CategorySharingRepository`
- **THEN** `C` is removed from `synced_category_memberships` and its `synced_records` entries are cleared, while `C`, its sections, and its tasks remain intact locally

### Requirement: Preserve non-owner local category rank on pull
When applying a pulled `CATEGORY` upsert for an existing local category whose membership role is not `OWNER` (`EDITOR` or `VIEWER`), the sync engine SHALL preserve the local category's `rank` rather than overwriting it with the server's `rank`.

#### Scenario: Editor reorders shared category chip locally and pulls owner metadata update
- **WHEN** an `EDITOR` has local `rank = "a5"` for shared category `C` and pulls an update from the `OWNER` with `name = "Groceries v2"` and `rank = "a0"`
- **THEN** the local category's `name` updates to `"Groceries v2"` while its `rank` stays `"a5"`

### Requirement: Observable non-blocking sync status with privacy-safe diagnostics
The sync engine SHALL expose a pure-Kotlin `StateFlow<SyncStatusSnapshot>` reporting `IDLE`, `SYNCING`, or `FAILED`, `lastSuccessfulSyncAt`, `lastAttemptAt`, `pendingChangeCount`, `consecutiveFailures`, and sanitized `SyncFailureInfo` (kind + optional `ErrorCode`). Sync failures SHALL never block UI interaction or display modal dialogs. Diagnostics and logs SHALL never include task titles, descriptions, category names, cursors, tokens, `idempotencyKey` values, or `accountId`s.

#### Scenario: Persistent sync failure is observable without modal interruption
- **WHEN** repeated sync attempts fail with a network error
- **THEN** `SyncStatusSnapshot` transitions to `FAILED` with incremented `consecutiveFailures` and preserves `lastSuccessfulSyncAt`, while all local CRUD operations continue normally with zero modal dialogs
