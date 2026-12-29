# Design

## Context

Issue `#294` (epic `#275`) connects Tempo & Habits' existing local-first Room database and opt-in anonymous cloud account stack to the milestone 2.0 sync endpoints merged on `origin/main`:

- **Already on `origin/main` (do not duplicate):**
  - `api/openapi.yaml` (`#31` / PR `#688`): OpenAPI 3.1 contract for `GET /v1/sync/pull`, `POST /v1/sync/push`, `ProblemDetails`, and all 12 `ErrorCode` values.
  - `pending_changes` journal (`#546`): SQLite trigger-maintained coalescing journal (`seq`, `uid`, `entityType`, `operation`, `changedAt`).
  - `tombstones` (`#281`) + `tombstones.syncedAt` (`#659` / PR `#689`).
  - `TempoDatabase` **v19** (`#659` / PR `#689`): fractional `rank` on `categories`, `task_sections`, `tasks`; `spawnEpoch` + deterministic UUIDv5 spawns; `synced_records(uid, entityType, serverVersion, lastSyncedSnapshotJson, syncedAt)` + `SyncProvenanceStore`.
  - Cloud account stack (`#290`–`#293`): `CloudAccountModule` (Ktor `OkHttp` `HttpClient`), `CloudAccountApiClient`, `CloudAccountRepositoryImpl` (single-flight `Mutex`-serialized `CloudSessionExecutor`), `FeatureFlag.CLOUD_ACCOUNT` (`debug = true`, `release = false`).
  - `:backend` sync endpoints (`#296` / PR `#691`): `SyncService`, `PostgresSyncQueryRepository`, `SyncMutationProcessor`, `SyncDtos`.

- **Gaps bridged by `#294`:**
  1. Durable sync metadata in Room (`sync_state`, `synced_category_memberships`, `sync_in_flight_batch`, `sync_full_resync_staging`, `sync_apply_guard`).
  2. Echo suppression in `JournalSchema` and `EntityIdentitySchema` triggers during server-to-local applies.
  3. `SyncedRecordEntity.serverVersion` widened from `Int` to `Long`, and `PendingChangeDao.acknowledge` scoped by `entityType`.
  4. Shared authenticated-request runner in `features/cloud/` so `SyncApiClient` reuses `CloudAccountRepositoryImpl`'s single-flight refresh without duplicating auth logic.
  5. Complete Android sync engine (`features/sync/` + `infrastructure/sync/`).

## Goals / Non-Goals

**Goals:**
- Survive process death, flaky networks, mid-apply crashes, clock skew, and >180-day offline gaps with zero silent data loss and zero duplicate records.
- Strictly honor `docs/design/sync-boundary.md` and `docs/design/conflict-resolution.md`.
- Keep domain models and diff/planning logic pure Kotlin (`kotlinx-datetime`, zero `android.*` / Room imports) matching `AGENTS.md` layer boundaries.
- Keep zero new Gradle dependencies.
- Maintain `>= 80%` line and `>= 70%` branch Kover coverage and zero detekt baseline growth (`MAX=155`).

**Non-Goals:**
- UI screens (`#295` Settings UI, `#300` sharing/member UI, `#301` task move UX).
- Contract tests across OpenAPI + `:backend` + `:app` (`#297`).
- Sharing endpoints client (`POST /v1/categories/{uid}/share`, invites) — `#294` consumes `SyncPullResponse.memberships`.
- 2.1 `SPACE` or 3.0 entities (`HABIT`, `HABIT_CHAIN`, `HABIT_COMPLETION`, `HABIT_CHAIN_MEMBER`, `FOCUS_SESSION`, `TASK_ATTACHMENT`, `USER_SETTINGS`).
- FCM push-to-sync (`#311`).

## Key Backend Contract Invariants Verified on `origin/main`

Reading `:backend` `SyncService.kt`, `PostgresSyncQueryRepository.kt`, `SyncDtos.kt`, and `SyncMutationProcessor.kt` surfaced four critical invariants that this design explicitly obeys:

