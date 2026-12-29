## ADDED Requirements

### Requirement: Tombstones track when a deletion has been synced
Each tombstone row SHALL carry a nullable `syncedAt` UTC epoch-millisecond timestamp that remains `NULL` until the sync engine acknowledges uploading the deletion to the server. Upgrading from v18 to v19 SHALL keep all existing tombstones with `syncedAt = NULL`.

#### Scenario: Newly deleted record starts unsynced
- **WHEN** a task, category, or task section is deleted
- **THEN** its tombstone is recorded with `syncedAt = NULL`

## MODIFIED Requirements

### Requirement: Restoring a record clears its tombstone
When a deleted record whose tombstone has not synced (`syncedAt IS NULL`) is restored via Undo, it SHALL be re-inserted under its original `uid` and its local tombstone SHALL be removed. When its tombstone has already synced (`syncedAt IS NOT NULL`), Undo SHALL restore the record with a fresh UUIDv4 `uid`, keep its local `id` relationships intact, preserve the synced tombstone for the old `uid`, and journal an `upsert` for the new `uid`.

#### Scenario: Undo after delete
- **WHEN** the user deletes a task whose tombstone has `syncedAt = NULL` and taps Undo
- **THEN** the task is back with its original `uid`, and no tombstone exists for that `uid`

#### Scenario: Post-sync Undo after delete
- **WHEN** the user deletes a task, category, or section whose tombstone has `syncedAt != NULL` and taps Undo
- **THEN** the record is restored with a fresh UUIDv4 `uid`, the original local `id` and child references remain valid, the synced tombstone for the old `uid` remains intact, and `pending_changes` records an `upsert` for the new `uid`
