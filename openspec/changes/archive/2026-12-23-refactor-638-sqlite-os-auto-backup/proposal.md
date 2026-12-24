# Proposal

Related issue: [#638](https://github.com/sherrerapiqueras/tempo/issues/638)
Follow-up issue: [#642](https://github.com/sherrerapiqueras/tempo/issues/642) (remove transitional `sqlcipher-android` dependency in a future release)

## Why

Tempo's local Room database (`tempo_database`) was encrypted with SQLCipher using a hardware-bound Android Keystore key. Because Keystore keys never leave the device, `tempo_database` and `attachments/` had to be excluded from Android Auto Backup and device-to-device transfer on all API levels, forcing users who switched phones to rely solely on manual `.tempo` exports or the now-retired Google Drive backup (`#637`). Modern Android devices provide OS File-Based Encryption (FBE) at rest and end-to-end encrypted Auto Backup on API 31+ (`disableIfNoEncryptionCapabilities="true"`). Performing a safe, crash-tolerant one-time reverse migration from SQLCipher to standard Android SQLite unlocks zero-friction E2EE-gated Auto Backup and device-to-device transfer on API 31+, eliminates per-launch SQLCipher native library and PBKDF2 overhead on fresh and already-migrated installs, and keeps strict exclusion on API 24–30 where Auto Backup E2EE cannot be guaranteed by XML rules.

## What Changes

- Add `DatabaseDecryptionMigrator` (`core/data/local/security/`) to perform a safe, crash-tolerant one-time migration from SQLCipher `tempo_database` to standard Android SQLite:
  - Fast path: if `tempo_database` does not exist or its first 16 bytes match `SQLite format 3\u0000`, return immediately without calling `System.loadLibrary("sqlcipher")` or touching Android Keystore.
  - Crash recovery and stale temp cleanup: restore orphaned backup files if the primary DB is missing; remove stale `tempo_database.plain.tmp` (and `-wal`/`-shm`/`-journal` sidecars) before starting; clean up leftover backup/sidecars if a prior swap completed before cleanup finished.
  - Encrypted path: load `sqlcipher` lazily; fetch the existing passphrase via `DbPassphraseProvider.getExistingPassphrase()` (failing loudly with `UnrecoverableDatabaseKeyException` if the blob or Keystore key is missing/invalid — never minting a new passphrase); probe `DbKdfIterMarker`-recorded `kdf_iter` first (`CURRENT = 16_000` or `LEGACY = 256_000`) with fallback to the other; run `PRAGMA wal_checkpoint(FULL)`; export via `ATTACH DATABASE ? AS plaintext KEY ''` + `SELECT sqlcipher_export('plaintext')` + copy `PRAGMA user_version` + `DETACH DATABASE plaintext`; verify the temp file starts with `SQLite format 3\u0000`, opens via standard `android.database.sqlite.SQLiteDatabase` (`OPEN_READONLY`), passes `PRAGMA quick_check == "ok"`, and has `PRAGMA user_version > 0` matching the source; atomically swap in place with `SqlCipherFileSwap` (with rollback if the second rename fails); and perform best-effort cleanup of `tempo_db_kdf_prefs`, `tempo_secure_prefs`, and the Android Keystore DB key alias.
- Extend `DbPassphraseProvider` / `KeystoreDbPassphraseProvider` with `getExistingPassphrase()` (strict, never creates) and `clearPassphrase()` (best-effort cleanup).
- Remove eager `System.loadLibrary("sqlcipher")` from `TempoApp.onCreate()`.
- Update `TempoDatabase.kt` and `DatabaseModule.kt` to run `decryptionMigrator.migrateIfNeeded(DATABASE_NAME)` before Room opens, remove `.openHelperFactory(SupportOpenHelperFactory(...))`, and remove `DbKdfIterMarker.write(...)` from `inboxCallback.onCreate(...)`.
- Remove unused forward-encryption migrator classes (`DatabaseEncryptionMigrator.kt`, `KdfIterRekeyer.kt`) and their obsolete tests (`DatabaseEncryptionMigratorTest.kt`, `DatabaseEncryptionMigratorKdfRekeyTest.kt`, `TempoDatabaseSqlCipherSmokeTest.kt`).
- Keep `net.zetetic:sqlcipher-android` in `gradle/libs.versions.toml` and `app/build.gradle.kts` strictly for `DatabaseDecryptionMigrator` (removal tracked in `#642`).
- Update `app/src/main/res/xml/data_extraction_rules.xml`: set `<cloud-backup disableIfNoEncryptionCapabilities="true">` and remove exclusions for `tempo_database`, `tempo_database-wal`, `tempo_database-shm`, and `attachments/` from both `<cloud-backup>` and `<device-transfer>` while keeping all secret/legacy/debug SharedPreferences exclusions.
- Keep `app/src/main/res/xml/backup_rules.xml` excluding `tempo_database*` and `attachments/` on API 24–30 with an updated explanatory comment.
- Add JVM unit tests (`DatabaseDecryptionMigratorTest`, `SqlCipherFileSwapTest`) and instrumented tests (`DatabaseDecryptionMigratorInstrumentedTest`, plus new tests in `KeystoreDbPassphraseProviderTest`).
- Update documentation (`docs/DB_ENCRYPTION.md`, `docs/design/sync-boundary.md`, `docs/design/privacy-and-data-protection.md`, `docs/agents/TECH_STACK.md`, `docs/README.md`).

**Non-goals**

- Removing `net.zetetic:sqlcipher-android` from Gradle dependencies (deferred to `#642`).
- Changing Room schema, entities, or migrations (`app/schemas/` remains unchanged).
- Modifying `backend/`, `docs/ROADMAP.md`, or `openspec/changes/feat-291-block-store-cloud-secrets/`.
- Changing manual `.tempo` export/import encryption or format.

## Capabilities

### New Capabilities

- `local-database-storage`: Defines the one-time SQLCipher-to-standard-SQLite migration, crash-recovery guarantees, unrecoverable-key failure semantics, lazy SQLCipher loading, and API-level Android Auto Backup / device-transfer E2EE gating rules.

### Modified Capabilities

None.

## Impact

- **Database & security:** `DatabaseDecryptionMigrator.kt` (new), `SqlCipherFileSwap.kt`, `DbPassphraseProvider.kt`, `KeystoreDbPassphraseProvider.kt`, `DbKdfIterMarker.kt`, `TempoDatabase.kt`, `DatabaseModule.kt`, `TempoApp.kt`, `MainActivity.kt`, `DatabaseWarmupSignal.kt`; deletes `DatabaseEncryptionMigrator.kt` and `KdfIterRekeyer.kt`.
- **Backup rules:** `app/src/main/res/xml/data_extraction_rules.xml`, `app/src/main/res/xml/backup_rules.xml`.
- **Tests:** unit tests for `DatabaseDecryptionMigrator` and `SqlCipherFileSwap`, `FakeDbPassphraseProvider`, instrumented tests for real SQLCipher `CURRENT` and `LEGACY` migration, stale temp cleanup, idempotency, wrong/missing key failure, and `KeystoreDbPassphraseProvider.getExistingPassphrase` / `clearPassphrase`.
- **Docs:** `docs/DB_ENCRYPTION.md`, `docs/design/sync-boundary.md`, `docs/design/privacy-and-data-protection.md`, `docs/agents/TECH_STACK.md`, `docs/README.md`.
