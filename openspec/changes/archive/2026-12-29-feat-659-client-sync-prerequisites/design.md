# Design

## Context

See `proposal.md` for motivation and scope. Relevant codebase constraints observed on `main`:
- `TempoDatabase` is currently at **version 18** (`EntityIdentitySchema.TABLES` covers `categories`, `tasks`, `task_sections`, `habits`, `habit_chains`, `task_attachments`, `focus_sessions`). Triggers in `EntityIdentitySchema`, `TombstoneSchema`, and `JournalSchema` are reconciled on every `onOpen`.
- `api/openapi.yaml` (merged in `#688`) defines `rank` as printable ASCII `^[!-~]+$` (`1..128` chars) and `spawnEpoch` as `integer >= 0` on `TaskRecord` / `TaskPatch`.
- `ToggleTaskCompletionUseCase` and `RollOverduePeriodicTaskUseCase` both spawn next occurrences via `Task.asNextOccurrence()` and clone subtasks via `Task.asNew()`.
- `CategoryRepositoryImpl.restoreDeletedCategory`, `TaskRepositoryImpl.restoreDeletedTasks`, and `TaskSectionRepositoryImpl.restoreDeletedSection` restore rows directly from in-memory deletion snapshots inside `database.withTransaction`.
- `BackupFileDto` (`schemaVersion = 2`) currently carries `sortOrder: Int` on categories, sections, tasks, and habit chain members.

## Goals / Non-Goals

**Goals:**
- Implement all three client prerequisites from `docs/design/conflict-resolution.md` (`#29`) cleanly in Room v19 and pure Kotlin domain code.
- Guarantee single-row updates for normal reorders (`1` `pending_changes` entry) and deterministic ordering under concurrent `rank` collisions.
- Ensure recurring-task spawns and detached periodic completions obey deterministic UUIDv5 identity invariants without ever calling Android schedulers inside DB transactions.
- Preserve backward compatibility with existing v1/v2 manual backup files.

**Non-Goals:**
- Network sync engine, HTTP push/pull, or conflict-resolution server code (`#294`, `#296`).
- Migrating `habit_chain_members.sortOrder` (3.0 scope).

## Decisions

### 1. Base-62 Lexicographical Fractional Indexing (`FractionalRank`)
- Place a pure-Kotlin utility at `app/src/main/java/com/mandrecode/tempo/core/domain/util/FractionalRank.kt` using alphabet `0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz` (strictly ASCII-ordered and valid against OpenAPI `^[!-~]+$`).
- Implement variable-length integer-prefix fractional indexing (Greenspan / Rocicorp algorithm):
  - `between(prev: String?, next: String?): String`
  - `after(prev: String?): String` / `before(next: String?): String`
  - `generateNKeys(count: Int, start: String? = null, end: String? = null): List<String>`
  - `MAX_RANK_LENGTH = 64` (triggers scoped sibling rebalance only when a generated midpoint exceeds 64 chars or when `prev >= next` due to an exact collision).
- **Alternative rejected:** Fixed-width decimal strings or floating-point numbers — floats lose precision after ~50 bisections in the same gap, and fixed-width decimals cannot grow cleanly across repeated prepends.
- **Alternative rejected:** Base-94 alphabet — harder to read in logs/JSON diffs and contains YAML/SQL-sensitive quote/escape characters.

### 2. Pure-Kotlin RFC 9562 UUIDv5 (`UuidV5` & `RecurrenceSpawnIds`)
- Place `app/src/main/java/com/mandrecode/tempo/core/domain/util/UuidV5.kt` using `java.security.MessageDigest.getInstance("SHA-1")` (pure JVM, zero `android.*` imports — matches `DOMAIN.md`).
- Define a fixed Tempo namespace UUID (`TEMPO_RECURRENCE_NAMESPACE`) in `features/tasks/domain/util/RecurrenceSpawnIds.kt`:
  - `nextOccurrenceUid(sourceUid: String, spawnEpoch: Int): String` → `UUIDv5(TEMPO_RECURRENCE_NAMESPACE, "$sourceUid:next:$spawnEpoch")`
  - `clonedSubtaskUid(nextInstanceUid: String, originalSubtaskUid: String): String` → `UUIDv5(TEMPO_RECURRENCE_NAMESPACE, "$nextInstanceUid:subtask:$originalSubtaskUid")`