1. **Full-resync pagination cursor rule:** In `PostgresSyncQueryRepository.pullPage`, passing `fullResync=true` together with a continuation `cursor` **ignores the cursor** and restarts from page 1. Therefore:
   - Page 1 sends `GET /v1/sync/pull?fullResync=true&limit=<pageSize>` (no `cursor`).
   - Continuation pages (`hasMore = true`) send `GET /v1/sync/pull?cursor=<nextCursor>&limit=<pageSize>` with **`fullResync=false`** (the HMAC cursor embeds `fullResync=true` and `ceilingTxid`).
2. **Push `cursor` rule:** `SyncService.push` rejects any cursor carrying a non-null `ceilingTxid` with `400 INVALID_REQUEST`. Push requests MUST pass only `completedCursor` (from a completed pull where `hasMore = false`), or `null` if none exists.
3. **Category creation rule:** `POST /v1/sync/push` rejects `CATEGORY` upserts where the server row doesn't exist with `403 FORBIDDEN` (shared categories are provisioned via `POST /v1/categories/{uid}/share`). Push only sends `CATEGORY` upserts for rows already in `synced_category_memberships` with role `OWNER`.
4. **Canonical idempotency hashing:** `SyncService.replayOrConflict` compares `sha256(canonicalizeJson(rawBody))` per `(accountId, idempotencyKey)` for 7 days. Replaying a different JSON body under the same key returns `409 CONFLICT`. Persisting the exact serialized `requestBodyJson` string in `sync_in_flight_batch` guarantees byte-identical replays across retries and process death.

## Architecture & Package Layout

Following `docs/agents/TECH_STACK.md` and `AGENTS.md`:

```text
app/src/main/java/com/mandrecode/tempo/
├── core/
│   ├── data/
│   │   ├── entity/
│   │   │   ├── SyncedRecordEntity.kt          # serverVersion: Long
│   │   │   ├── SyncStateEntity.kt             # singleton row id = 1
│   │   │   ├── SyncedCategoryMembershipEntity.kt
│   │   │   ├── SyncInFlightBatchEntity.kt     # singleton row id = 1
│   │   │   ├── SyncFullResyncStagingEntity.kt # PK (uid, entityType)
│   │   │   └── SyncApplyGuardEntity.kt        # singleton row id = 1
│   │   └── local/
│   │       ├── TempoDatabase.kt               # v19 -> v20 (MIGRATION_19_20)
│   │       ├── EntityIdentitySchema.kt        # guard check on identity_update_<table>
│   │       ├── JournalSchema.kt               # guard check on journal_{insert,update,delete}_<table>
│   │       └── dao/
│   │           ├── PendingChangeDao.kt        # acknowledge(uid, entityType, seq) + count Flow + delete helpers
│   │           ├── SyncedRecordDao.kt         # batch queries, deleteAll, deleteByUids
│   │           ├── SyncStateDao.kt
│   │           ├── SyncedCategoryMembershipDao.kt
│   │           ├── SyncInFlightBatchDao.kt
│   │           ├── SyncFullResyncStagingDao.kt
│   │           ├── SyncApplyGuardDao.kt
│   │           ├── CategoryDao.kt             # getCategoryByUid, getCategoriesByUids, deleteByUid
│   │           ├── TaskSectionDao.kt          # getSectionByUid, getSectionsByUids, deleteByUid
│   │           ├── TaskDao.kt                 # getTasksByUids, updateNextInstanceId, clearSectionById
│   │           └── TombstoneDao.kt            # upsertSynced, clearAllSyncedAt
│   └── di/
│       ├── SyncDaoModule.kt                   # provide new sync DAOs
│       ├── SyncModule.kt                      # @Binds SyncEngine, SyncScheduler, SyncStatusRepository
│       └── CloudAccountModule.kt              # expose CloudAuthenticatedExecutor from CloudAccountRepositoryImpl
├── features/
│   ├── cloud/
│   │   └── domain/repository/
│   │       └── CloudAuthenticatedExecutor.kt  # internal/shared contract reusing CloudSessionExecutor
│   └── sync/
│       ├── domain/
│       │   ├── model/
│       │   │   ├── SyncModels.kt              # SyncEntityType, SyncRole, SyncStatus, SyncStatusSnapshot, SyncFailureInfo, SyncTrigger
│       │   │   └── SyncRunResult.kt           # Success, RetryableFailure(retryAfterSeconds?), PermanentFailure, Skipped
│       │   └── repository/
│       │       ├── SyncEngine.kt              # suspend fun syncNow(trigger: SyncTrigger): SyncRunResult; suspend fun clearSyncState()
│       │       ├── SyncScheduler.kt           # schedulePeriodicIfActive, scheduleDebounced, requestImmediate, cancelAll
│       │       └── SyncStatusRepository.kt    # val status: StateFlow<SyncStatusSnapshot>
│       └── data/
│           ├── remote/
│           │   ├── SyncDtos.kt                # @Serializable DTOs matching api/openapi.yaml verbatim
│           │   └── SyncApiClient.kt           # Ktor pull/push + ProblemDetails parsing (410, 409, 429, 400, 401, 5xx)
│           ├── diff/
│           │   ├── SyncSnapshots.kt           # CategorySnapshot, TaskSectionSnapshot, TaskSnapshot + Json codec
│           │   └── SparsePatchBuilder.kt      # Pure Kotlin 3-way diff, atomic groups, create vs sparse patch, batch chunking
│           ├── mapper/
│           │   └── SyncEntityTypeMapper.kt    # Room table ("categories"/"task_sections"/"tasks") <-> API enum
│           ├── engine/
│           │   ├── SyncEngineImpl.kt          # Mutex-serialized orchestrator: retry in-flight -> pull -> push -> follow-up pull
│           │   ├── SyncPushPlanner.kt         # Filters pending_changes via sync-boundary, builds ordered batches
│           │   ├── SyncLocalApplier.kt        # Atomic Room apply with sync_apply_guard, FK translation, cascade/unsection, staging swap
│           │   └── SyncSideEffectNotifier.kt  # Interface for post-commit reminder + widget refresh
│           └── repository/
│               └── SyncStatusRepositoryImpl.kt
└── infrastructure/
    └── sync/
        ├── WorkManagerSyncScheduler.kt        # Periodic (15 min) + debounced OneTime (5 s) + foreground throttle (30 s)
        ├── SyncWorker.kt                      # @HiltWorker CoroutineWorker with backoff & bounded retries
        ├── SyncChangeObserver.kt              # Room InvalidationTracker.Observer on pending_changes + account StateFlow watcher
        └── AndroidSyncSideEffectNotifier.kt   # Calls TaskReminderScheduler + TodayWidgetUpdater post-commit
```

