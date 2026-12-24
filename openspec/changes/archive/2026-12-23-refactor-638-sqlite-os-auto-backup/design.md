# Design

## Context

In v1.21, Tempo encrypts `tempo_database` with `net.zetetic:sqlcipher-android` using a 32-byte CSPRNG passphrase wrapped by an Android Keystore AES-256-GCM key (`tempo_db_passphrase_key`) stored in `tempo_secure_prefs`. Both `SqlCipherKdfIter.CURRENT` (`16_000`) and `SqlCipherKdfIter.LEGACY` (`256_000`) exist on user devices, with `DbKdfIterMarker` (`tempo_db_kdf_prefs`) recording the last verified value. `TempoApp.onCreate()` eagerly called `System.loadLibrary("sqlcipher")`.

## Goals / Non-Goals

**Goals:**
- Migrate existing SQLCipher-encrypted `tempo_database` files losslessly and crash-safely to standard Android SQLite (protected by OS File-Based Encryption).
- Zero SQLCipher native library load and zero Android Keystore access on fresh installs and already-migrated installs.
- Fail loudly with `UnrecoverableDatabaseKeyException` (or SQLCipher failure) rather than silently generating a new key or overwriting user data when an encrypted DB cannot be decrypted.
- Enable E2EE-gated Android Auto Backup (`disableIfNoEncryptionCapabilities="true"`) and device-to-device transfer for `tempo_database` and `attachments/` on API 31+, while keeping them strictly excluded on API 24–30.
- Clean up legacy encryption key material best-effort after verified swap.

**Non-Goals:**
- Removing `sqlcipher-android` from Gradle (tracked in `#642`).
- Changing Room schema or `app/schemas/`.

## Decisions

### 1. Fast path before loading native code or touching Keystore
`DatabaseDecryptionMigrator.migrateIfNeeded(databaseName)` runs purely `java.io.File` recovery checks and reads the first 16 bytes of `tempo_database`:
- Missing file → return immediately.
- Header matches `"SQLite format 3\u0000"` (`Charsets.US_ASCII`) → return immediately.
Only when an existing file does not have the plaintext SQLite header does it call `System.loadLibrary("sqlcipher")` and `passphraseProvider.getExistingPassphrase()`. Removing `System.loadLibrary("sqlcipher")` from `TempoApp.onCreate()` eliminates native library loading on fresh and post-migration launches.

### 2. Strict `getExistingPassphrase()` instead of `getOrCreatePassphrase()`
`KeystoreDbPassphraseProvider.getOrCreatePassphrase()` silently generates a new passphrase when `db_passphrase_blob` is absent. On the decryption path, that would mask a missing blob behind a wrong-key `SQLiteNotADatabaseException` instead of immediately throwing `UnrecoverableDatabaseKeyException`. Adding `getExistingPassphrase()` to `DbPassphraseProvider` ensures the migrator fails loudly whenever either the blob or Keystore key is missing/invalidated/corrupted.

### 3. Candidate `kdf_iter` probing, WAL checkpoint, and explicit `user_version` copy
- Probe order uses `DbKdfIterMarker.readOrNull(context)`: `[LEGACY, CURRENT]` when marker is `LEGACY`, otherwise `[CURRENT, LEGACY]`.
- Probe each candidate using `OPEN_READONLY` (`SELECT count(*) FROM sqlite_master`) so a wrong iteration count never modifies the database or WAL.
- Once matched, open the source with `OPEN_READWRITE | CREATE_IF_NECESSARY` (required by SQLCipher for `ATTACH` to create a new sibling file).
- Run `PRAGMA wal_checkpoint(FULL);` via `rawQuery` (consuming the cursor) to flush any uncheckpointed WAL frames before export.
- Read `PRAGMA user_version;` from the source connection.
- Execute `ATTACH DATABASE ? AS plaintext KEY '';` (bound `?` parameter avoids quote/escaping hazards), `rawExecSQL("SELECT sqlcipher_export('plaintext');")`, `PRAGMA plaintext.user_version = <sourceUserVersion>;` (because `sqlcipher_export` does not reliably copy `user_version`), and `DETACH DATABASE plaintext;`.
- Verify on `tempo_database.plain.tmp` before touching `tempo_database`:
  1. First 16 bytes equal `"SQLite format 3\u0000"`.
  2. Opens via standard `android.database.sqlite.SQLiteDatabase.openDatabase(..., null, OPEN_READONLY)`.
  3. `PRAGMA quick_check;` returns `"ok"`.
  4. `PRAGMA user_version;` is `> 0` and equals `sourceUserVersion`.
- On any export or verification failure, delete `tempo_database.plain.tmp` and its sidecars and rethrow so the original encrypted DB remains untouched.

### 4. Crash-safe file swap (`SqlCipherFileSwap`)
- Suffixes: `.plain.tmp` (temp output) and `.plain.bak` (original encrypted backup).
- Before migrating, restore `tempo_database` if it is missing and `.plain.bak` exists (or, as a safety net for upgrades interrupted mid-v1.21 migration, `.plaintext.bak` / `.kdf_rekey.bak`).
- If `tempo_database` and `.plain.bak` both exist, finish the interrupted idempotent cleanup (`-wal`, `-shm`, `-journal`, then `.plain.bak`).
- Delete stale `.plain.tmp` (and its `-wal`, `-shm`, `-journal`) before starting.
- In `SqlCipherFileSwap.swapInPlace`: if the second rename (`replacement.renameTo(original)`) fails, immediately rename `backup` back to `original` before throwing.
- Removing `verifyEncrypted` from `SqlCipherFileSwap` (only used by deleted `DatabaseEncryptionMigrator`/`KdfIterRekeyer`) makes `SqlCipherFileSwap` pure JVM-testable with zero SQLCipher imports.

### 5. Post-swap best-effort cleanup
After the verified swap succeeds, inside `runCatching` blocks so cleanup errors never fail or undo a completed migration:
- Clear `tempo_db_kdf_prefs` (`DbKdfIterMarker.clear(context)`).
- Clear `tempo_secure_prefs` and delete Android Keystore alias `tempo_db_passphrase_key` (`passphraseProvider.clearPassphrase()`).

### 6. Backup rules split by API level
- `data_extraction_rules.xml` (API 31+): `<cloud-backup disableIfNoEncryptionCapabilities="true">`; include `tempo_database*` and `attachments/` in both `<cloud-backup>` and `<device-transfer>`; keep `tempo_secure_prefs.xml`, `tempo_backup_secret_prefs.xml`, `drive_backup_prefs.xml`, `tempo_cloud_secret_prefs.xml`, and `feature_flag_overrides.xml` excluded in both blocks.
- `backup_rules.xml` (API 24–30): keep `tempo_database*` and `attachments/` excluded because XML Auto Backup rules on API 24–30 lack `disableIfNoEncryptionCapabilities="true"` and API 24–27 backups are not E2EE.

### 7. Testability seam
Injecting internal `DatabaseDecryptionOps` (library loader, marker read/clear, SQLCipher export, plaintext verification) into `DatabaseDecryptionMigrator` keeps production wiring simple via a Hilt `@Inject constructor(context, passphraseProvider)` while allowing fast, thorough JVM unit tests of every branch without Robolectric or native binaries.
