## MODIFIED Requirements

### Requirement: Membership loss stops syncing without deleting local rows
When a completed pull or full resync omits a previously synced `categoryUid` from `memberships`, the sync engine SHALL remove its membership and synced metadata, delete the local category, sections, and tasks inside `sync_apply_guard` (without local tombstones), fall back `isDefault` to Inbox, and cancel reminders post-commit.

#### Scenario: Unshared category stops syncing safely
- **WHEN** a completed pull returns `memberships` without a previously synced category `C`
- **THEN** `C` is removed from `synced_category_memberships`, `synced_records` and `pending_changes` entries for `C` and its sections/tasks are cleared, `C`'s local rows are deleted without local tombstones, and reminder alarms for `C`'s tasks are cancelled post-commit

#### Scenario: Owner unsharing preserves owner local copy
- **WHEN** the `OWNER` calls `unshareCategory(C)` via `CategorySharingRepository`
- **THEN** `C` is removed from `synced_category_memberships` and its `synced_records` entries are cleared, while `C`, its sections, and its tasks remain intact locally

## ADDED Requirements

### Requirement: Preserve non-owner local category rank on pull
When applying a pulled `CATEGORY` upsert for an existing local category whose membership role is not `OWNER` (`EDITOR` or `VIEWER`), the sync engine SHALL preserve the local category's `rank` rather than overwriting it with the server's `rank`.

#### Scenario: Editor reorders shared category chip locally and pulls owner metadata update
- **WHEN** an `EDITOR` has local `rank = "a5"` for shared category `C` and pulls an update from the `OWNER` with `name = "Groceries v2"` and `rank = "a0"`
- **THEN** the local category's `name` updates to `"Groceries v2"` while its `rank` stays `"a5"`
