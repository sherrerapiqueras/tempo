# Proposal

## Why

The data-layer performance audit identified hot-path Room query full table scans and temp B-tree sorts on `tasks`, `habits`, and `habit_chains`, N+1 queries and duplicate writes in `HabitRepositoryImpl.toggleHabitCompletion` and undo/restore/backup flows, missing `@IoDispatcher` / `.flowOn()` / `.distinctUntilChanged()` on repository Flows, triple JSON parsing on plaintext backup imports, uncached `SharedPreferences` reads, an un-sized response buffer in `CloudAccountApiClient`, a missing transaction around `HabitChainRepositoryImpl.insertHabitChain`, and a synchronous `commit = true` write in `OnboardingPreferencesRepositoryImpl.setCompleted()`.

No GitHub issue is linked for this internal performance optimization track.

## What Changes

- **Room schema v17 → v18 (`MIGRATION_17_18`)**: Add standard Room `@Index` definitions on:
  - `tasks`: `(categoryId, parentTaskId, isCompleted, sortOrder)`, `(parentTaskId, sortOrder)`, `(reminderDate)`, `(isCompleted, parentTaskId, completedAt)`
  - `habits`: `(reminderDate)`
  - `habit_chains`: `(periodicReminder)`
  Export `app/schemas/com.mandrecode.tempo.core.data.local.TempoDatabase/18.json` and add a `MigrationTest` covering v17→v18.
- **Query and transaction optimizations (no schema change)**:
  - Combine `HabitDao.updateHabitCompletionHistory` + `updateHabitCompletion` into `updateHabitCompletionAndHistory` when toggling today's habit completion; replace the 2×N chain loop in `HabitRepositoryImpl.toggleHabitCompletion` with a single `getHabitChainsWithMembersByIds(chainIds)` query.
  - Rewrite correlated `NOT IN` subqueries to `NOT EXISTS` in `TaskDao.getActiveTopLevelTasksInSection` and `TempoDatabase.OrphanedAttachmentRowsCallback`.
  - Wrap `HabitChainRepositoryImpl.insertHabitChain` in `database.withTransaction`.
- **Repository Flow discipline and single-pass mapping**:
  - Inject `@IoDispatcher` and apply `.distinctUntilChanged()` + `.flowOn(ioDispatcher)` on repository Flows across tasks, routines, focus saved sessions, and daily focus activity.
  - Single-pass entity-to-domain mapping with `hasAttachments` in `TaskRepositoryImpl.getAllTasks()`.
- **Batch reads and writes**:
  - Pre-fetch existing rows with `IN (:ids)` batch queries and use batch `@Insert` methods across undo/restore (`TaskRepositoryImpl`, `CategoryRepositoryImpl`, `HabitRepositoryImpl`, `HabitChainRepositoryImpl`) and backup (`BackupRepositoryImpl`).
  - Skip unchanged `sortOrder` writes in `TaskSectionRepositoryImpl.createSection`.
  - Reuse local task lookups in `BackupRepositoryImpl.insertMergedTasks`.
- **Backup parsing, preferences caching, and HTTP buffering**:
  - Skip encrypted envelope deserialization when `"encryptionVersion"` is absent and eliminate the throwaway `JsonObject` DOM pass in `BackupContentParser`; reuse a companion `Json` instance in `BackupRepositoryImpl`.
  - Short-circuit `FocusSessionRepositoryImpl.focusOn(taskId, date)` via `focusTodayFlow.value` when the date matches; cache parsed active live activity records in `ActiveLiveActivityPreferencesImpl`; switch `OnboardingPreferencesRepositoryImpl.setCompleted()` to `apply()`.
  - Pre-size `ByteArrayOutputStream` in `CloudAccountApiClient.readTextCapped` using response `contentLength` (clamped to `maxBytes`).

### Non-goals

- Modifying recursive identity/journal/tombstone SQLite triggers (API 24 `minSdk = 24` keeps delete-then-insert semantics).
- Changing `:backend` code, UI layers, or `TempoApp`/`MainActivity`.
- Changing externally visible backup format, validation semantics, or Undo/restore conflict semantics.

## Capabilities

### New Capabilities

- `database-query-performance`: Ensures Room schema version 18 maintains indices matching hot filter/sort queries on `tasks`, `habits`, and `habit_chains`, preserves all user data across the v17→v18 migration, and keeps repository read/write paths free of avoidable full scans, N+1 loops, and unnecessary main-thread work.

### Modified Capabilities

None.

## Impact

- `app/src/main/java/com/mandrecode/tempo/core/data/entity/{TaskEntity,HabitEntity,HabitChainEntity}.kt`
- `app/src/main/java/com/mandrecode/tempo/core/data/local/TempoDatabase.kt` and `dao/**`
- `app/schemas/com.mandrecode.tempo.core.data.local.TempoDatabase/18.json`
- `app/src/main/java/com/mandrecode/tempo/core/data/repository/DailyFocusActivityRepositoryImpl.kt`
- `app/src/main/java/com/mandrecode/tempo/core/data/preferences/{ActiveLiveActivityPreferencesImpl,OnboardingPreferencesRepositoryImpl}.kt`
- `app/src/main/java/com/mandrecode/tempo/features/{tasks,routines}/data/repository/**`
- `app/src/main/java/com/mandrecode/tempo/features/focus/data/{SavedSessionRepositoryImpl,FocusSessionRepositoryImpl}.kt`
- `app/src/main/java/com/mandrecode/tempo/features/backup/data/repository/**`
- `app/src/main/java/com/mandrecode/tempo/features/cloud/data/remote/CloudAccountApiClient.kt`
- Unit and instrumented tests for the modified DAOs, repositories, backup parsing, and v17→v18 migration.
