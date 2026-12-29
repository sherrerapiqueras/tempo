# Tempo Backup Format

Tempo exports all user data as a plain UTF-8 JSON document via **Settings → Backup → Export data**.
This document is the stable, versioned contract for that file. Backup/sync features (present
and future) must read and write this format.

> The suggested export filename is `tempo-backup-YYYYMMDD-HHMM.json`, kept distinct from
> cloud account portability exports (`tempo-cloud-account-export.json`, which carry an
> `"exportVersion"` field and are rejected by backup import). The user chooses where the file
> is stored via the system file picker.

## Pre-import validation

Before prompting the user to choose Merge or Replace, `BackupRepository.inspectBackup(content)`
validates the selected document strictly without touching the local database:

1. If the file decodes as a legacy encrypted envelope (`encryptionVersion = 1` with valid base64
   fields), it returns `BackupInspection.Encrypted` and prompts for the legacy passphrase.
2. Otherwise the root must be a JSON object and must **not** contain `"exportVersion"` (cloud
   account export marker).
3. `"schemaVersion"` must be a strict JSON integer (`>= 1` and `<= 2`; higher integers return
   `UnsupportedVersion`).
4. At least one recognized Tempo backup payload key (`categories`, `tasks`, `habits`,
   `habitChains`, `habitChainMembers`, `settings`, `dailyFocusActivity`, `taskSections`,
   `focusSessions`) must be present so unrelated JSON cannot wipe local data on Replace.
5. Full `BackupFileDto` decoding, enum/date parsing, duplicate-ID checks, and referential
   integrity checks must succeed before the import mode dialog is shown.

## Legacy encrypted `.tempo` compatibility

> **Note:** Scheduled Google Drive backups (`#306`) were retired in `#637`, and passphrase
> encryption for new manual exports was removed in favor of plain `.json` exports. Older
> encrypted `.tempo` files remain decryptable on import for backwards compatibility.

Legacy encrypted files are a JSON **envelope** distinct from the record schema below, marked by an
`encryptionVersion` field (**encryption version 1**):

| Field | Type | Description |
|:---|:---|:---|
| `encryptionVersion` | int | Encryption envelope format version. |
| `kdf` | string | Key derivation function, currently always `"PBKDF2WithHmacSHA256"`. |
| `iterations` | int | KDF iteration count, recorded per-file at export time (200,000). |
| `salt` | string | Base64-encoded random salt, unique per export. |
| `iv` | string | Base64-encoded AES-GCM initialization vector. |
| `ciphertext` | string | Base64-encoded AES-256-GCM ciphertext of the plaintext record JSON described below. |

