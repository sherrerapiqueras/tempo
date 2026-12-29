# backup-format Specification

## Purpose

Defines the manual local backup JSON export format, strict pre-import validation contract, and legacy encrypted `.tempo` import compatibility.

## Requirements

### Requirement: Plain JSON manual backup exports
Manual backup exports SHALL write a plain UTF-8 JSON document conforming to `BackupFileDto` (`schemaVersion = 2`) without requiring or applying an export passphrase, using the suggested filename `tempo-backup-YYYYMMDD-HHMM.json`.

#### Scenario: Exporting a manual backup skips passphrase prompt and produces plain JSON
- **WHEN** the user taps Export data in Settings
- **THEN** the app does not prompt for a passphrase, serializes the full local dataset and settings snapshot as plain JSON (`schemaVersion = 2`), and opens the system document picker with suggested filename `tempo-backup-YYYYMMDD-HHMM.json`

### Requirement: Strict pre-import validation before mode selection
Before prompting the user to choose Merge or Replace, Android SHALL inspect the selected file via `BackupRepository.inspectBackup(content)` and reject invalid, incompatible, or non-backup files without modifying local data.

#### Scenario: Cloud account export JSON is rejected
- **WHEN** the user picks a JSON file containing `"exportVersion"` (such as `tempo-cloud-account-export.json`)
- **THEN** inspection returns `BackupInspection.CorruptFile`, the app displays the corrupt-file error without asking Merge/Replace, and local data remains untouched

#### Scenario: Unrelated JSON or malformed schema is rejected
- **WHEN** the user picks empty `{}`, a JSON array, primitive text, non-JSON text, `{"schemaVersion":2,"foo":"bar"}`, non-integer `schemaVersion`, `schemaVersion < 1`, or a payload with invalid enum/date/type fields
- **THEN** inspection returns `BackupInspection.CorruptFile` and local data remains untouched

#### Scenario: Newer schema version is rejected distinctly
- **WHEN** the user picks a JSON backup whose integer `schemaVersion` exceeds the supported maximum
- **THEN** inspection returns `BackupInspection.UnsupportedVersion` and the app shows the unsupported-version error without asking Merge/Replace

#### Scenario: Referential or duplicate-ID failures are rejected before mode selection
- **WHEN** the user picks a syntactically valid backup containing duplicate IDs or unknown category/parent/chain/habit references
- **THEN** inspection returns `BackupInspection.ValidationFailed` with the detected issues and local data remains untouched

### Requirement: Legacy encrypted `.tempo` import compatibility
Android SHALL continue to recognize and decrypt legacy AES-256-GCM encrypted `.tempo` backup envelopes (`encryptionVersion = 1`) on import, then run the same strict plaintext validation pipeline before applying Merge or Replace.

#### Scenario: Legacy encrypted backup prompts for passphrase and restores cleanly
- **WHEN** the user selects a valid legacy encrypted `.tempo` envelope and enters the correct passphrase
- **THEN** the app decrypts the payload, validates it, and imports it according to the chosen Merge or Replace mode

#### Scenario: Legacy encrypted backup with wrong passphrase leaves data untouched
- **WHEN** the user selects a valid legacy encrypted `.tempo` envelope and enters an incorrect passphrase
- **THEN** import returns `ImportOutcome.WrongPassphrase`, re-prompts for the passphrase, and leaves local data untouched

### Requirement: Backup v2 carries optional fractional rank and spawnEpoch additively
Manual `schemaVersion = 2` backup exports SHALL include optional `rank` on categories, task sections, and tasks, and `spawnEpoch` on tasks, while continuing to emit dense integer `sortOrder` for backward compatibility. Imports SHALL honor `rank` when present and derive evenly spaced `rank` keys from `sortOrder ASC, id ASC` when importing older v1 or v2 files that omit `rank`.

#### Scenario: Round-trip export and import preserves rank and spawnEpoch
- **WHEN** a v19 database exports a v2 backup and imports it on a fresh install
- **THEN** exported categories, sections, and tasks carry both `rank` and `sortOrder`, tasks carry `spawnEpoch`, and import restores those values faithfully

#### Scenario: Legacy backup without rank imports in prior sortOrder order
- **WHEN** a user imports an older v1 or v2 backup lacking `rank` and `spawnEpoch`
- **THEN** import succeeds, derives strictly increasing base-62 `rank` keys from `sortOrder ASC, id ASC`, and defaults `spawnEpoch` to `0`
