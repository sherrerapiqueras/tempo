# Design: Plain JSON Local Backup Exports with Strict Import Validation

## Context

Previously, `BackupRepository.exportEncrypted(passphrase)` serialized `BackupFileDto` and wrapped it in `BackupEncryptedEnvelopeDto`. `importFromJson` rejected any file that was not a valid encrypted envelope. Cloud account exports (introduced in `#292`/`#293`) now use `tempo-cloud-account-export.json` containing `"exportVersion"`.

## Architecture Decisions

1. **Plain JSON export (`exportJson()`):**
   - `BackupRepository.exportEncrypted(passphrase)` is replaced by `suspend fun exportJson(): String`.
   - `ExportBackupUseCase()` takes no arguments and suggests `tempo-backup-YYYYMMDD-HHMM.json`.
   - `SettingsBackupDelegate` skips the passphrase dialog on `ExportClicked`, generates JSON immediately, and opens SAF `CreateDocument("application/json")`.

2. **Strict pre-import inspection (`inspectBackup(content)`):**
   - `BackupInspection` models all outcomes: `ValidPlaintext`, `Encrypted`, `UnsupportedVersion(fileVersion, maxSupported)`, `ValidationFailed(issues)`, and `CorruptFile`.
   - `BackupRepositoryImpl` shares a single `validatePlaintextBackup(json)` pipeline between `inspectBackup` and `importFromJson`:
     1. Parse root via `jsonFormat.parseToJsonElement(json)` as `JsonObject`.
     2. Reject immediately if root contains `"exportVersion"` (cloud account export marker).
     3. Require `"schemaVersion"` to be a strict `JsonPrimitive` integer (`!isString`, `intOrNull != null`). Reject `< 1` as `CorruptFile`; reject `> BACKUP_SCHEMA_VERSION` as `UnsupportedVersion`.
     4. Require at least one recognized Tempo backup payload key (`categories`, `tasks`, `habits`, `habitChains`, `habitChainMembers`, `settings`, `dailyFocusActivity`, `taskSections`, `focusSessions`) so unrelated JSON like `{"schemaVersion": 2, "foo": "bar"}` can never wipe the database on Replace.
     5. Decode full `BackupFileDto` and map `.toDomain()` (catching `SerializationException` and `IllegalArgumentException`).
     6. Apply `withLegacyInboxIdentity()` for `fileVersion == 1`.
     7. Run `BackupPayloadValidator.validate(data)`.

3. **Legacy `.tempo` backwards compatibility:**
   - When `decodeEnvelopeOrNull` + `toEncryptedEnvelopeOrNull` succeed, `inspectBackup` returns `BackupInspection.Encrypted`, routing the UI to `EnterImportPassphrase`.
   - `importFromJson` decrypts using `BackupEncryptionService` and then runs the exact same `validatePlaintextBackup(decrypted.plaintext)` before mutating Room.
   - SAF `OpenDocument` accepts `arrayOf("application/json", "application/octet-stream")` so both `.json` and legacy `.tempo` files can be selected.