Decrypting `ciphertext` with the passphrase-derived key yields the plaintext JSON document
described in [Envelope](#envelope) onward, which is then passed through the same strict validation
pipeline above. A wrong passphrase is detected via AES-GCM authentication failure, not garbled
output.

The encryption DTOs live in `BackupEncryptedEnvelopeDto` in `BackupFileDto.kt`, and the
KDF/cipher logic lives in `infrastructure/security/BackupEncryptionService.kt`.

## Envelope

| Field | Type | Description |
|:---|:---|:---|
| `schemaVersion` | int | Format version. This document describes **version 2**. Version 1 files still import (see [Version history](#version-history)). |
| `appVersion` | string | `versionName` of the app that produced the export (provenance only). |
| `exportedAt` | string | ISO-8601 local date-time of the export (provenance only). |
| `categories` | array | See [Category](#category). |
| `taskSections` | array | See [Task section](#task-section). Absent in files written before sections existed. |
| `tasks` | array | See [Task](#task). |
| `habits` | array | See [Habit](#habit). |
| `habitChains` | array | See [Habit chain](#habit-chain). |
| `habitChainMembers` | array | See [Chain member](#chain-member). |
| `settings` | object? | See [Settings](#settings). Optional; absent in files written before it existed. |
| `focusSessions` | array | See [Focus session](#focus-session). Absent in files written before sessions existed. |

All collections default to empty. Original database ids are included on every record; they are
required for referential integrity inside the file and are preserved verbatim by Replace
imports (Merge imports assign fresh ids and remap references).

### Identity fields (version 2)

Every category, task section, task, habit, habit chain and focus session also carries:

| Field | Type | Description |
|:---|:---|:---|
| `uid` | string? | The record's stable identity: a lowercase canonical UUID, the same on every device (#30). The seeded Inbox's is always `00000000-0000-4000-8000-000000000001`. |
| `createdAt` | long? | Epoch milliseconds (UTC) of creation. |
| `updatedAt` | long? | Epoch milliseconds (UTC) of the last change. |

Local `id`s mean something only inside the file. `uid` is what identifies a record across
devices and across imports. All three fields are absent from version-1 files.

## Value conventions

- **Dates**: ISO-8601 local date-time strings without offset, e.g. `"2026-07-21T10:00"`.
- **Enums**: serialized by name — `priority`: `HIGH | MEDIUM | LOW`; `periodicity`:
  `HOURLY | DAILY | WEEKLY | MONTHLY | YEARLY`; `monthDayOption`:
  `SAME_DAY | FIRST_DAY | LAST_DAY`; `habitType`: `BUILD | QUIT`.
- **Repeat days**: array of ISO day numbers, Monday = 1 … Sunday = 7.
- Optional fields are nullable and default to `null` (or the stated default) when absent.

## Records

### Category

`id`, `name`, `color?`, `icon?`, `isDefault` (default `false`), `sortOrder` (default `0`),
`rank?` (optional base-62 fractional order key, #659; derived from `sortOrder` on import when
absent).
The seeded Inbox category exports with `id = -1` and `isDefault = true`.

### Task

`id`, `title`, `description` (default `""`), `isCompleted` (default `false`), `categoryId`
(must reference a category in the file), `priority?`, `reminderDate?`, `periodicity?`,
`periodicityInterval` (default `1`), `repeatDays?`, `monthDayOption?`, `parentTaskId?`
(must reference a task in the file), `sortOrder` (default `0`), `rank?` (optional base-62
fractional order key, #659; derived from `sortOrder` on import when absent), `completedAt?`,
`nextInstanceId?` (dangling references are nulled on import, not fatal), `spawnEpoch` (default
`0`, monotonic recurring-spawn epoch, #659), `sectionId?` (the
task's [section](#task-section); a reference to a missing section, or to a section of another
category, is nulled on import — the task lands unsectioned).

### Task section

`id`, `categoryId`, `name`, `sortOrder` (default `0`), `rank?` (optional base-62 fractional order
key, #659; derived from `sortOrder` on import when absent). A divider inside one category (#61).
A section whose `categoryId` is not in the file is dropped on import, not fatal. Collapse state
is device-local UI state and is never exported.

### Focus session

`id`, `title`, `focusMinutes` (default `25`), `breakMinutes` (default `5`), `rounds` (default
`1`), `lastUsedAt` (epoch milliseconds, default `0`). A recent topic session (#517): a named
timer that is not a task, remembered because it was started. Lengths and rounds outside what the
app can run are brought into range on import, not rejected. The app keeps the five most recently
used; an import carrying more is trimmed to those. A session running at export time is not part
of the backup.

### Habit

`id`, `title`, `description` (default `""`), `icon?`, `colorKey?`, `reminderDate?`,
`isCompleted` (default `false`), `habitType` (default `"BUILD"`), `createdDate` (required),
`completionHistory` (default `""`), `repeatDays?`.

### Habit chain

`id`, `title`, `description` (default `""`), `colorKey?`, `icon?`, `periodicReminder?`,
`createdDate` (required), `completionHistory` (default `""`), `repeatDays?`.

### Chain member

`chainId`, `habitId`, `sortOrder`. Both ids must reference records in the file.

### Settings

App configuration snapshot: `themeMode` (`LIGHT | DARK | SYSTEM`), `useTempoColors`,
`autoRemoveCompletedTasks`, `completedTaskRetentionDays`, `vacationPeriods` (default `[]`).
Applied **only by Replace imports** (a full restore); Merge never changes local
configuration. On apply, retention days snap to the nearest supported value. Files written
by older versions may still carry `routinesTabEnabled`, `tasksTabEnabled`, `enabledTabs` and
`defaultTab`; they are ignored on import and no longer written.

`vacationPeriods` is an array of vacation-mode pauses, each `{ "start": "2026-03-01",
"end": "2026-03-08" }` with ISO-8601 **local dates** (not date-times); `end` is absent or
`null` for a pause that is still open-ended. On apply the list is normalized — unreadable
entries are dropped, inverted ranges discarded, and overlapping or adjacent ranges merged —
so a hand-edited file cannot install a contradictory pause history.

## Import behavior

- The importer reads `schemaVersion` first and rejects files whose version is **greater** than
  the highest version the app supports, reporting both versions.
- Unknown JSON fields are ignored (`ignoreUnknownKeys`), so files written by later app builds
  at the same schema version still import.
- The payload is validated (referential integrity, duplicate ids) before any database write;
  all writes happen in a single transaction.
- **Replace** restores the file exactly: original ids, `uid`s and timestamps are preserved, and an
  Inbox is seeded only if the file carries no default category. **Merge** matches by identity
  first: an incoming record whose `uid` the device already has *is* that record. It maps onto
  the local row, which the device keeps unchanged, and counts as skipped, never as a conflict, so
  its children are matched by their own `uid`s. Records added by a merge keep their `uid`s, so
  merging the same file again adds nothing. Records without a known `uid` (all of a version-1
  file) fall back to natural keys, skipping exact duplicates and reporting conflicts (category
  name; task title within category/parent; habit/chain title). In a version-1 file the
  seeded Inbox is the category with id `-1`. A version-2 file identifies it by its well-known
  `uid` instead, whatever its id. Sections never conflict: an incoming section reuses a same-named section
  of its resolved local category, otherwise it is appended to that category.
- **Focus sessions** are restored with their ids on Replace. On Merge, a session whose name the
  device already has (ignoring case), or whose `uid` it already has, is skipped and any other is
  added. Either way only the five
  most recently used remain.
- **Older apps** reading a file that carries sections drop `taskSections` and `sectionId` as
  unknown fields, so every task imports unsectioned.

- **Identity sanitising:** a malformed `uid`, or one already used by an earlier record of the same
  kind in the file, is dropped, and that record imports as a new one. An edited file never fails
  an import over identity.

## Version history

| Version | Change |
|:---|:---|
| 1 | Initial format. Records are keyed by local ids only. The seeded Inbox is the category with `id = -1`. |
| 2 | Adds `uid`, `createdAt` and `updatedAt` to identity-bearing records, and merge matches by `uid` (#283). Importing a version-1 file gives each record a fresh `uid`, except the category with `id = -1`, which is the seeded Inbox and gets the well-known one. An app that only knows version 1 rejects version-2 files as too new. |

## Evolution rules

- **Additive changes only** under the same `schemaVersion`: new fields may be added if they
  have a default value, and importers must keep ignoring unknown fields.
- **Anything else bumps `schemaVersion`**: renaming or removing a field, changing a type or
  semantic meaning, or changing a serialized enum name.
- Every released schema version keeps a frozen fixture under `app/src/test/resources/backup/`
  (e.g. `v1-backup.json`); compatibility tests decode these fixtures to guard against
  accidental drift.
- The serialization DTOs live in
  `app/src/main/java/com/mandrecode/tempo/features/backup/data/model/BackupFileDto.kt` and are
  deliberately decoupled from Room entities and domain models — refactors there must not
  change this file format.
- `encryptionVersion` (see [Encryption](#encryption)) is a separate version number from
  `schemaVersion` and only bumps when the encryption envelope or crypto parameters change, not
  when the record schema changes.
