# Conflict-Resolution Model

How Tempo resolves concurrent edits, reordering, deletions, and recurring-task spawns across
synced devices and shared lists. Decided in #29; pairs with
[`sync-boundary.md`](sync-boundary.md) (#278) as a prerequisite for the sync API contract (#31 /
#275) and the Android sync engine (#294).

**Scope principle:** specify for the whole data model, implement for the current milestone.
Milestone 2.0 implements these rules for shared `categories`, `task_sections`, `tasks`, and
`tombstones`. Milestone 3.0 (#309, #310) implements the rules specified here for `habits`,
`habit_chains`, `habit_chain_members`, `focus_sessions`, `task_attachments`, and user-scoped
settings without re-specifying the sync contract.

---

## 1. Core Stance

1. **Deterministic silent auto-merge:** Conflicts never interrupt the user with a modal dialog and
   never create duplicate "conflict copy" tasks. Given the same inputs, the server produces one
   canonical state that every client converges to on pull.
2. **Server-authoritative 3-way field-level merge:** The server owns the canonical `version`
   (monotonic revision) of every synced record. Clients push sparse field patches computed against
   their last-synced snapshot alongside `baseVersion`, so concurrent edits to *different* fields of
   the same record merge without data loss.
3. **Clamped LWW fallback on same-field clashes:** When two devices concurrently modify the *same*
   field (or atomic field group) from a stale `baseVersion`, the server resolves the field using
   clamped client `updatedAt` with a deterministic tie-breaker.
4. **Delete wins for entities:** Once an entity deletion is committed on the server, its tombstone
   dominates concurrent stale edits to that `uid`.
5. **Local-first by default:** None of this machinery touches unshared local data in 2.0 (see
   [`sync-boundary.md`](sync-boundary.md)). Local-only users never run a merge.

---

## 2. Concurrency Primitive & Field-Level Merge

### How a push carries intent

Tempo's local database tracks dirty records in `pending_changes(seq, uid, entityType, operation,
changedAt)` (#546) at **row granularity** rather than per-field. To achieve field-level merging
without complicating Room triggers:

- The client sync engine maintains a `synced_records` table keyed by `(uid, entityType)` storing
  `serverVersion` and `lastSyncedSnapshotJson` (the exact state last acknowledged from or pushed to
  the server). This same table serves tombstone provenance in
  [`sync-boundary.md`](sync-boundary.md#tombstone-provenance).
- When pushing an `upsert` for a previously synced record, the client diffs the current Room row
  against `lastSyncedSnapshotJson` and sends **only the changed fields** (a sparse patch) together
  with `baseVersion = serverVersion` and the row's `updatedAt`.
- When pushing a newly created record (never previously synced), the client sends the full record
  with `baseVersion = 0`.
- Every push batch carries a client-generated **idempotency key** reused across retries (#294) so a
  retried push whose first attempt succeeded on the server never self-conflicts.

### How the server merges

For every live synced row, the server stores:
- the current row state and monotonic row `version` (starts at `1` on create, increments on every
  committed mutation), and
- per-field (or per-atomic-group) metadata: `{ version, effectiveUpdatedAt, actorId }`.

When a push arrives for `(uid, entityType)` with `baseVersion`, sparse `patch`, and
`clientUpdatedAt`:

1. **Tombstone check:** If `(uid, entityType)` is already tombstoned on the server, **delete wins**
   (see [Section 4](#4-edit-vs-delete-tombstones--cascades)). The patch is discarded and the
   tombstone is returned to the client.
2. **Create vs. existing:** If the row does not exist and is not tombstoned, insert it as
   `version = 1` with all fields stamped at `version = 1`. (If a create arrives with `baseVersion =
   0` for a `uid` that already exists — e.g., a deterministic recurring-task spawn from Section 6 —
   treat it as a concurrent merge against `baseVersion = 0`.)
3. **Fast path (`baseVersion == current.version`):** No concurrent edit occurred. Apply all
   patched fields, increment `current.version`, and update field metadata for the patched fields.
4. **3-way merge (`baseVersion < current.version`):** For each field (or atomic group) `f` present
   in `patch`:
   - If `current.fieldMeta[f].version <= baseVersion`, nobody else touched `f` since the client
     last synced → **accept the client's value** for `f`.
   - If `current.fieldMeta[f].version > baseVersion`, another edit modified `f` concurrently →
     resolve via [Section 3](#3-clock-authority--same-field-tie-breaking).
5. **Response:** The server returns the resulting canonical row (including the new `version`) so
   the client updates both Room and `synced_records` atomically in one transaction.

### Atomic field groups

Fields that are semantically coupled **must** be diffed, patched, and merged as a single unit so a
3-way merge can never synthesize an invalid combination:

| Entity | Atomic group | Fields | Why coupled |
|:---|:---|:---|:---|
| `tasks` | Completion | `isCompleted`, `completedAt` | A task cannot become `isCompleted = true` with `completedAt = null` (or vice versa) from split edits. |
| `tasks` | Recurrence | `periodicity`, `periodicityInterval`, `repeatDays`, `monthDayOption`, `periodicityEndDate` | Merging `periodicity = WEEKLY` from one device with `monthDayOption = LAST_DAY` from another produces an invalid recurrence rule. |
| `tasks` | Placement | `categoryUid`, `sectionUid` | `sectionUid` is only valid inside its owning `categoryUid`. Changing `categoryUid` without a matching target section clears `sectionUid` to `null`. |
| `settings` (3.0) | Completed-task retention | `enabled`, `retentionDays` | Turning auto-cleanup on and choosing the retention window must not split across two devices. |

All other scalar fields (`title`, `description`, `priority`, `reminderDate`, `rank`, `name`,
`color`, `icon`, `sectionsEnabled`, etc.) merge independently per field.

---

## 3. Clock Authority & Same-Field Tie-Breaking

Tempo's local triggers stamp `updatedAt` using SQLite's local UTC wall clock
(`EntityIdentitySchema.NOW_MILLIS`). Device clocks can drift, especially into the future.

To preserve user intent when an offline device reconnects while defending against skewed clocks:

1. **Server clock clamp:** On receipt, the server computes:
   ```text
   effectiveUpdatedAt = min(clientUpdatedAt, serverNow + SKEW_TOLERANCE)
   ```
   with `SKEW_TOLERANCE = 5 minutes` (300,000 ms). A device whose clock is stuck years in the
   future cannot permanently win every conflict; a device whose clock is slightly ahead within
   normal NTP drift keeps its timestamp.
2. **Winner rule for a same-field conflict:** Compare `(effectiveUpdatedAt, actorId)`
   lexicographically (descending):
   - Higher `effectiveUpdatedAt` wins.
   - On an exact millisecond tie, higher canonical `actorId` (the server-authenticated user/device
     identifier) wins deterministically.
   - If the incoming value loses, the server keeps the existing field value (still advancing the
     row's `version` if any *other* field in the same patch won) and returns the merged canonical
     row so the client reconciles immediately.

---

## 4. Edit vs. Delete (Tombstones & Cascades)

Deletions are recorded in `tombstones(uid, entityType, deletedAt)` (#281) and retained for **180
days** on both device and server ([`sync-boundary.md`](sync-boundary.md#are-tombstones-synced-and-for-how-long)).

### Same-record edit vs. delete

- **Delete wins:** Once a tombstone for `(uid, entityType)` is committed on the server, any
  concurrent or later `upsert` for that `uid` is discarded. The server returns the tombstone so the
  editing client deletes its local copy on apply.
- **Local Undo before sync:** If a user deletes an item and taps Undo before a sync runs, Room
  re-inserts the row under its original `uid`, clears the local tombstone via trigger, and
  `pending_changes` coalesces the row back to `upsert`. The server never saw a delete, so normal
  merge applies.
- **Undo after a delete has synced:** Because committed tombstones are permanent (for the lifetime
  of that `uid`), undoing a delete that has *already* synced must insert the restored item with a
  **fresh `uid`** rather than attempting to resurrect the tombstoned `uid`.

### Dangling references & cascade clashes

When one member deletes a container while another member concurrently creates or edits a child:

| Concurrent clash | Resolution |
|:---|:---|
| **Section deleted** vs. **task created/moved into that section** | Section stays deleted (delete-wins). The task **survives** with `sectionUid = null` (lands unsectioned in its category), matching [`BACKUP_FORMAT.md`](../BACKUP_FORMAT.md#task). |
| **Parent task deleted** vs. **subtask created/edited under it** | Parent delete cascades: subtasks have no standalone existence outside their parent, so the server rejects/tombstones the orphaned subtask and returns the tombstones to the client. |
| **Category deleted** vs. **task or section created/edited in it** | Category delete wins on the server; child upserts against a tombstoned category are rejected/discarded so the deleted shared list does not leak orphans. |
| **Category unshared / membership revoked** vs. **offline edits by former member** | Server rejects the push with a permanent authorization/scope error code (#287); the client stops retrying that push and applies Phase 5's unshare/leave handling. |
| **Task moved from a shared category to a local unshared category** | The task (and its subtask tree) leaves the shared scope. On push, the client emits a **delete** for those `uid`s in the shared list so other members stop seeing tasks that are now private. If moved back to a shared category later, they sync as new upserts (with fresh `uid`s if the old `uid`s were already tombstoned on the server). |
| **Task moved between two shared categories** | Server validates membership in both source and destination categories; if valid, the task's `categoryUid` updates (and `sectionUid` clears unless set to a valid section in the destination). If the actor lost access to either category, the move is rejected with a permanent error code. |

### Beyond the 180-day tombstone window

Per [`sync-boundary.md`](sync-boundary.md#beyond-the-purge-window), the server **must refuse**
incremental pushes and pulls from a client whose last sync cursor predates the 180-day tombstone
purge watermark, forcing a **full resync**. During a full resync, server state wins for shared
rows (shared rows absent from the server are dropped locally rather than re-uploaded) so a long-
offline device can never resurrect deleted data.

---

## 5. Concurrent Reordering (`rank` / Fractional Indexing)

Currently, `categories`, `task_sections`, `tasks`, and `habit_chain_members` order rows with a
plain `sortOrder: Int`. Plain integers conflict badly under sync because moving a single item
rewrites `sortOrder` across every sibling, turning a one-item drag into an N-row push that
scrambles concurrent reorders.

### Chosen strategy: fractional indexing

Replace integer `sortOrder` for synced ordering with a **lexicographical fractional index string**
(`rank: String`, ASCII printable base-62 or base-94 key, e.g. `"a0"`, `"a0V"`, `"a1"`):

- **Single-row mutation on drag:** Moving an item between neighbors `prev.rank` and `next.rank`
  computes a midpoint string `mid` (`prev.rank < mid < next.rank`) and updates **only that one
  row**. Sibling rows are untouched and generate zero journal entries.
- **Concurrent moves of different items:** Merge cleanly with zero conflict, because each edit
  touches a different row.
- **Concurrent moves of the same item:** Standard same-field LWW on `rank` (Section 3).
- **Concurrent inserts into the same gap (exact `rank` collision):** Both items survive. Every
  ordered query breaks exact `rank` ties deterministically with **`uid ASC`**, so all devices
  render the identical order without needing a follow-up write.
- **Key-length guard:** If repeated insertions into the exact same gap ever push a key past a
  generous threshold (e.g. 64 characters), a single client may rebalance the affected sibling group's
  ranks; because collisions only happen on rapid adversarial inserts into one slot, normal usage
  never triggers rebalancing.

---

## 6. Recurring Task Concurrent Completion

In `ToggleTaskCompletionUseCase`, completing a periodic parent task `T` archives `T`
(`isCompleted = true`, strips recurrence fields), inserts a brand-new next-occurrence task `T_next`
(and clones `T`'s subtasks under `T_next`), and sets `T.nextInstanceId = T_next.id`.

If two members complete `T` while offline, generating random UUIDv4s for `T_next` would spawn two
independent next-occurrence tasks and permanently fork the recurring series.

### Chosen strategy: deterministic UUIDv5 spawns

- **Deterministic next-occurrence `uid`:** When completing a periodic task with `uid = sourceUid`
  and `spawnEpoch = e` (an integer starting at `0` on every task), compute:
  ```text
  nextInstanceUid = UUIDv5(TEMPO_RECURRENCE_NAMESPACE, "$sourceUid:next:$e")
  ```
- **Deterministic cloned subtask `uid`s:** For each subtask `S` cloned under `T_next`, compute:
  ```text
  clonedSubtaskUid = UUIDv5(TEMPO_RECURRENCE_NAMESPACE, "$nextInstanceUid:subtask:${S.uid}")
  ```
- **What happens on concurrent offline completion:**
  1. Both Device A and Device B archive `T`, derive the **exact same `nextInstanceUid`** and the
     **exact same cloned subtask `uid`s**, and link `T.nextInstanceUid = nextInstanceUid`.
  2. When Device A pushes first, the server commits the archived `T`, `T_next`, and its cloned
     subtasks at `version = 1`.
  3. When Device B pushes second, `T`, `T_next`, and the cloned subtasks match by `uid` and merge
     via Sections 2–3 instead of creating duplicates. Even if Device A and Device B were in
     different timezones and computed slightly different `reminderDate`s for `T_next`, the
     same-field LWW rule resolves `reminderDate` to one value on the single `T_next` row.
- **Uncheck / rollback edge case (`detachPeriodicCompletion`):**
  - If a user completes `T` and unchecks it *before syncing*, `T_next` is deleted locally and never
    reached the server; re-completing `T` with `spawnEpoch = 0` is safe.
  - If `T_next` has **already synced** to the server and a user unchecks `T` (deleting `T_next`,
    which creates a server tombstone for `UUIDv5(sourceUid, next, 0)`), `detachPeriodicCompletion`
    increments `T.spawnEpoch` (`0 -> 1`). If `T` is later completed again, the new spawn derives
    `UUIDv5(sourceUid, next, 1)` and never collides with the committed tombstone for epoch `0`.

---

## 7. Per-Entity Rules Matrix (2.0 and 3.0)

### Implemented in Milestone 2.0 (shared categories only)

| Entity | Identity key | Merge rule | Delete rule | Ordering / Special rules |
|:---|:---|:---|:---|:---|
| `categories` | `uid` (UUIDv4) | 3-way field merge + clamped LWW | Delete wins | Fractional `rank`. Seeded Inbox (`00000000-0000-4000-8000-000000000001`) is **never** syncable or shareable — API must reject it. `isDefault` is never synced as shared state. |
| `task_sections` | `uid` (UUIDv4) | 3-way field merge + clamped LWW | Delete wins | Fractional `rank` scoped to `categoryUid`. Deleting a section sets affected tasks' `sectionUid = null` (tasks survive). |
| `tasks` | `uid` (UUIDv4) | 3-way field merge + clamped LWW; atomic groups for Completion, Recurrence, and Placement | Delete wins (parent delete cascades to subtasks) | Fractional `rank` scoped to `(categoryUid, sectionUid)` for top-level tasks and `parentTaskUid` for subtasks. Deterministic UUIDv5 for recurring spawns & cloned subtasks (Section 6). `nextInstanceUid` references by `uid`; dangling `nextInstanceUid` is nulled on apply (not fatal). |
| `tombstones` | `(uid, entityType)` | Immutable once committed (`deletedAt` preserved) | Purged after 180 days | Only pushed for `uid`s known to the server ([`sync-boundary.md`](sync-boundary.md#tombstone-provenance)). |

### Specified now, implemented in Milestone 3.0 (full account sync)

| Entity | Identity key | Merge rule | Delete rule | Ordering / Special rules |
|:---|:---|:---|:---|:---|
| `habits` (metadata) | `uid` (UUIDv4) | 3-way field merge + clamped LWW (`title`, `description`, `icon`, `colorKey`, `reminderDate`, `habitType`, `repeatDays`) | Delete wins (cascades to completion rows & chain memberships) | `isCompleted` is derived from today's completion record and does not sync as an independent conflicting field once #309 lands. |
| `habit_chains` (metadata) | `uid` (UUIDv4) | 3-way field merge + clamped LWW (`title`, `description`, `colorKey`, `icon`, `periodicReminder`, `repeatDays`) | Delete wins (cascades to chain completion rows & member links) | — |
| Habit & chain completions (`completionHistory`, #309) | `(ownerUid, ownerType, localDate)` | **Per-date LWW register:** each key holds `{ state: COMPLETED \| REMOVED, updatedAt }`. Different dates union independently; same-date check vs. uncheck resolves by clamped `updatedAt` (Section 3). | **Not delete-wins:** unchecking sets `state = REMOVED` so re-checking the same date later is always allowed. `REMOVED` markers are compacted/purged after the 180-day window (same cursor-expiry rule applies). | Replaces opaque CSV `completionHistory: String` in #309. Chain completion rows follow the exact same per-date register rule (or may be recomputed when member completions merge). |
| `habit_chain_members` | `(chainUid, habitUid)` | **Per-member LWW register:** `{ state: PRESENT \| REMOVED, rank, updatedAt }`. Adding Habit X on Device A and Habit Y on Device B merges without clobbering; re-adding a removed habit works via `state = PRESENT`. | `REMOVED` markers purge after 180 days; deleting either the chain or the habit cascades removal. | Fractional `rank` orders habits inside the chain, tie-broken by `habitUid ASC`. |
| `focus_sessions` | `uid` (UUIDv4) | 3-way field merge + clamped LWW on `title`, `focusMinutes`, `breakMinutes`, `rounds`; **monotonic `max(lastUsedAt)`** | Delete wins | Each device enforces the "5 most recently used" display/retention cap by `lastUsedAt DESC, uid ASC`; eviction of the 6th-oldest session is local retention trimming or explicit deletion per #310's sync rules. |
| `task_attachments` | `uid` (UUIDv4) | Immutable binary blob once uploaded (keyed by `uid` / content hash); metadata (`displayName`) uses 3-way LWW | Delete wins; parent task delete cascades | Deferred to 3.0 per [`sync-boundary.md`](sync-boundary.md). |
| User-scoped settings (`SharedPreferences`) | Setting key (`theme_mode`, `app_language`, `completed_task_retention`, `vacation_mode_periods`) | Scalar settings (`theme_mode`, `app_language`) and the atomic `completed_task_retention` pair `(enabled, retentionDays)` use per-setting clamped LWW. `vacation_mode_periods` uses keyed period records `(periodUid -> { start, end? })` with delete-wins + overlap normalization on read/apply (matching [`BACKUP_FORMAT.md`](../BACKUP_FORMAT.md#settings)). | Delete wins for individual vacation periods; scalar settings are never deleted (only updated). | Device-scoped settings never sync ([`sync-boundary.md`](sync-boundary.md#preferences-sharedpreferences)). |

---

## 8. Data-Model & Contract Prerequisites

Implementing this model imposes concrete requirements on upcoming issues:

### Before 2.0 sync ships (#31, #275, #294)

1. **Fractional `rank` column (client + server):** Add `rank: String` (backfilled from `sortOrder`)
   to `categories`, `task_sections`, and `tasks` (and replace `sortOrder` updates during drag/drop
   with midpoint rank computation) so reordering mutates one row instead of all siblings.
2. **Deterministic recurring spawns (client):** Add `spawnEpoch: Int = 0` to `tasks` and update
   `ToggleTaskCompletionUseCase` to derive `nextInstance` and cloned-subtask `uid`s via UUIDv5
   (incrementing `spawnEpoch` when `detachPeriodicCompletion` deletes an already-synced next
   instance).
3. **Post-sync Undo safety (client):** Ensure Undo of a deletion checks whether the tombstone has
   already been synced; if synced, re-insert with a fresh `uid` instead of reusing the tombstoned
   `uid`.
4. **Client `synced_records` table (#294):** Store `(uid, entityType, serverVersion,
   lastSyncedSnapshotJson)` locally in Room. Powers both tombstone provenance
   ([`sync-boundary.md`](sync-boundary.md)) and sparse field-diff generation on push.
5. **Server merge state (#31, backend sync):** Store monotonic `version` per row, per-field/group
   `{ version, effectiveUpdatedAt, actorId }` metadata (e.g. JSONB), 180-day tombstones, server
   clock clamping (`+5 min`), and idempotency-key deduplication for push batches.
6. **Stale-cursor enforcement (#31):** Server rejects incremental sync cursors older than the
   180-day tombstone watermark with a dedicated permanent error code (#287) triggering client full
   resync.

### Before 3.0 full sync ships (#309, #310)

7. **Per-date completion tables (#309):** Replace `HabitEntity.completionHistory` and
   `HabitChainEntity.completionHistory` CSV strings with per-date rows keyed by
   `(ownerUid, ownerType, localDate)` carrying `{ state: COMPLETED | REMOVED, updatedAt }`.
8. **Sync-safe chain memberships & settings (#310):** Key `habit_chain_members` by
   `(chainUid, habitUid)` with `{ state, rank, updatedAt }`, give `vacation_mode_prefs` periods
   stable `uid`s, and stamp user-scoped settings with `updatedAt`.

---

## 9. Changing This Document

Any change to merge semantics, atomic field groups, tombstone retention, or entity conflict rules
must update this document in the same PR. Reviews of the sync API contract (#31), backend sync
handlers, and client sync engine (#294) check against this document and
[`sync-boundary.md`](sync-boundary.md).