## Database Migration: Room v19 -> v20 (`MIGRATION_19_20`)

Note: `synced_records` and `tombstones.syncedAt` were already introduced in Room **v19** (`#659` / PR `#689`). Migration `19 -> 20` is strictly additive:

1. `sync_state`:
   - `id INTEGER NOT NULL PRIMARY KEY` (always `1`)
   - `accountId TEXT` (nullable; detects account switches)
   - `completedCursor TEXT` (nullable; only updated when `hasMore = false` — safe for `POST /v1/sync/push`)
   - `pendingPullCursor TEXT` (nullable; continuation cursor during multi-page delta pull or full resync)
   - `pendingPullIsFullResync INTEGER NOT NULL DEFAULT 0`
   - `lastSuccessfulSyncAt INTEGER` (nullable UTC epoch ms)
   - `lastAttemptAt INTEGER` (nullable UTC epoch ms)
   - `status TEXT NOT NULL DEFAULT 'IDLE'` (`IDLE` | `SYNCING` | `FAILED`)
   - `lastErrorKind TEXT` (nullable: `NETWORK`, `RATE_LIMITED`, `SERVER`, `AUTH`, `CONFLICT`, `PERMANENT_REJECTION`, `UNKNOWN`)
   - `lastErrorCode TEXT` (nullable RFC 9457 `ErrorCode` string)
   - `consecutiveFailures INTEGER NOT NULL DEFAULT 0`
   - `nextRetryAfterMillis INTEGER` (nullable; honors `429 Retry-After`)
2. `synced_category_memberships`:
   - `categoryUid TEXT NOT NULL PRIMARY KEY`
   - `role TEXT NOT NULL` (`OWNER` | `EDITOR` | `VIEWER`)
   - `joinedAt TEXT NOT NULL` (ISO-8601 instant)
