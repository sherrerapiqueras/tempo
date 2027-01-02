# category-sharing-ownership Specification

## Purpose

Defines single-owner shared category ownership, zero-PII membership management (listing, role updates, removal, voluntary leave), account lifecycle integration (deletion transfer/purge, merge role reconciliation, backup-format export), and Android client-side role, reminder, retention, and deletion guards (`#298`).

## Requirements

### Requirement: Single-owner category sharing and Inbox protection
The backend SHALL allow an authenticated account with an active registered device to enable sharing on a non-Inbox category (`POST /v1/categories/{categoryUid}/share`), becoming its sole `OWNER`, and SHALL allow the `OWNER` to stop sharing (`DELETE /v1/categories/{categoryUid}/share`). The seeded default Inbox (`00000000-0000-4000-8000-000000000001`) MUST be structurally unshareable on both server and client.

#### Scenario: Owner shares a new category and retries idempotently
- **WHEN** account A calls `POST /v1/categories/{uid}/share` for a non-Inbox category and repeats the request
- **THEN** both calls return `200 OK` with `role = OWNER`, `version >= 1`, `memberCount = 1`, and `Cache-Control: no-store`, and only one `OWNER` membership row exists

#### Scenario: Another account attempts to claim an already-shared category
- **WHEN** account B calls `POST /v1/categories/{uid}/share` for a category owned by account A
- **THEN** the backend returns `403 Forbidden` with `code = "FORBIDDEN"`

#### Scenario: Sharing the default Inbox is rejected on both sides
- **WHEN** a client calls `POST /v1/categories/00000000-0000-4000-8000-000000000001/share` or invokes `ShareCategoryUseCase` with the default Inbox
- **THEN** the server returns `422 Unprocessable Entity` with `code = "INBOX_NOT_SHAREABLE"` and the client rejects locally without making a network request

#### Scenario: Owner unshares a category and purges server rows
- **WHEN** the `OWNER` calls `DELETE /v1/categories/{uid}/share`
- **THEN** the server returns `204 No Content`, purges all `category_invites`, `sync_tasks`, `sync_task_sections`, `sync_tombstones`, `sync_scope_removals`, `sync_categories`, and `category_memberships` for that category, and the owner keeps their local copy on Android with synced metadata cleared

### Requirement: Membership listing, role updates, removal, and voluntary leave
The backend SHALL expose zero-PII membership operations for listing members (`GET /members`, any member), updating a non-owner role (`PATCH /members/{accountId}`, owner-only), removing a non-owner member (`DELETE /members/{accountId}`, owner-only), and leaving voluntarily (`POST /leave`, non-owner only).

#### Scenario: Non-member cannot read or mutate a shared category
- **WHEN** a non-member calls `GET /members`, `PATCH /members/{id}`, `DELETE /members/{id}`, `DELETE /share`, `POST /leave`, `GET /v1/sync/pull`, or `POST /v1/sync/push` for a shared category owned by account A
- **THEN** zero shared data is leaked and the request is denied (`404` on member/leave/unshare, `403` on owner-only/push mutations, empty pull results)

#### Scenario: Owner changes member role and removes member
- **WHEN** the `OWNER` changes member B from `EDITOR` to `VIEWER` and then deletes member B
- **THEN** `PATCH` returns `200 OK` with `role = VIEWER` (blocking subsequent writes from B via `403`), and `DELETE` returns `204 No Content` immediately revoking B's read and write access

#### Scenario: Invalid owner-targeted actions are rejected
- **WHEN** the `OWNER` attempts to leave (`POST /leave`), remove themselves (`DELETE /members/{ownerId}`), or change their own role (`PATCH /members/{ownerId}`)
- **THEN** the backend returns `409 Conflict` for leave/remove and `403 Forbidden` for role change

### Requirement: Account lifecycle integration for shared categories
The backend SHALL integrate shared categories into account deletion (ownership transfer or sole-member purge, invite cleanup/revocation, plus `actorId` anonymization), account merge (keeping the highest-privilege role), and account export (`BACKUP_FORMAT.md` v2-compatible JSON snapshot).

#### Scenario: Deleting an owner with remaining members transfers ownership
- **WHEN** owner A deletes their account while members B (joined earlier) and C (joined later) remain in shared category `X` and an active invite created by A exists for `X`
- **THEN** B becomes `OWNER` of `X`, C remains a member, active invites created by A for `X` are marked revoked immediately, A's `actorId` references in `X`'s `field_meta` are anonymized, and `X` remains readable to B and C

#### Scenario: Deleting the sole member purges the shared category
- **WHEN** owner A deletes their account and has no other members in shared category `Y`
- **THEN** `Y` and all its `category_invites`, synced rows, tombstones, scope removals, and memberships are hard-deleted inside the deletion transaction

#### Scenario: Merging accounts keeps highest-privilege role
- **WHEN** account A (`EDITOR` on `X`) merges into account B (`VIEWER` on `X`)
- **THEN** account B becomes `EDITOR` on `X` with refreshed join cursor metadata and zero duplicate membership rows

### Requirement: Client-side role enforcement and lifecycle guards
On Android, the client SHALL mirror shared-category role rules as UX convenience, exclude shared categories from automatic completed-task retention cleanup, omit the completion notification action for `VIEWER`, require reinforced owner deletion without Undo, and dismiss sheets whose entity was remotely deleted.

#### Scenario: Retention auto-cleanup skips shared categories
- **WHEN** `DeleteExpiredCompletedTasksUseCase` runs with expired completed tasks in both a private category and a shared category
- **THEN** the private category's expired completed task is deleted and the shared category's expired completed task remains untouched

#### Scenario: Viewer reminder notification hides completion action
- **WHEN** a reminder fires for a task in a shared category where the user's role is `VIEWER`
- **THEN** the posted notification omits the *"Mark as completed"* action, and a direct broadcast to `MarkAsCompletedReceiver` does not complete the task

#### Scenario: Owner deletes a shared category without Undo
- **WHEN** the `OWNER` confirms deletion in the reinforced shared-category confirmation dialog
- **THEN** the category and its tasks are deleted locally, reminders are cancelled, and the resulting Snackbar offers no Undo action

#### Scenario: Remote deletion closes open editor sheet
- **WHEN** a sync pull removes a task or category that is currently open in an editor sheet
- **THEN** the sheet closes automatically and displays an informational Snackbar
