# Proposal: Category Ownership and Membership Model (#298)

Originating GitHub issue: **#298** (part of epic **#9** — *Shared lists*).
Design reference: [`docs/design/shared-lists.md`](../../../docs/design/shared-lists.md).

## Why

The sync engine (#294, #296) and OpenAPI contract (#31, #297) define categories as the collaboration boundary, with `OWNER`, `EDITOR`, and `VIEWER` roles, but no sharing endpoints or client-side membership management exist yet. Before invites (#299), the sharing UI (#300), or boundary-crossing task moves (#301) can land, both `:backend` and `:app` need authoritative ownership, membership role enforcement, account lifecycle hooks, and settled local behaviors when access changes or a shared category is deleted.

## What Changes

- **Backend (`:backend`):**
  - Add Flyway migration `V6__add_sharing_membership_functions.sql` with a single-owner partial unique index on `category_memberships` and narrow `SECURITY DEFINER` PostgreSQL helpers for ownership claiming, member listing/counting, role updates, removal, voluntary leave, unshare purging, account-deletion ownership transfer/purge/anonymization, and account-merge role reconciliation.
  - Add the `features/sharing/` slice implementing the 6 OpenAPI 3.1 endpoints:
    - `POST /v1/categories/{categoryUid}/share` (idempotent for owner, `403` if owned by another, `422 INBOX_NOT_SHAREABLE` for seeded Inbox)
    - `DELETE /v1/categories/{categoryUid}/share` (owner-only unshare with full server purge)
    - `GET /v1/categories/{categoryUid}/members` (any current member; zero-PII DTOs)
    - `PATCH /v1/categories/{categoryUid}/members/{accountId}` (owner-only, `EDITOR`/`VIEWER`)
    - `DELETE /v1/categories/{categoryUid}/members/{accountId}` (owner-only, cannot remove owner)
    - `POST /v1/categories/{categoryUid}/leave` (non-owner only; owner receives `409`)
  - Register `AccountDeletionParticipant`, `AccountMergeParticipant`, and `AccountExportContributor` implementations for shared categories in `AppDependencies`.
- **Android client (`:app`):**
  - **Access-loss cleanup (MODIFIED behavior):** When a completed pull or full resync removes a previously synced `categoryUid` from `memberships`, delete the local category, its sections, and its tasks (cancelling local reminders/notifications, falling back `isDefault` to Inbox) without emitting local tombstones or `pending_changes`.
  - **Non-owner local category rank preservation:** Preserve an existing non-owner category's local `rank` when applying pulled category upserts.
  - Add `features/sharing/` (`domain/` + `data/`) with `CategoryRole`, `ShareableRole`, `CategorySharingRepository`, `SharingApiClient`, OpenAPI wire DTOs, and domain use cases (including structural Inbox rejection).
  - Exclude shared categories from periodic `completed_task_retention` auto-cleanup (`TaskDao.getCompletedTopLevelTaskIdsAtOrBefore`).
  - Keep local reminders active for all members, omitting the *"Mark as completed"* notification action for `VIEWER` and guarding `MarkAsCompletedReceiver` by role.
  - Guard category/task/section write use cases and `SetDefaultCategoryUseCase` against disallowed shared roles (`VIEWER` cannot write or set default; non-`OWNER` cannot edit or delete category).
  - Update Tasks UI role awareness: populate `categoryRoles` in `TasksContract.UiState`, hide disallowed actions in `CategoryChipRow`, disable write affordances when selected role is `VIEWER`, show a reinforced destructive confirmation dialog for deleting a shared category with **no Undo Snackbar**, and close open task/category sheets cleanly if a pull deletes the entity.
- **Explicit non-goals:**
  - Invite creation, listing, revocation, preview, redemption, HTML fallback, and deep links (`#299`).
  - Full category sharing & member management sheet, join flow, local member nicknames, and shared chip indicator badge (`#300`).
  - Boundary-crossing task moves, move-out confirmation dialog, `nextInstanceId` severing, and re-entry `uid` regeneration (`#301`).
  - Changes to `api/openapi.yaml` or `docs/design/privacy-and-data-protection.md` (existing contract and zero-PII posture are preserved).

## Capabilities

### New Capabilities
- `category-sharing-ownership`: Category ownership, membership roles (`OWNER`, `EDITOR`, `VIEWER`), sharing lifecycle endpoints, server-side RLS authorization, account lifecycle integration (deletion, merge, export), Inbox unshareability, client role guards, retention exclusion, viewer reminder protection, and owner shared-category deletion behavior.

### Modified Capabilities
- `android-sync-engine`: Updates membership-loss handling so losing access deletes the local shared category, sections, and tasks (and cancels local reminders) rather than leaving stale local rows, and preserves non-owner local category `rank` on pull.

## Impact

- `:backend`: `V6__add_sharing_membership_functions.sql`, new `features/sharing/` slice, `AppDependencies.kt`, `core/http/Plugins.kt`, unit/contract/Testcontainers tests.
- `:app`: `features/sharing/` (new), `core/di/RepositoryModule.kt`, `core/data/local/dao/TaskDao.kt`, `features/sync/data/engine/{SyncLocalApplier,SyncRecordApplier}.kt`, `infrastructure/notifications/TaskReminderNotifier.kt`, `infrastructure/reminders/receivers/{TaskReminderReceiver,MissedReminderCatchUpReceiver,MarkAsCompletedReceiver}.kt`, task/category/section domain use cases, `TasksContract`/`TasksViewModel`/`CategoryChipRow`/`DeleteCategoryConfirmDialog`/`TasksContent`, `values/strings.xml`, `values-es/strings.xml`, and unit/contract tests.
- Zero Room schema changes (`SyncedCategoryMembershipEntity` already exists).
- Zero OpenAPI schema changes.
