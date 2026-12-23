# local-database-storage Specification

## Purpose

TBD - created by archiving change refactor-638-sqlite-os-auto-backup. Update Purpose after archive.

## Requirements

### Requirement: One-time SQLCipher to standard SQLite migration
Before Room opens `tempo_database`, the app SHALL migrate an existing SQLCipher-encrypted database file to standard Android SQLite format exactly once, preserving all data and schema `user_version`.

#### Scenario: Existing encrypted database at CURRENT kdf_iter migrates losslessly
- **WHEN** `tempo_database` is encrypted with SQLCipher at `SqlCipherKdfIter.CURRENT` (`16_000`) and a valid Keystore-wrapped passphrase exists
- **THEN** the migrator checkpoints the WAL, exports to `tempo_database.plain.tmp`, copies `user_version`, verifies the SQLite header, `PRAGMA quick_check == "ok"`, and `PRAGMA user_version > 0`, atomically swaps the file into place, removes stale sidecars, and opens cleanly with standard Room/SQLite with all rows intact

#### Scenario: Existing encrypted database at LEGACY kdf_iter migrates losslessly
- **WHEN** `tempo_database` is encrypted with SQLCipher at `SqlCipherKdfIter.LEGACY` (`256_000`) and the recorded marker is missing or stale
- **THEN** the migrator falls back to `LEGACY`, exports and verifies the plaintext database, swaps it into place, and preserves all rows and `user_version`

#### Scenario: Fast path skips SQLCipher and Android Keystore
- **WHEN** `tempo_database` does not exist (fresh install) OR its first 16 bytes match `SQLite format 3\u0000` (already migrated)
- **THEN** the migrator returns immediately without calling `System.loadLibrary("sqlcipher")` and without accessing Android Keystore

#### Scenario: Missing or unrecoverable key fails loudly
- **WHEN** `tempo_database` is not plaintext SQLite and the stored passphrase blob is missing, malformed, or its Keystore key is unavailable
- **THEN** the migrator throws `UnrecoverableDatabaseKeyException` without generating a new passphrase and without modifying or overwriting `tempo_database`

#### Scenario: Crash recovery and stale temp cleanup
- **WHEN** a prior attempt left behind `tempo_database.plain.tmp` (and its sidecars) or left `tempo_database` missing with a backup file present
- **THEN** the migrator cleans up stale temp files and restores the backup before proceeding

#### Scenario: Post-swap cleanup is best-effort
- **WHEN** the verified plaintext database has already been swapped into place and clearing legacy `tempo_db_kdf_prefs`, `tempo_secure_prefs`, or the Keystore alias fails
- **THEN** the migration still succeeds and the plaintext database remains intact

### Requirement: E2EE-gated Android Auto Backup and device transfer
On API 31+, `data_extraction_rules.xml` SHALL gate cloud backup on end-to-end encryption capabilities and allow `tempo_database` and `attachments/` to back up and transfer while keeping hardware-bound, legacy, and debug preferences excluded. On API 24–30, `backup_rules.xml` SHALL continue excluding `tempo_database*` and `attachments/`.

#### Scenario: API 31+ cloud backup requires encryption capabilities
- **WHEN** inspecting `app/src/main/res/xml/data_extraction_rules.xml`
- **THEN** `<cloud-backup>` declares `disableIfNoEncryptionCapabilities="true"`, neither `<cloud-backup>` nor `<device-transfer>` excludes `tempo_database*` or `attachments/`, and both exclude `tempo_secure_prefs.xml`, `tempo_backup_secret_prefs.xml`, `drive_backup_prefs.xml`, `tempo_cloud_secret_prefs.xml`, and `feature_flag_overrides.xml`

#### Scenario: API 24-30 Auto Backup excludes database and attachments
- **WHEN** inspecting `app/src/main/res/xml/backup_rules.xml`
- **THEN** `tempo_database`, `tempo_database-wal`, `tempo_database-shm`, `attachments/`, and all secret/legacy/debug preference files remain excluded
