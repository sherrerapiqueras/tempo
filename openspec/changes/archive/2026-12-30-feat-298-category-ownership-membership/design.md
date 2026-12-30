# Design: Category Ownership & Membership Model (#298)

## Context

`V5__create_sync_tables.sql` already established `category_memberships`, `sync_categories`, `sync_task_sections`, `sync_tasks`, `sync_tombstones`, and `sync_scope_removals` with `ENABLE` + `FORCE ROW LEVEL SECURITY`. However, `category_memberships`'s RLS policy restricts every query to `account_id = public.app_current_account_id()`. Without narrow `SECURITY DEFINER` helpers, `tempo_app` cannot inspect whether another account already owns a category, list co-members, transfer ownership on account deletion, or reconcile roles during account merge.

On Android, `SyncedCategoryMembershipEntity` and `SyncLocalApplier` already exist, so zero Room schema changes are required.

## Decisions

### 1. Narrow `SECURITY DEFINER` PostgreSQL helpers (`V6`)
Following `V3__create_linked_identities.sql`, every cross-account operation in `V6__add_sharing_membership_functions.sql`:
- Runs with `SET search_path = pg_catalog, public, pg_temp` and schema-qualified references.
- Asserts `public.app_current_account_id() IS NOT NULL` (or equals `p_source_account_id` for merge), raising `42501` otherwise.
- Acquires `pg_advisory_xact_lock(hashtextextended(p_category_uid::text, 0))` for mutating operations on a category so concurrent claim/remove/unshare/transfer/merge calls serialize cleanly.
- Enforces `uq_category_memberships_single_owner` (partial unique index on `(category_uid) WHERE role = 'OWNER'`).
- Revokes `EXECUTE` from `PUBLIC` and grants it only to `tempo_app`.

### 2. Idempotency & invariants for `POST /v1/categories/{categoryUid}/share`
- Seeded Inbox (`00000000-0000-4000-8000-000000000001`) is rejected in Kotlin, SQL `CHECK`, and `claim_category_owner_if_unowned` (`422 INBOX_NOT_SHAREABLE`).
- `claim_category_owner_if_unowned` runs first in the transaction so the subsequent `INSERT` into `sync_categories` satisfies RLS policy `sync_categories_owner_insert`.
- Re-sharing by the existing `OWNER` returns `ALREADY_OWNER` and reads the existing `sync_categories` row + member count (`200 OK`, idempotent).
- If another account owns the category (or caller is a non-owner member), returns `403 FORBIDDEN`.
- If the category has a live `CATEGORY` tombstone, returns `409 CONFLICT`.

### 3. Transaction boundaries vs. Android side effects
- **Backend:** All sharing operations, device revocation checks (`DeviceRepository.findById`), account deletion cleanup/transfer/anonymization, and account merge reconciliation execute synchronously inside a single PostgreSQL account transaction.
- **Android:**
  - `SyncLocalApplier` deletes revoked categories/sections/tasks inside `sync_apply_guard` transaction and returns removed tasks in `SyncPostCommitEffects.deletedTasks`. `AndroidSyncSideEffectNotifier` cancels AlarmManager alarms and dismisses notifications strictly **after** commit.
  - `CategorySharingRepositoryImpl.shareCategory` commits membership + seeded category `synced_records` + queued `pending_changes` for live sections/tasks inside one Room transaction, then calls `SyncScheduler.requestOnDemandSync()` outside the transaction.
  - `CategorySharingRepositoryImpl.unshareCategory` clears membership and `synced_records` inside one Room transaction while leaving local rows untouched.
  - `CategorySharingRepositoryImpl.leaveCategory` deletes local rows inside `sync_apply_guard` (fallback `isDefault` to Inbox) and cancels reminders **after** commit.

### 4. Non-owner `rank` preservation on pull
In `SyncRecordApplier.applyCategoryUpserts`, look up the effective membership role (preferring the incoming `response.memberships` role when available on a final pull page, falling back to `metaDaos.membershipDao`). When `existing != null` and the role is `EDITOR` or `VIEWER`, keep `existing.rank`.

### 5. Client-side role guards & zero-signature-break compatibility
Keep `CategorySharingRepository` injected cleanly into category/task/section use cases. For `UpdateCategoryUseCase` and `DeleteCategoryUseCase`, add `Result.Forbidden` and `Result.Success.isShared`. For `SetDefaultCategoryUseCase` and task/section write use cases, block disallowed writes cleanly while keeping existing unit-test wiring simple and explicit.

### 6. Reinforced owner delete & remote-delete sheet dismissal
- `DeleteCategoryDialog` takes `isSharedCategory: Boolean = false` and renders a reinforced warning mentioning that all members lose the list and suggesting *Unshare* to keep it private.
- `TasksViewModel.deleteCategory` omits `storePendingDeletion` and the Snackbar Undo action when `result.isShared` is `true`.
- When observed `tasks` / `categories` no longer contain an open `editingTask` or `editingCategory` (e.g., deleted remotely on pull), close the sheet and display an informational Snackbar.

## Risks & Mitigations
- **RLS recursion or bypass:** Helpers do not modify RLS policies on `category_memberships`; every helper checks `app_current_account_id()` and caller membership before reading or mutating any row.
- **Unique owner violation during transfer/merge:** Both `cleanup_shared_categories_for_deleting_account` and `merge_category_memberships` delete the departing/source row **before** promoting/updating the surviving row to `OWNER`.
- **Testcontainers availability:** If Docker is unavailable locally, integration tests will be tagged/reported clearly and verified against CI.
