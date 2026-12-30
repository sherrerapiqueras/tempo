# Shared Lists Design Decisions (Epic #9)

This document records the product and technical decisions agreed for milestone 2.0 **Shared Lists**
(epic `#9`) and its four child issues (`#298`, `#299`, `#300`, `#301`). It complements
[`sync-boundary.md`](sync-boundary.md), [`conflict-resolution.md`](conflict-resolution.md), and
[`privacy-and-data-protection.md`](privacy-and-data-protection.md).

## 1. Rollout Sequence & Feature Flag

- **Feature flag:** Reuses `FeatureFlag.CLOUD_ACCOUNT` (debug on, release off until 2.0 cloud
  collaboration ships). No separate `SHARED_LISTS` flag is introduced.
- **Sequential delivery (one OpenSpec change per sub-issue):**
  1. **`#298`** — `feat-298-category-ownership-membership`: ownership, roles, `/share`, `/members`,
     `/leave`, server RLS/authorization, account lifecycle hooks, access-loss cleanup, owner delete
     semantics, retention exclusion, and viewer reminder/UI guards.
  2. **`#299`** — `feat-299-invite-links-expiry-revocation`: invite creation/listing/revocation,
     preview/redeem endpoints, `GET /invite` HTML fallback, `GET /.well-known/assetlinks.json`, and
     Android deep-link handling.
  3. **`#300`** — `feat-300-share-category-members-ui`: sharing & members management sheet, join
     flow with anonymous account auto-provisioning, local member nicknames, shared chip indicator,
     read-only viewer UX, and localization.
  4. **`#301`** — `feat-301-move-tasks-shared-boundary`: boundary-crossing task moves (move-out
     confirmation, move-in inline notice, subtask tree unit moves, `nextInstanceId` severing, and
     fresh `uid` regeneration on re-entry after a synced tombstone).

## 2. Settled Design Decisions

