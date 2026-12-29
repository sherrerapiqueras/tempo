# Tasks

## 1. Pure-Kotlin Domain Utilities

- [x] 1.1 Implement base-62 lexicographical `FractionalRank` (`between`, `after`, `before`, `generateNKeys`, `MAX_RANK_LENGTH = 64`) in `app/src/main/java/com/mandrecode/tempo/core/domain/util/FractionalRank.kt` with zero `android.*` imports, and verify `FractionalRankTest` covers prepend, append, midpoint, dense insertion, collision fallback, length guard, and OpenAPI `^[!-~]+$` compliance.
- [x] 1.2 Implement RFC 9562 `UuidV5` in `app/src/main/java/com/mandrecode/tempo/core/domain/util/UuidV5.kt` and `RecurrenceSpawnIds` (`TEMPO_RECURRENCE_NAMESPACE`) in `app/src/main/java/com/mandrecode/tempo/features/tasks/domain/util/RecurrenceSpawnIds.kt`, and verify `UuidV5Test` and `RecurrenceSpawnIdsTest` confirm deterministic lowercase canonical UUIDv5 output across repeated calls and distinct `spawnEpoch` values.

## 2. Room v19 Schema, Migration & Sync Provenance Store

- [x] 2.1 Update `CategoryEntity`, `TaskSectionEntity`, and `TaskEntity` to replace `sortOrder: Int` with `rank: String` (and add `spawnEpoch: Int = 0` on `TaskEntity`), update `DEFAULT_INBOX_CATEGORY_ENTITY` and `TaskEntity` composite sort indexes to `(..., rank, uid)`, add `syncedAt: Long? = null` on `TombstoneEntity`, and add `SyncedRecordEntity` + `SyncedRecordDao`. Verify `./gradlew kspDebugKotlin` compiles entity/DAO annotations cleanly.
- [x] 2.2 Implement `SyncProvenanceStore` (`core/domain/repository/SyncProvenanceStore.kt`), `SyncProvenanceStoreImpl` (`core/data/repository/SyncProvenanceStoreImpl.kt`), and `@Binds` in `core/di/RepositoryModule.kt`, plus `TombstoneDao.isSynced(uid, entityType)`. Verify unit tests cover synced vs unsynced records and tombstones.
- [x] 2.3 Bump `TempoDatabase` to version `19`, implement SQLite 3.32-safe `MIGRATION_18_19` (table rebuilds for `categories`, `task_sections`, `tasks` with per-scope `rank` backfill from `sortOrder ASC, id ASC`; `ALTER TABLE tombstones ADD COLUMN syncedAt`; `CREATE TABLE synced_records`), register `SyncedRecordEntity` and `syncedRecordDao()`, update `inboxCallback` to seed `rank`, and regenerate `app/schemas/com.mandrecode.tempo.core.data.local.TempoDatabase/19.json` via `./gradlew kspDebugKotlin`. Verify the Room v18→v19 migration test confirms row preservation, visual ordering parity, `spawnEpoch = 0`, `tombstones.syncedAt = NULL`, `synced_records` creation, and post-open triggers.

## 3. Domain Models, Mappers, Queries & Single-Row Reordering

- [x] 3.1 Update `Category`, `TaskSection`, `Task`, mappers (`CategoryMapper`, `TaskSectionMapper`, `TaskMapper`), DAOs (`CategoryDao`, `TaskSectionDao`, `TaskDao`), and repositories (`CategoryRepository`, `CategoryRepositoryImpl`, `TaskSectionRepository`, `TaskSectionRepositoryImpl`, `TaskRepository`, `TaskRepositoryImpl`) to use `rank: String` and sort by `rank ASC, uid ASC`. Verify `./gradlew compileDebugKotlin` passes with zero remaining `sortOrder` references on those three entities.
- [x] 3.2 Update `CreateCategoryUseCase`, `CreateTaskUseCase`, `CreateTaskWithSubtasksUseCase`, `TaskSectionRepositoryImpl.createSection(..., afterSectionId)`, `TaskSectionRepositoryImpl.moveTaskToSection`, `ReorderCategoriesUseCase`, `ReorderTaskSectionsUseCase`, `ReorderTasksUseCase`, `TaskSortCriteria`, and `GetUndatedTasksUseCase` for midpoint single-row `rank` writes (with collision / `> 64`-char scoped rebalance fallback) and `uid ASC` tie-breaking. Verify unit tests confirm a single-row update (and single `pending_changes` entry in Room-backed tests), rebalance fallback, and deterministic `uid ASC` tie-breaking.

## 4. Deterministic Recurring-Task Spawns & `spawnEpoch`

- [x] 4.1 Update `Task.asNextOccurrence`, `ToggleTaskCompletionUseCase`, and `RollOverduePeriodicTaskUseCase` to derive deterministic UUIDv5 `uid`s via `RecurrenceSpawnIds` for next occurrences and cloned subtasks, and keep all `TaskReminderScheduler` side effects strictly post-commit. Verify unit tests confirm identical `nextInstanceUid` and cloned subtask `uid`s across repeated offline completions and rollovers.
- [x] 4.2 Update `ToggleTaskCompletionUseCase.detachPeriodicCompletion` to query `SyncProvenanceStore` for the spawned next instance `uid` and increment `spawnEpoch` only when that spawn (or its tombstone) has already synced. Verify unit tests cover both synced (`spawnEpoch + 1`) and unsynced (`spawnEpoch` unchanged) detach flows.

## 5. Post-Sync Deletion Undo Safety

- [x] 5.1 Update `TaskRepositoryImpl.restoreDeletedTasks`, `CategoryRepositoryImpl.restoreDeletedCategory`, and `TaskSectionRepositoryImpl.restoreDeletedSection` to check `tombstoneDao.isSynced(uid, entityType)` per restored row: keep original `uid` when unsynced (clearing the local tombstone), and mint a fresh canonical UUIDv4 `uid` while preserving local `id` and child foreign references when synced (leaving the synced tombstone intact and journaling an `upsert` for the new `uid`). Verify unit/Room tests cover pre-sync and post-sync Undo for tasks, subtasks, categories, and sections.

## 6. Backup v2 Compatibility & Documentation

- [x] 6.1 Add optional `rank: String? = null` to `CategoryBackupDto`, `TaskSectionBackupDto`, and `TaskBackupDto`, and `spawnEpoch: Int = 0` to `TaskBackupDto`; update `BackupMapper`, `BackupRepositoryImpl`, `MergePlanner`, and `docs/BACKUP_FORMAT.md` so export emits both `rank` and derived dense `sortOrder` and import honors `rank` or backfills from `sortOrder ASC, id ASC`. Verify backup round-trip and legacy v1/v2 import unit tests pass.

## 7. Integration Verification

- [x] 7.1 Run `openspec validate feat-659-client-sync-prerequisites --strict` and confirm zero errors and zero warnings.
- [x] 7.2 Run `./gradlew ktlintFormat && ./gradlew ktlintCheck && ./gradlew :app:detekt && ./gradlew testDebugUnitTest && ./gradlew koverVerifyDebug && ./gradlew validateDebugScreenshotTest` and verify all gates pass cleanly (without growing `app/detekt-baseline.xml`).

## Workflow follow-up

- Review PR diff and run local code review loop before opening/merging PR.
- Move completed OpenSpec change to `openspec/changes/archive/` and sync main specs in the same PR before final green CI.
