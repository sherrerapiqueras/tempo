# Design

## Schema Migration (v17 → v18)

Add standard Room `@Index` annotations (no partial `WHERE` clauses, so Room's identity check against exported `18.json` stays exact):

- `TaskEntity` (`tasks`):
  - `Index(value = ["categoryId", "parentTaskId", "isCompleted", "sortOrder"])` → `index_tasks_categoryId_parentTaskId_isCompleted_sortOrder`
  - `Index(value = ["parentTaskId", "sortOrder"])` → `index_tasks_parentTaskId_sortOrder`
  - `Index(value = ["reminderDate"])` → `index_tasks_reminderDate`
  - `Index(value = ["isCompleted", "parentTaskId", "completedAt"])` → `index_tasks_isCompleted_parentTaskId_completedAt`
  - Existing single-column indices (`categoryId`, `parentTaskId`, `sectionId`, unique `uid`) are retained so no existing query plan regresses and `MIGRATION_17_18` is purely additive (`CREATE INDEX IF NOT EXISTS`).
- `HabitEntity` (`habits`):
  - `Index(value = ["reminderDate"])` → `index_habits_reminderDate`
- `HabitChainEntity` (`habit_chains`):
  - `Index(value = ["periodicReminder"])` → `index_habit_chains_periodicReminder`

`TempoDatabase.version` bumps to `18`, `MIGRATION_17_18` is appended to `MIGRATIONS`, and `kspDebugKotlin` exports `18.json`.

## Data Invariants & Transaction Boundaries

- **Delete-then-insert trigger semantics**: Unchanged (`minSdk = 24` lacks `ON CONFLICT ... DO UPDATE`). Triggers are untouched in this change.
- **Habit completion toggle**: `HabitDao.updateHabitCompletionAndHistory(id, isCompleted, completionHistory)` runs inside the existing `database.withTransaction` block. Live Activity updates remain outside the transaction so the DB lock is released before IPC.
- **Chain creation atomicity**: `HabitChainRepositoryImpl.insertHabitChain` is wrapped in `database.withTransaction` so the chain row and member rows commit atomically.
- **Undo/restore conflict detection**: Batch pre-fetch (`getTasksByIds`, `getSectionsByIds`, `getHabitsByIds`, `getHabitChainsByIds`) checks every snapshot row against the stored row with `verifyRestoredEntity` / `insertOrVerifyRestoredEntity` inside the same transaction, then inserts only missing rows in batches. Parent-first ordering is preserved for task inserts; if all rows to insert are absent, `insertTasks` preserves foreign/parent ordering cleanly.
- **`NOT EXISTS` rewrites**:
  - `TaskDao.getActiveTopLevelTasksInSection` replaces `sectionId NOT IN (SELECT id FROM task_sections WHERE categoryId = tasks.categoryId)` with `NOT EXISTS (SELECT 1 FROM task_sections s WHERE s.id = tasks.sectionId AND s.categoryId = tasks.categoryId)`.
  - `TempoDatabase.OrphanedAttachmentRowsCallback` replaces `WHERE taskId NOT IN (SELECT id FROM tasks)` with `WHERE NOT EXISTS (SELECT 1 FROM tasks t WHERE t.id = task_attachments.taskId)`.

## Backup Parsing (Single-Pass Plaintext Path)

- Move `Json` instance to `BackupRepositoryImpl.companion object` (reused across calls).
- In `resolvePlaintext`, skip `decodeFromString<BackupEncryptedEnvelopeDto>` unless `content.contains("\"encryptionVersion\"")`.
- In `validatePlaintextBackup`, replace the throwaway `parseToJsonElement` DOM pass with a single `decodeFromString<BackupImportDto>` (an internal DTO with nullable payload fields and an `UNSET_EXPORT_VERSION` sentinel `JsonElement` default to distinguish absent vs present `exportVersion`, including explicit `null`).
  - Only when `BackupImportDto` throws `SerializationException` do we decode a tiny `BackupHeaderProbeDto` (which ignores unknown fields) to distinguish `UnsupportedVersion` (> `BACKUP_SCHEMA_VERSION`, no `exportVersion`) from `CorruptFile`.

## Preferences Caching & HTTP Buffering

- `FocusSessionRepositoryImpl.focusOn(taskId, date)`: if `date == clock.todayIn(TimeZone.currentSystemDefault())` and stored `KEY_SESSIONS_DATE` matches `date`, read directly from `focusTodayFlow.value[taskId] ?: TaskFocusToday()` instead of re-splitting `KEY_SESSIONS_BY_TASK`.
- `ActiveLiveActivityPreferencesImpl`: cache the parsed `Map<Long, LocalDate>` in memory (synchronized for thread safety) and update it on `persist`.
- `OnboardingPreferencesRepositoryImpl.setCompleted()`: use `apply()` instead of synchronous `commit = true`.
- `CloudAccountApiClient.readTextCapped`: accept optional `contentLength: Long? = null` and pre-size `ByteArrayOutputStream` to `contentLength.coerceIn(0, maxBytes)` (defaulting to a modest initial buffer when unknown).
