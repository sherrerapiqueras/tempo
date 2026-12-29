# Proposal

## Why

Before the Android sync engine (`#294`) and shared-list UI (`#302`) can safely exchange data with `:backend`, the local Room schema and task domain logic must satisfy the three client-side invariants defined in `docs/design/conflict-resolution.md` (`#29`): single-row fractional ordering (`rank`), deterministic recurring-task spawn identities (`spawnEpoch` + UUIDv5), and post-sync deletion Undo safety. Without them, concurrent reorders rewrite sibling rows and amplify conflicts, concurrent offline completions of recurring tasks fork duplicate series, and undoing an already-synced deletion attempts to resurrect a delete-wins tombstone.

Implements GitHub issue **#659** (part of `#275`).

## What Changes

- **Fractional indexing (`rank: String`) replacing `sortOrder: Int`** on `categories`, `task_sections`, and `tasks` (Room v18 → v19 migration backfilling from `sortOrder ASC, id ASC`):
  - Add pure-Kotlin base-62 fractional key generator (`FractionalRank`) with a 64-character key-length guard and sibling rebalance fallback.
  - Update reordering (`ReorderTasksUseCase`, `ReorderCategoriesUseCase`, `ReorderTaskSectionsUseCase`, `TaskSectionRepositoryImpl.createSection(..., afterSectionId)`, `TaskSectionRepositoryImpl.moveTaskToSection`) to compute a midpoint key and mutate **only the moved row** in the normal case (producing a single `pending_changes` entry).
  - Order queries and UI comparators by `rank ASC, uid ASC` (deterministic tie-breaking).
- **Deterministic recurring-task spawns (`spawnEpoch` + UUIDv5):**
  - Add `spawnEpoch: Int = 0` to `tasks` (Room v18 → v19).
  - Add pure-Kotlin RFC 9562 UUIDv5 helper (`UuidV5`) and `RecurrenceSpawnIds` (`TEMPO_RECURRENCE_NAMESPACE`).
  - Update `ToggleTaskCompletionUseCase` and `RollOverduePeriodicTaskUseCase` to derive deterministic UUIDv5 `uid`s for the spawned next occurrence (`"$sourceUid:next:$spawnEpoch"`) and its cloned subtasks (`"$nextInstanceUid:subtask:${subtask.uid}"`).
  - Update `detachPeriodicCompletion` to increment `spawnEpoch` when the spawned next instance has already been synced to the server.
- **Sync provenance storage & post-sync Undo safety:**
  - Add `synced_records(uid, entityType, serverVersion, lastSyncedSnapshotJson, syncedAt)` table and `SyncProvenanceStore` domain interface for querying whether a record or tombstone has already been synced.
  - Add nullable `syncedAt: Long? = null` to `tombstones`.
  - Update `TaskRepositoryImpl.restoreDeletedTasks`, `CategoryRepositoryImpl.restoreDeletedCategory`, and `TaskSectionRepositoryImpl.restoreDeletedSection`: pre-sync Undo (`syncedAt == null`) preserves the original `uid`; post-sync Undo (`syncedAt != null`) restores with a fresh UUIDv4 `uid` while keeping local `id` relationships and leaving the synced tombstone intact.
- **Additive backup v2 compatibility:**
  - Add optional `rank: String? = null` to `CategoryBackupDto`, `TaskSectionBackupDto`, and `TaskBackupDto`, and `spawnEpoch: Int = 0` to `TaskBackupDto` (`schemaVersion = 2`).
  - Export writes both `rank` and derived dense integer `sortOrder`; import honors `rank` when present and backfills evenly spaced `rank` keys from `sortOrder ASC, id ASC` for older v1/v2 backup files.
- **Non-goals:**
  - No network sync engine, HTTP client calls, or background WorkManager sync (`#294`).
  - No backend sync/sharing route changes (`#296`, `#298`, `#299`).
  - No sharing UI or conflict diagnostics (`#302`).
  - No fractional indexing migration for 3.0 `habit_chain_members` (remains `sortOrder: Int` until 3.0).

## Capabilities

### New Capabilities
- `client-sync-prerequisites`: Client-side fractional ordering (`rank`), single-row reordering with `uid ASC` tie-breaking, deterministic UUIDv5 recurring-task spawns with `spawnEpoch`, and `synced_records` provenance lookup.

### Modified Capabilities
- `deletion-tombstones`: Track `tombstones.syncedAt` and ensure Undo of an already-synced deletion restores with a fresh `uid` while preserving the synced tombstone and local `id` relationships.
- `backup-format`: Carry optional `rank` and `spawnEpoch` additively in `schemaVersion = 2` backups while maintaining backward-compatible `sortOrder` export and import.

## Impact

- **Database / Schema:** `TempoDatabase` v18 → v19 (`MIGRATION_18_19`, regenerated `app/schemas/com.mandrecode.tempo.core.data.local.TempoDatabase/19.json`), `CategoryEntity`, `TaskSectionEntity`, `TaskEntity`, `TombstoneEntity`, new `SyncedRecordEntity` & `SyncedRecordDao`, updated `CategoryDao`, `TaskSectionDao`, `TaskDao`, `inboxCallback`.
- **Domain / Data:** `core/domain/util/FractionalRank.kt`, `core/domain/util/UuidV5.kt`, `core/domain/repository/SyncProvenanceStore.kt`, `core/di/RepositoryModule.kt`, `features/tasks/` models, mappers, repositories, reorder/create/toggle/rollover use cases, `TaskSortCriteria`, and `features/backup/` DTOs/mapper/`MergePlanner`.
- **Docs:** `docs/BACKUP_FORMAT.md` updated for optional `rank` and `spawnEpoch`.
- **Unblocks:** `#294` (Android sync engine) and `#302` (shared-list UI).