3. `sync_in_flight_batch`:
   - `id INTEGER NOT NULL PRIMARY KEY` (always `1`)
   - `idempotencyKey TEXT NOT NULL`
   - `requestBodyJson TEXT NOT NULL`
   - `cursorUsed TEXT` (nullable)
   - `entriesJson TEXT NOT NULL` (JSON list of `{ uid, entityType, seq, operation, clientUpdatedAt }`)
   - `createdAt INTEGER NOT NULL`
4. `sync_full_resync_staging`:
   - `uid TEXT NOT NULL`
   - `entityType TEXT NOT NULL`
   - `version INTEGER NOT NULL`
   - `deleted INTEGER NOT NULL`
   - `deletedAt INTEGER`
   - `updatedAt INTEGER NOT NULL`
   - `payloadJson TEXT`
   - `PRIMARY KEY(uid, entityType)`
5. `sync_apply_guard`:
   - `id INTEGER NOT NULL PRIMARY KEY CHECK (id = 1)`
   - Always empty outside an active sync-apply write transaction.
6. **Trigger updates in `onOpen` (reconciled automatically via `EntityIdentitySchema.createTriggers`):**
   - `EntityIdentitySchema.identity_update_<table>`: add `AND NOT EXISTS (SELECT 1 FROM sync_apply_guard)` so applying a server-clamped `updatedAt` that is `<= OLD.updatedAt` on a clock-skewed device writes the exact authoritative timestamp without advancing it.
   - `JournalSchema.journal_{insert,update,delete}_<table>`: add `AND NOT EXISTS (SELECT 1 FROM sync_apply_guard)` so remote applies never echo back into `pending_changes`.
   - `TombstoneSchema` stays active (and `SyncLocalApplier` explicitly upserts `tombstones` with `syncedAt = envelope.updatedAt` inside the same transaction so `SyncProvenanceStore.hasTombstoneSynced` returns `true` for recurring-spawn and post-sync Undo checks).
   - `identity_insert_<table>` / `identity_protect_<table>` / `identity_immutable_<table>` stay active to guarantee identity integrity.