- Keep `Task.asNextOccurrence(reminderDate, uid = UNSET_UID)` compatible with callers that do not pass a `uid`, while both `ToggleTaskCompletionUseCase` and `RollOverduePeriodicTaskUseCase` supply the deterministic UUIDv5 whenever `currentTask.uid` is non-empty (and cloned subtasks supply deterministic UUIDv5 whenever both `nextInstanceUid` and `subtask.uid` are non-empty).
- **Idempotency invariant:** If `nextInstanceUid` already exists locally (e.g. from retry or prior sync), insertion checks/reuses it without duplicating rows.

### 3. Room v18 → v19 Migration (`MIGRATION_18_19`)
- Because Android API 31 ships SQLite 3.32 (prior to `DROP COLUMN` support in 3.35), drop `sortOrder` via safe table-rebuild (`CREATE TABLE *_new`, copy + compute `rank`, `DROP TABLE`, `ALTER TABLE RENAME`, recreate indexes) inside `MIGRATION_18_19`:
  - `categories`: add `rank TEXT NOT NULL DEFAULT 'a0'`, backfill per `(isDefault DESC, sortOrder ASC, id ASC)` with `FractionalRank.generateNKeys(count)` so Inbox always precedes user categories, drop `sortOrder`, recreate `index_categories_uid`.
  - `task_sections`: add `rank TEXT NOT NULL DEFAULT 'a0'`, backfill per `categoryId` ordered by `(sortOrder ASC, id ASC)`, drop `sortOrder`, recreate `index_task_sections_categoryId` and `index_task_sections_uid`.
  - `tasks`: add `rank TEXT NOT NULL DEFAULT 'a0'` and `spawnEpoch INTEGER NOT NULL DEFAULT 0`, backfill top-level tasks per `categoryId` and subtasks per `parentTaskId` ordered by `(sortOrder ASC, id ASC)`, drop `sortOrder`, recreate all indexes updating sort indexes to `(categoryId, parentTaskId, isCompleted, rank, uid)` and `(parentTaskId, rank, uid)`.
  - `tombstones`: `ALTER TABLE tombstones ADD COLUMN syncedAt INTEGER DEFAULT NULL` (no table rebuild needed).
  - `synced_records`: `CREATE TABLE IF NOT EXISTS synced_records (uid TEXT NOT NULL, entityType TEXT NOT NULL, serverVersion INTEGER NOT NULL, lastSyncedSnapshotJson TEXT NOT NULL, syncedAt INTEGER NOT NULL, PRIMARY KEY(uid, entityType))`.
- Update `TempoDatabase.inboxCallback` to insert `rank = DEFAULT_INBOX_CATEGORY_ENTITY.rank` (`"a0"` or `"Zz"` — specifically `FractionalRank.FIRST_KEY` `"a0"` while ordering categories by `isDefault DESC, rank ASC, uid ASC`).
- Notice `EntityIdentitySchema.TriggersCallback` runs on `onOpen` *after* `MIGRATION_18_19`, so identity/tombstone/journal triggers attach cleanly to rebuilt tables.

