# client-sync-prerequisites Specification

## Purpose

Defines the client-side data model and domain invariants required by Tempo's conflict-resolution model (`#29`) before cloud sync ships: lexicographical fractional ordering (`rank`), single-row reordering with deterministic `uid ASC` tie-breaking, deterministic UUIDv5 recurring-task spawns with `spawnEpoch`, and local sync-provenance lookup.

## Requirements

### Requirement: Fractional ordering replaces integer sort order on syncable task entities
Categories, task sections, and tasks SHALL store manual order as a non-empty printable ASCII lexicographical `rank` key (base-62 `0-9A-Za-z`, matching the OpenAPI `rank` pattern `^[!-~]+$`). Upgrading from Room v18 to v19 SHALL backfill `rank` in prior `(sortOrder ASC, id ASC)` order per sibling scope without losing visual ordering.

#### Scenario: Upgrading preserves existing order
- **WHEN** a v18 database containing categories, task sections, tasks, and subtasks is upgraded to v19
- **THEN** each row receives a strictly increasing base-62 `rank` matching its prior `sortOrder ASC, id ASC` order within its scope, and `sortOrder` is removed

#### Scenario: Fresh install seeds Inbox with a valid rank
- **WHEN** a new v19 database opens and seeds the default Inbox category
- **THEN** the Inbox category is stored with a valid printable ASCII `rank` key

### Requirement: Reordering mutates only the moved row in the normal case
Moving a category, task section, or task between neighbors SHALL compute a midpoint `rank` strictly between those neighbors and update only the moved row (emitting one `pending_changes` entry). Sibling rows SHALL be rebalanced only when a rank collision prevents finding a midpoint or when the generated key exceeds 64 characters.

#### Scenario: Dragging a task updates a single row
- **WHEN** a user drags a task between two neighbors with distinct `rank` keys
- **THEN** only the moved task's `rank` changes and exactly one row is updated in `pending_changes`

#### Scenario: Key-length guard triggers scoped rebalancing
- **WHEN** inserting between two neighbors would produce a `rank` longer than 64 characters or encounter an exact tie
- **THEN** the affected sibling group is rebalanced with evenly spaced base-62 keys while preserving the requested visual order

### Requirement: Ordered queries and UI comparators break rank ties by uid
Every query and comparator that orders categories, task sections, tasks, or subtasks by manual order SHALL sort by `rank ASC, uid ASC` so concurrent inserts with identical `rank` keys render identically on all devices.

#### Scenario: Exact rank collision orders deterministically
- **WHEN** two tasks in the same scope share the exact same `rank`
- **THEN** queries and UI sorting return the task with the lexicographically smaller `uid` first

### Requirement: Recurring-task spawns use deterministic UUIDv5 identifiers and spawnEpoch
Tasks SHALL carry `spawnEpoch: Int = 0`. Completing a periodic parent task or rolling over an overdue periodic task SHALL derive the next occurrence `uid` deterministically via RFC 9562 UUIDv5 from `TEMPO_RECURRENCE_NAMESPACE` and `"$sourceUid:next:$spawnEpoch"`, and each cloned subtask `uid` from `"$nextInstanceUid:subtask:${subtask.uid}"`.

#### Scenario: Two offline completions derive the same next instance uid
- **WHEN** two devices independently complete the same periodic task with equal `uid` and `spawnEpoch`
- **THEN** both derive the exact same `nextInstanceUid` and identical cloned subtask `uid`s

#### Scenario: Detaching an already-synced periodic spawn increments spawnEpoch
- **WHEN** a user unchecks an archived periodic task whose spawned next occurrence is already recorded in `synced_records`
- **THEN** the task's `spawnEpoch` increments by 1 so a future re-completion derives a non-colliding UUIDv5

#### Scenario: Detaching an unsynced periodic spawn preserves spawnEpoch
- **WHEN** a user unchecks an archived periodic task whose spawned next occurrence has not synced
- **THEN** the task's `spawnEpoch` remains unchanged

### Requirement: Sync provenance store tracks synced records and tombstones
The local database SHALL maintain `synced_records(uid, entityType, serverVersion, lastSyncedSnapshotJson, syncedAt)` and expose a pure-Kotlin provenance lookup so domain and data code can determine whether a record or tombstone has already been exchanged with the server.

#### Scenario: Querying provenance before any sync
- **WHEN** no row exists in `synced_records` and `tombstones.syncedAt` is null
- **THEN** provenance queries report both the record and the tombstone as unsynced