7. **Safety invariants for `sync_apply_guard`:**
   - Because Room `withTransaction` runs inside a single SQLite write transaction (serialized by SQLite's write lock), inserting `id = 1` at the start of the lambda and deleting it in `finally` inside the same transaction guarantees:
     - Concurrent user writes wait for the transaction to finish and never see the guard.
     - Process death mid-apply rolls back the entire transaction including `sync_apply_guard`, so the guard can never get stuck on disk.
   - Also defensively `DELETE FROM sync_apply_guard` in `TempoDatabase` `onOpen` callback before triggers matter? Wait: rollback already guarantees it, and deleting in `onOpen` is an extra zero-cost belt-and-suspenders guard.
8. **Entity/DAO cleanup:**
   - Change `SyncedRecordEntity.serverVersion` from `Int` to `Long` (Room schema affinity stays `INTEGER NOT NULL`; no table rebuild required).
   - Change `PendingChangeDao.acknowledge(uid: String, entityType: String, seq: Long): Int` to include `AND entityType = :entityType` (matching the unique index).

## Sync Cycle Algorithm (`SyncEngineImpl`)

Serialized by an in-process `Mutex` (plus `WorkManager` unique work names for cross-schedule serialization):

1. **Gate check:** If `!featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT)` or `TEMPO_API_BASE_URL.isBlank()` or `currentAccount == null`, cancel scheduled work and return `SyncRunResult.Skipped`.
2. **Account binding check:** Read `sync_state`. If `sync_state.accountId != null && sync_state.accountId != currentAccount.accountId`, wipe sync metadata tables + `synced_records` + reset `tombstones.syncedAt = NULL` in one transaction before proceeding. Set `accountId = currentAccount.accountId` and `status = SYNCING`.
3. **Retry persisted in-flight batch first:** If `sync_in_flight_batch` exists, POST its exact persisted `requestBodyJson` (same `idempotencyKey`, same bytes, same `cursorUsed`).
   - `200 OK`: apply per-item results + clear `sync_in_flight_batch` atomically in Room, collect reminder/widget side effects, run post-commit notifier.
   - `410 SYNC_CURSOR_EXPIRED`: clear `sync_in_flight_batch`, enter full-resync flow (step 4).
   - `409 CONFLICT` (payload mismatch / unexpected key conflict): clear `sync_in_flight_batch` so the next push rebuilds cleanly from current `pending_changes` + `synced_records`, record non-fatal conflict diagnostic, continue.
   - `401 SessionRevoked` (after single-flight refresh failed): clear sync metadata, cancel work, return `PermanentFailure`.
   - `400 INVALID_REQUEST` / `422 VALIDATION_FAILED`: clear `sync_in_flight_batch` (avoiding infinite poison batch retry), record permanent error code, return `PermanentFailure`.
   - Retryable (`NetworkError`, `429 RATE_LIMITED`, `5xx`, `SERVICE_UNAVAILABLE`): keep `sync_in_flight_batch` intact, update `sync_state` failure/retry-after, return `RetryableFailure`.
4. **Pull phase (until `hasMore = false`):**
   - If `pendingPullIsFullResync` is `true`, run `runFullResync()`:
     - If `pendingPullCursor == null`: call `pull(cursor = null, limit = 100, fullResync = true)`.
     - Else: call `pull(cursor = pendingPullCursor, limit = 100, fullResync = false)`.
     - Stage each page into `sync_full_resync_staging` and update `pendingPullCursor` (if `hasMore = true`) inside one transaction.
     - If a continuation page returns `410 SYNC_CURSOR_EXPIRED`, clear staging and restart from page 1 (`fullResync = true`, max 2 restarts per run).
     - When `hasMore = false`: execute `SyncLocalApplier.commitFullResync(...)` in ONE transaction (with `sync_apply_guard`):
       - Upsert/delete staged records (Categories -> Sections -> top-level Tasks -> Subtasks; resolve `nextInstanceUid` in second pass).
       - For every `(uid, entityType)` in `synced_records` that was NOT in the staged snapshot: delete the local row (unsectioning tasks if section; cascading subtasks if task), insert synced tombstone (`syncedAt = serverNowMs`), remove from `synced_records`, and retire any stale `pending_changes` entry for that row.
       - Update `synced_category_memberships` to match the final page's `memberships`.
       - Preserve unshared categories, Inbox, non-2.0 entities, and unsynced brand-new local creates (`uid` not in `synced_records`) whose `categoryUid` is still in `memberships`.
       - Clear `sync_full_resync_staging`, clear `pendingPullCursor`, set `pendingPullIsFullResync = false`, set `completedCursor = finalCursor`.
     - Run post-commit reminder/widget side effects.
   - Else (incremental pull):
     - Start from `pendingPullCursor ?: completedCursor` with `fullResync = (cursor == null)`.
     - For each page: apply changes atomically under `sync_apply_guard` (do NOT overwrite `completedCursor` yet while `hasMore = true`!). Persist `pendingPullCursor = response.cursor` while `hasMore = true`.
     - On `410 SYNC_CURSOR_EXPIRED`: reset cursor, set `pendingPullIsFullResync = true`, clear staging, and enter `runFullResync()`.
     - On `hasMore = false`: inside the final page transaction, update `synced_category_memberships`, perform membership-loss cleanup (remove vanished categories from `synced_category_memberships` and delete their `synced_records` entries without deleting local rows), promote `completedCursor = response.cursor`, and clear `pendingPullCursor`.
     - Run post-commit reminder/widget side effects.
5. **Push phase (bounded loop draining `pending_changes`):**
   - Read `pending_changes ORDER BY seq ASC` and classify via `SyncPushPlanner` + `SparsePatchBuilder`.
   - Immediately acknowledge skipped entries (`habits`, `habit_chains`, `task_attachments`, `focus_sessions`, Inbox, unshared `CATEGORY`/`TASK_SECTION`/`TASK` without `synced_records` provenance, `DELETE` without `synced_records` provenance, zero-diff upserts, and `VIEWER` writes) by `(uid, entityType, seq)`.
   - Also detect **shared-to-unshared task moves**: live `TASK` in an unshared category whose `(uid, "tasks")` exists in `synced_records` emits `DELETE` for the task (and any synced descendant subtasks).
   - Take up to 100 mutations (and <= 900 KiB serialized UTF-8 bytes) ordered: `CATEGORY` -> `TASK_SECTION` -> parent `TASK` -> subtask `TASK` -> `DELETE`s.
   - Persist `sync_in_flight_batch` with a freshly generated `idempotencyKey` (UUIDv4), exact `requestBodyJson`, `cursorUsed = completedCursor`, and pushed `(uid, entityType, seq, operation)` entries.
   - Execute `POST /v1/sync/push` and process outcomes identically to step 3.
   - Cap total batches per run (e.g. 20 batches) to avoid holding workers indefinitely; if more remain, schedule an immediate follow-up `OneTimeWorkRequest`.
   - If any item returned `REJECTED` with `FORBIDDEN`, flag `needsFollowUpPull = true`.
6. **Follow-up pull:** If at least one mutation succeeded (or `needsFollowUpPull`), run one incremental pull pass to advance `completedCursor` past the push and converge with any concurrent edits/revocations.
7. **Finalize `sync_state`:** Update `status` (`IDLE` or `FAILED` if any permanent error was recorded during this run; wait — clear `lastError` only after a clean sync with zero failures, or keep `lastPermanentRejection` visible until next successful mutation?), `lastSuccessfulSyncAt = serverNowMs`, `consecutiveFailures = 0`, `nextRetryAfterMillis = null`.

## Transaction Boundaries vs. Android Side Effects

Per repository design rules:
- **Inside `database.withTransaction { ... }`:** ONLY Room reads/writes (`sync_apply_guard`, entity tables, `tombstones`, `synced_records`, `pending_changes`, `synced_category_memberships`, `sync_state`, `sync_in_flight_batch`, `sync_full_resync_staging`). Zero network calls, zero AlarmManager calls, zero WorkManager calls, zero Glance widget updates.
- **Outside (after `withTransaction` commits):** `SyncSideEffectNotifier` collects the IDs of tasks inserted/updated/deleted by the committed transaction and invokes `TaskReminderScheduler.scheduleReminder` / `updateReminder` / `cancelReminder` and `TodayWidgetUpdater` (best-effort; failures never roll back or fail committed sync state, and `CancellationException` propagates).
- **Recurrence & reminder invariants on apply:**
  - `reminderDate`, `completedAt`, `periodicity`, `periodicityInterval`, `repeatDays`, `monthDayOption`, `periodicityEndDate`, `spawnEpoch`, and `nextInstanceUid` are persisted verbatim from the canonical server record without re-running local rollover logic.
  - Because `completedAt` and `reminderDate` are ISO-8601 local date-times without offset (`api/openapi.yaml`), they round-trip through Room `Converters` with zero timezone shift.
  - `repeatDays` maps `DayOfWeek.value` (`1..7` Monday..Sunday) directly to the API integer array, sorted ascending for canonical snapshot stability.
  - Dangling `nextInstanceUid` is stored as `nextInstanceId = null` (resolved in a second pass after all tasks in the transaction exist, matching `conflict-resolution.md` §7).

## Scheduling & Debounce

- **Periodic work (`SyncPeriodicWorker`):** `PeriodicWorkRequestBuilder<SyncWorker>(15, TimeUnit.MINUTES)` with `NetworkType.CONNECTED`, `BackoffPolicy.EXPONENTIAL` (30 s initial delay), `ExistingPeriodicWorkPolicy.KEEP`.
- **On-demand debounced work (`SyncOnDemandWorker`):**
  - Local writes: `SyncChangeObserver` attaches a Room `InvalidationTracker.Observer("pending_changes")` only when `FeatureFlag.CLOUD_ACCOUNT` is enabled and `currentAccount != null`. On invalidation, it calls `syncScheduler.scheduleDebounced()`, which enqueues a unique `OneTimeWorkRequest` with `initialDelay = 5 SECONDS`, `NetworkType.CONNECTED`, `BackoffPolicy.EXPONENTIAL`, and `ExistingWorkPolicy.KEEP` (coalesces bursts of edits without starving under continuous typing; if edits occur during an active run, `SyncEngineImpl`'s loop or follow-up enqueue catches them).
  - App foreground: `MainActivity.onResume()` calls `syncScheduler.requestForegroundSync()`, which checks a 30-second cooldown since `lastAttemptAt` (and account/flag gate) before enqueuing `SyncOnDemandWorker` with `ExistingWorkPolicy.KEEP`.
- **Cancellation:** Observing `cloudAccountRepository.currentAccount` emitting `null` cancels both unique works and triggers `clearSyncState()`.
- **Worker retry policy:** `SyncWorker.doWork()` caps `Result.retry()` at `MAX_ATTEMPTS = 5` (returning `Result.failure()` afterwards while leaving `sync_state.status = FAILED` and `consecutiveFailures` incremented so the next periodic/foreground/edit trigger tries again later without spinning in an infinite retry loop).

## Decisions to Confirm Before Implementation

The proposal adopts the recommended defaults below; confirm or adjust any of them before `openspec apply`:

1. **Membership loss / unshare (`#294` vs Phase 5 `#300`/`#301`):** Default is to stop syncing that category and clear its `synced_records` while **keeping local rows intact**. (Alternative: delete local rows immediately for non-owner roles.)
2. **Unsynced brand-new local creates inside a still-shared category during `410` full resync:** Default is to **preserve** rows absent from `synced_records` whose `categoryUid` remains in `memberships`, while dropping previously synced rows absent from the server and retiring their pending changes. (Alternative: drop all local pending edits/creates in shared categories.)
3. **Sync cadence defaults:** Periodic `15 min`, local-edit debounce `5 s`, foreground cooldown `30 s`. (Alternative: 30/60 min periodic or different debounce.)
4. **Account disconnect `tombstones.syncedAt` cleanup:** Default is to reset `tombstones.syncedAt = NULL` along with clearing `synced_records` when an account is cleared or switched, so provenance stays consistent if a different account connects later.
5. **Feature-flag gating:** Default is to reuse `FeatureFlag.CLOUD_ACCOUNT` (no separate `SYNC_ENGINE` flag), since sync only runs when a cloud account exists and `TEMPO_API_BASE_URL` is configured.
6. **Pull-first ordering:** Default is `retry in-flight batch -> pull -> push -> follow-up pull` (avoids wasting push requests on revoked/deleted records).

## Risks & Mitigations

| Risk | Mitigation |
|:---|:---|
| Echo loop where pulled changes trigger `JournalSchema` and re-upload forever | `sync_apply_guard` checked in `JournalSchema` and `identity_update` triggers inside the same SQLite write transaction; cleared on commit/rollback and defensively on `onOpen`. |
| `409 CONFLICT` on retried push due to mutated payload or new key | Persist exact `requestBodyJson` + `idempotencyKey` in `sync_in_flight_batch` before network call; never rebuild on retry. |
| Infinite loop on `fullResync` pagination | Send `fullResync=true` only on page 1; send `fullResync=false` with continuation `cursor` on pages 2+; cap mid-snapshot `410` restarts at 2. |
| OOM or partial deletion on large full resync | Stream pages into `sync_full_resync_staging`; swap and prune absent rows atomically in one transaction only after `hasMore = false`. |
| Concurrent edit lost when push response applies | Compare current `pending_changes.seq` against pushed `seq` inside transaction; if changed, update only `synced_records`. |
| Cross-account data leak after delete/revoke/sign-in switch | Bind `sync_state.accountId`; wipe sync metadata and `synced_records` on `currentAccount == null` or `accountId` change. |
| Clock skew causing stale push or trigger-bumped `updatedAt` | Server clamps `clientUpdatedAt`; `sync_apply_guard` disables `identity_update` bump during canonical apply so Room matches `lastSyncedSnapshotJson`. |
| Sensitive content leaking in logs | Never log task/category fields, cursors, tokens, `idempotencyKey`, or `accountId`; store only bounded error kind and `ErrorCode`. |
| Detekt / Kover regression | Keep pure-Kotlin logic cleanly split (`SparsePatchBuilder`, `SyncPushPlanner`, `SyncLocalApplier`, `SyncEngineImpl`, `SyncApiClient`) and test every layer thoroughly with JUnit + MockK + Truth + Turbine + `ktor-client-mock` + Room migration test. |
