# Proposal

## Why

Issue `#294` (part of epic `#275`) delivers the Android-side sync engine for Tempo & Habits milestone 2.0 shared lists. Its backend and local prerequisites are already merged on `origin/main`: the OpenAPI 3.1 contract (`#31` / PR `#688`), the `pending_changes` mutation journal (`#546`), opt-in anonymous cloud account auth (`#290`), client sync prerequisites including `rank`, `spawnEpoch`, `synced_records`, and `tombstones.syncedAt` (`#659` / PR `#689`), and the server-side `GET /v1/sync/pull` and `POST /v1/sync/push` endpoints (`#296` / PR `#691`). Without the Android engine, devices cannot push local edits from `pending_changes`, apply remote deltas or conflict outcomes, recover from `410 SYNC_CURSOR_EXPIRED`, or surface sync health to Settings.

## What Changes

- Add an opt-in, local-first Android sync engine (`features/sync/`) that runs strictly when `FeatureFlag.CLOUD_ACCOUNT` is enabled, a local cloud account credential exists, and `TEMPO_API_BASE_URL` is configured — local-only users perform zero sync network activity.
- Extend Room from schema **v19 to v20** (`MIGRATION_19_20`) to persist durable sync metadata alongside the existing v19 `synced_records` and `tombstones.syncedAt`:
  - `sync_state` (account binding, completed cursor, pending pull cursor, full-resync flag, status, last success/attempt timestamps, error metadata, retry/backoff state)
  - `synced_category_memberships` (server-reported shared category `uid`, `role`, and `joinedAt`)
  - `sync_in_flight_batch` (persisted `idempotencyKey`, exact serialized request body, cursor used, and pushed journal entries for safe retry across process death)
  - `sync_full_resync_staging` (paged snapshot staging for atomic `410 SYNC_CURSOR_EXPIRED` full resync)
  - `sync_apply_guard` (single-row transactional guard suppressing echo writes into `pending_changes` and suppressing timestamp bumps when applying authoritative server rows)
  - Widen `SyncedRecordEntity.serverVersion` from `Int` to `Long` (same SQLite `INTEGER` affinity) to match OpenAPI and backend `version: Long`, and fix `PendingChangeDao.acknowledge` to filter by `(uid, entityType, seq)`.
- Implement Ktor `SyncApiClient` against `GET /v1/sync/pull` and `POST /v1/sync/push`, reusing `CloudAccountRepositoryImpl`'s single-flight `Mutex`-serialized token refresh and RFC 9457 `ProblemDetails` parsing.
- Implement `SparsePatchBuilder` and canonical snapshot serialization enforcing `docs/design/conflict-resolution.md` atomic field groups (`Completion`, `Recurrence`, `Placement`), `baseVersion = 0` full-record creates, fractional `rank`, `spawnEpoch`, `nextInstanceUid`, and strict `docs/design/sync-boundary.md` filtering (2.0 shared entities only, never Inbox, tombstone provenance via `synced_records`, `DELETE` emission when a previously synced task moves to an unshared category).
- Implement transactional remote apply and push-outcome handling (`APPLIED`, `MERGED`, `TOMBSTONED`, `REJECTED`), retiring journal entries individually by `(uid, entityType, seq)` without losing edits made while a push is in flight, distinguishing retryable vs. permanent failures so rejected mutations never retry forever, and triggering reminder/widget side effects strictly after Room transactions commit.
- Handle `410 SYNC_CURSOR_EXPIRED` on both pull and push via staged paged `fullResync=true` recovery (passing `fullResync=false` with the continuation cursor on pages 2+) where server state wins atomically once `hasMore = false`.
- Schedule reliable background sync with `WorkManager` (`HiltWorker`, `NetworkType.CONNECTED`, exponential backoff), debounced on-demand sync on app foreground and local `pending_changes` updates (via Room `InvalidationTracker`), and immediate cancellation/cleanup on account removal, revocation, or account switch.
- Expose an observable, pure-Kotlin `SyncStatusSnapshot` (`StateFlow`) (`IDLE`, `SYNCING`, `FAILED`, `lastSuccessfulSyncAt`, `lastError`, `pendingChangeCount`, `consecutiveFailures`) for the Settings UI (`#295`), with zero modal interruptions and never blocking the UI.

### Non-Goals

- No Settings or Sync Status UI changes (`#295` owns the UI surfacing).
- No category sharing/unsharing UI, invite link flows, or member management endpoints/UI (`#298`, `#299`, `#300`, `#301` own sharing lifecycle and unshare/leave UX).
- No cross-stack contract test suite (`#297` owns spec/server/client contract tests).
- No milestone 2.1 (`SPACE`) or 3.0 (`HABIT`, `HABIT_CHAIN`, `HABIT_COMPLETION`, `HABIT_CHAIN_MEMBER`, `FOCUS_SESSION`, `TASK_ATTACHMENT`, `USER_SETTINGS`) syncing.
- No FCM push-to-sync (`#311`) or realtime WebSocket sync.
- No backend changes (`:backend` endpoints from `#296` are already merged on `origin/main`).
- No removal of existing unshared local rows when a membership disappears or when an account is cleared; local-first safety applies.

## Capabilities

### New Capabilities

- `android-sync-engine`: Client-side 2.0 delta sync orchestration, durable Room sync metadata and echo-suppression guard, sparse 3-way patch generation, tombstone provenance, atomic pull/push application, `410 SYNC_CURSOR_EXPIRED` staged full resync, WorkManager/debounced scheduling, account-absent isolation, failure classification, and observable sync status.

### Modified Capabilities

None. Existing capabilities (`client-sync-prerequisites`, `mutation-journal`, `deletion-tombstones`, `android-cloud-account`, `backend-sync-endpoints`, `sync-api-contract`) remain unchanged at spec level; `android-sync-engine` consumes and honors their contracts.

## Impact

- **Affected module:** `:app` only (`:backend` and `:benchmark` untouched).
- **Database / schema:** `TempoDatabase` v19 -> v20 (`MIGRATION_19_20`), new exported schema `app/schemas/com.mandrecode.tempo.core.data.local.TempoDatabase/20.json`, updated `JournalSchema` and `EntityIdentitySchema` trigger conditions reconciled on `onOpen`.
- **Existing classes touched minimally:** `TempoDatabase`, `SyncedRecordEntity`/`SyncedRecordDao`, `PendingChangeDao`, `CategoryDao`, `TaskSectionDao`, `TaskDao`, `TombstoneDao`, `CloudAccountRepositoryImpl` (shared authenticated-request runner), `CloudAccountModule` / `RepositoryModule` / `DatabaseModule` / `SyncDaoModule`, `TempoApp`, `MainActivity`, and `app/build.gradle.kts` (only if any Kover exclusion is needed for pure Android glue — avoid unnecessary exclusions).
- **Dependencies:** Zero new third-party dependencies required; reuses existing Ktor Client, `kotlinx.serialization`, Room, Hilt, `androidx.hilt:hilt-work`, `androidx.work:work-runtime-ktx`, `kotlinx-datetime`, MockK, Truth, Turbine, and `ktor-client-mock`.
- **Follow-up issues:** `#295` (Settings sync status UI), `#297` (contract tests), `#298`/`#299`/`#300` (category sharing & invites), `#301` (move tasks in/out of shared categories UX & re-share fresh `uid`).
