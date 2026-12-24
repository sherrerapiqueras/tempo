# Proposal: Plain JSON Local Backup Exports with Strict Import Validation

## Why

Tempo's manual backup files (`.tempo`) are already JSON documents internally, wrapped in a passphrase-encrypted AES-256-GCM envelope. Requiring users to create and remember a separate export passphrase adds friction and risks permanent backup loss, while using an opaque `.tempo` extension hides the fact that both manual backups and cloud account exports are JSON.

Switching manual backup exports to plain UTF-8 `.json` files with a clear filename (`tempo-backup-YYYYMMDD-HHMM.json`, distinct from `tempo-cloud-account-export.json`) simplifies manual backups while strict pre-import validation prevents users from accidentally importing cloud account exports, unrelated JSON, or malformed payloads. Legacy encrypted `.tempo` files remain decryptable on import for backwards compatibility.

## What Changes

- Export local backups as plain UTF-8 JSON (`schemaVersion = 2`) with suggested filename `tempo-backup-YYYYMMDD-HHMM.json`, without prompting for or applying an export passphrase.
- Introduce `BackupInspection` and `BackupRepository.inspectBackup(content)` to validate picked files strictly *before* showing the Merge/Replace confirmation dialog (rejecting cloud exports with `exportVersion`, non-object JSON, non-integer/missing/unsupported `schemaVersion`, JSON lacking any recognized Tempo backup payload key, malformed DTO/enum/date fields, and invalid referential integrity or duplicate IDs).
- Keep legacy AES-256-GCM encrypted `.tempo` envelope decryption supported on import (still prompting for the passphrase when an encrypted envelope is detected).
- Remove `ExportPassphraseDialog` and export-only passphrase UI state/events/strings (`en` and `es`).
- Update SAF import picker MIME types to accept `application/json` and `application/octet-stream` (for legacy `.tempo` files).
- Update `docs/BACKUP_FORMAT.md`, `docs/PRIVACY_POLICY.md`, and `docs/design/privacy-policy-v2-draft.md`.

## Impact

- Layers: `features/backup/domain`, `features/backup/data`, `features/settings/presentation`, `res/values*/strings.xml`, docs, unit tests, and Room instrumented tests.
- No database schema changes and no backend changes.