| # | Area | Issue | Decision |
|:--|:---|:---|:---|
| 1 | Access loss | `#298` | When a member (`EDITOR` or `VIEWER`) loses access — removed by owner, owner unshares, or member leaves voluntarily — their device **deletes the local category, its sections, and its tasks** (cancelling local reminders/notifications and falling back `isDefault` to Inbox). The **owner** keeps their local copy on unshare. |
| 2 | Owner deletes shared category | `#298` | Allowed directly via a **reinforced destructive confirmation dialog** warning that the list is deleted for all members and suggesting *Unshare* to keep it private. **No Undo Snackbar** is offered for shared categories. |
| 3 | Completed-task retention auto-cleanup | `#298` | Shared categories are **excluded** from periodic `completed_task_retention` auto-cleanup. Cleanup inside shared lists is manual only (by `OWNER` or `EDITOR`). |
| 4 | Local reminders & viewer notifications | `#298` | Local reminders stay **active for all members**. For `VIEWER`, the *"Mark as completed"* notification action is omitted and `MarkAsCompletedReceiver` rejects completion as defense in depth. |
| 5 | Move-out from shared category | `#301` | Both `OWNER` and `EDITOR` may move a task out of a shared category, guarded by a **confirmation dialog** warning that the task and its subtasks will disappear for other members. |
| 6 | Recurrence chain (`nextInstanceId`) across boundary | `#301` | Move only the selected task and its subtask tree. **Sever (`null`)** any `nextInstanceId` link crossing the shared/unshared boundary so private history never leaks into a shared list (and vice versa). Re-entering a shared category after a synced tombstone assigns a fresh `uid`. |
| 7 | Move-in to shared category | `#301` | **No modal dialog.** Display the shared indicator in the category picker plus a brief inline notice before saving (*visible to list members*). |
| 8 | Invite links & deep linking | `#299` | HTTPS Android App Links with the bearer token in the **URL fragment** (`<INVITE_BASE_URL>/invite#<token>`), preventing the token from appearing in HTTP GET access logs or `Referer`. `:backend` serves a lightweight `GET /invite` HTML fallback and `GET /.well-known/assetlinks.json`. Fallback custom scheme: `tempo://invite#<token>`. |
| 9 | Invite defaults & onboarding | `#299` / `#300` | Default role `EDITOR`, default expiry `7 days` (presets: `24h`, `7d`, `30d`), default `maxUses = 1` (toggleable to unlimited until expiry). Both first-time Share and Join **auto-provision an anonymous cloud account** after presenting the EU / non-E2EE privacy notice and Privacy Policy link. |
| 10 | Member identity (zero-PII) | `#300` | Keep strict **zero-PII on the backend** (`api/openapi.yaml` and `privacy-and-data-protection.md` unchanged). Support **optional device-local member nicknames** keyed by `accountId` (defaulting to a short non-PII label + join date). |
| 11 | Sharing UI & `VIEWER` mode | `#300` | Entry points in the selected category chip's `DropdownMenu` (never on Inbox) and a summary card in `CategoryEditSheet` (Owner only). Compact shared icon (`12–14dp`) that does not grow chip footprint. `VIEWER` sees a discreet *"Read-only"* banner, a disabled task-creation FAB with an explanatory Snackbar on tap, and read-only task detail. |
| 12 | Local defaults & remote delete UX | `#298` | `VIEWER` cannot set a shared category as `isDefault` (`EDITOR` can). Non-owner local category `rank` in `CategoryChipRow` is preserved locally on pull (never overwritten by the owner's `rank`). If a sync pull deletes a task or category currently open in a sheet, close the sheet with an informational Snackbar. |

## 3. Role Permission Matrix (`#298`)

| Action | `OWNER` | `EDITOR` | `VIEWER` | Non-member |
|:---|:---:|:---:|:---:|:---:|
| Read category, sections, tasks | Yes | Yes | Yes | No (`404` / RLS) |
| List members (`GET /members`) | Yes | Yes | Yes | No (`404`) |
| Create / edit / delete / reorder tasks & sections | Yes | Yes | No (`403`) | No (`403` / RLS) |
| Move task out of shared category (`#301`) | Yes (confirm) | Yes (confirm) | No (`403`) | No |
| Mark category as local `isDefault` | Yes | Yes | No | N/A |
| Receive local reminders (with "Complete" action) | Yes (with action) | Yes (with action) | Yes (no action) | N/A |
| Edit category metadata (name, color, icon, sections toggle) | Yes | No (`403`) | No (`403`) | No (`403`) |
| Share / unshare category (`POST`/`DELETE /share`) | Yes | No (`403`) | No (`403`) | No (`403` if owned by other) |
| Change member roles / remove members / manage invites | Yes | No (`403`) | No (`403`) | No (`404`/`403`) |
| Delete shared category | Yes (reinforced, no Undo) | No (`403`) | No (`403`) | No (`403`) |
| Leave shared category (`POST /leave`) | No (`409`) | Yes | Yes | No (`404`) |

### The Inbox Invariant

The seeded default Inbox carries the well-known `uid` `00000000-0000-4000-8000-000000000001`. It is
structurally unshareable and unsyncable on both sides:
- Server: `POST /v1/categories/{inboxUid}/share` returns `422 INBOX_NOT_SHAREABLE`; SQL constraints
  and `SECURITY DEFINER` helpers reject it.
- Client: `ShareCategoryUseCase` rejects it and UI never offers sharing controls on Inbox.

## 4. Account Lifecycle Rules (`#298`)

- **Account deletion (`DELETE /v1/account`):**
  - Owned category with other members: ownership transfers atomically to the earliest-joined active
    member (`ORDER BY joined_at ASC, account_id ASC`); deleting account's `actorId` in `field_meta`
    JSONB is anonymized (`""`).
  - Owned category with no other members: category, sections, tasks, tombstones, scope removals,
    and membership row are hard-deleted immediately.
  - Categories where deleting account is `EDITOR`/`VIEWER`: contributed items remain intact,
    `actorId` in `field_meta` is anonymized (`""`), and membership row is removed.
- **Account merge (`POST /v1/account/link` with `confirmMerge = true`):**
  - Source account memberships are moved to the target account. When both accounts belong to the
    same category, the highest-privilege role wins (`OWNER > EDITOR > VIEWER`) and `joined_txid` /
    `joined_seq` are refreshed.
- **Account export (`GET /v1/account/export`):**
  - Includes authorized `sync_categories`, `sync_task_sections`, and `sync_tasks` mapped to
    `BACKUP_FORMAT.md` v2-compatible JSON inside the read-only snapshot transaction.

## 5. Privacy & Contract Preservation

Because member nicknames remain strictly device-local and invite tokens travel in the URL
`#fragment`, neither [`api/openapi.yaml`](../../api/openapi.yaml) nor
[`privacy-and-data-protection.md`](privacy-and-data-protection.md) require relaxation.
