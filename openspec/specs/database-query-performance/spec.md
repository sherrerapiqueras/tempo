# database-query-performance Specification

## Purpose

Ensures hot Room queries use matching SQLite indices with a lossless v17→v18 migration, and keeps data-layer repositories off the collector thread with single-pass mapping and batched mutations.

## Requirements

### Requirement: Hot Room tables carry indices matching filter and sort queries
Schema version 18 SHALL define SQLite indices matching the hot filter and sort predicates on `tasks`, `habits`, and `habit_chains`, and `MIGRATION_17_18` SHALL create those exact indices without modifying or discarding any existing rows.

#### Scenario: Migrating from schema version 17 to 18 preserves rows and creates indices
- **WHEN** a database at schema version 17 containing existing `tasks`, `habits`, and `habit_chains` rows is migrated with `MIGRATION_17_18`
- **THEN** schema validation succeeds against exported `18.json`, all pre-existing rows remain unchanged, and `PRAGMA index_list` reports the new indices on `tasks`, `habits`, and `habit_chains`

### Requirement: Habit completion toggling avoids duplicate writes and N+1 chain lookups
When toggling a habit's completion for today, the repository SHALL update both `isCompleted` and `completionHistory` in a single SQL `UPDATE`, and when updating affected habit chains it SHALL load all target chains with their members in a single batched query rather than querying each chain in a loop.

#### Scenario: Toggling a habit belonging to multiple chains for today
- **WHEN** `HabitRepositoryImpl.toggleHabitCompletion` is called for today on a habit belonging to N chains
- **THEN** `HabitDao.updateHabitCompletionAndHistory` is called once instead of separate history and completion updates, and `HabitChainDao.getHabitChainsWithMembersByIds` is called once instead of per-chain member/chain queries

### Requirement: Repository Flows map on IO dispatcher and suppress redundant emissions
Room-backed repository Flows SHALL apply `.distinctUntilChanged()` and `.flowOn(ioDispatcher)` using the injected `@IoDispatcher`, and `TaskRepositoryImpl.getAllTasks()` SHALL assign `hasAttachments` in a single mapping pass.

#### Scenario: Repository Flow collects off the caller thread
- **WHEN** a repository Flow emits entities from Room
- **THEN** entity-to-domain mapping runs on the injected `@IoDispatcher` and duplicate mapped emissions are suppressed

### Requirement: Undo, restore, and backup paths batch reads and writes without changing conflict rules
Undo/restore and backup import paths SHALL pre-fetch existing rows in batches using `IN (:ids)` queries and perform batch inserts where supported while preserving existing `RestoreConflictException` verification and parent-first insertion invariants.

#### Scenario: Restoring a deleted task tree detects conflicts after batch prefetch
- **WHEN** `restoreDeletedTasks` runs on a snapshot whose rows already exist with differing state
- **THEN** existing rows are fetched in a single `getTasksByIds` query and `RestoreConflictException` is still thrown before committing the transaction
