## MODIFIED Requirements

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