### 4. Reordering & Single-Row Writes
- `ReorderTasksUseCase`, `ReorderCategoriesUseCase`, and `ReorderTaskSectionsUseCase` compute `prev = movedList.getOrNull(toIndex - 1)?.rank` and `next = movedList.getOrNull(toIndex + 1)?.rank`.
  - When `prev == null && next == null`, no-op.
  - When midpoint `candidate = FractionalRank.between(prev, next)` is strictly between `prev` and `next` and `candidate.length <= MAX_RANK_LENGTH`, mutate **only** `moved` (`1` row write, `1` `pending_changes` entry).
  - Otherwise (exact collision `prev == next`, or key length `> 64`), rebalance the passed sibling list via `FractionalRank.generateNKeys(count)` (confined to the scope's bounds when surrounded by neighbors).
- Same single-row rule applies to `TaskSectionRepositoryImpl.createSection(..., afterSectionId)` and `TaskSectionRepositoryImpl.moveTaskToSection`.
- Notice `EntityIdentitySchema`'s `journal_update_*` trigger fires whenever `updatedAt` advances; updating only 1 row produces exactly 1 `pending_changes` entry.

### 5. `SyncProvenanceStore` & Post-Sync Undo
- Define pure-Kotlin interface `core/domain/repository/SyncProvenanceStore.kt`:
  - `suspend fun hasRecordSynced(uid: String, entityType: String): Boolean`
  - `suspend fun hasTombstoneSynced(uid: String, entityType: String): Boolean`
- Implement in `core/data/repository/SyncProvenanceStoreImpl.kt` querying `SyncedRecordDao` and `TombstoneDao`, bound in `core/di/RepositoryModule.kt`.
- **In `ToggleTaskCompletionUseCase.detachPeriodicCompletion`:**
  - Read `currentTask.nextInstanceId`, look up that spawned task's `uid` (if still present) or compute `RecurrenceSpawnIds.nextOccurrenceUid(currentTask.uid, currentTask.spawnEpoch)`, and check `syncProvenanceStore.hasRecordSynced(nextUid, "tasks") || syncProvenanceStore.hasTombstoneSynced(nextUid, "tasks")`.
  - If true, increment `spawnEpoch = currentTask.spawnEpoch + 1` on the detached task inside the Room transaction. Otherwise preserve `spawnEpoch`.
- **In Undo restore methods (`TaskRepositoryImpl`, `CategoryRepositoryImpl`, `TaskSectionRepositoryImpl`):**
  - Inside `database.withTransaction`, for each entity in the snapshot, check `tombstoneDao.isSynced(entity.uid, tableName)` (`syncedAt IS NOT NULL`).
  - **Pre-sync (`false`):** restore with the original `uid` (existing `identity_resurrect_*` trigger clears the local tombstone and `journal_insert_*` coalesces `pending_changes` to `upsert`).
  - **Post-sync (`true`):** restore with `uid = UUID.randomUUID().toString()` (lowercase canonical) while preserving local `id` so local `categoryId`/`sectionId`/`parentTaskId`/`task_attachments.taskId` remain unbroken. The old `uid`'s synced tombstone is never touched, and `journal_insert_*` writes a fresh `upsert` for the new `uid`.
  - **Important:** `TaskEntity` / `CategoryEntity` / `TaskSectionEntity` `identity_insert_*` keeps explicit `uid`, `createdAt`, `updatedAt`; passing a newly generated UUIDv4 avoids triggering `identity_immutable_*` because it is an `INSERT` (row was deleted), not an `UPDATE`.

### 6. Transaction Boundaries vs Scheduler Side Effects
- All Room mutations for periodic completion, rollover, detach, reordering, and Undo restore run inside `database.withTransaction`.
- All `TaskReminderScheduler` calls (`cancel`, `schedule`, `dismissNotification`) remain strictly **post-commit**, outside the transaction, matching the existing architecture in `ToggleTaskCompletionUseCase` and `RollOverduePeriodicTaskUseCase`.

### 7. Backup v2 Compatibility
- Add `@Serializable` optional `val rank: String? = null` to `CategoryBackupDto`, `TaskSectionBackupDto`, and `TaskBackupDto`, and `val spawnEpoch: Int = 0` to `TaskBackupDto`.
- Export populates `rank` from the persisted entity and derives dense integer `sortOrder` (`0, 1, 2, ...`) per scope for older readers.
- Import keeps `rank` when non-blank and strictly ordered; when missing/blank (older v1/v2 files), assigns evenly spaced `rank` keys in `(sortOrder ASC, id ASC)` order via `FractionalRank.generateNKeys`.
- `MergePlanner` compares categories/sections/tasks by `rank` (with `uid ASC` tie-break) and assigns `FractionalRank.after(maxRank)` when appending merged items.

## Risks / Trade-offs

- **Table rebuild in `MIGRATION_18_19` drops and recreates `categories`, `task_sections`, `tasks`** → Verify via Room `MigrationTestHelper` with realistic v18 fixtures (Inbox, custom categories, sections, tasks, nested subtasks, tombstones) that zero rows, indexes, UIDs, or timestamps are lost and `rank` preserves prior visual order.
- **`EntityIdentitySchema` trigger check on rebuilt tables** → `TriggersCallback.onOpen` runs after migrations; verify in instrumented/migration test that triggers exist and fire correctly after upgrade.
- **Large test surface touching `sortOrder`** → Search and update all unit/instrumented test fixtures cleanly while keeping `HabitChainMemberEntity.sortOrder` untouched.
- **Post-sync Undo preserves `id` with fresh `uid`** → Verify no `RestoreConflictException` or trigger violation occurs when re-inserting with `existing == null` and fresh `uid`.
