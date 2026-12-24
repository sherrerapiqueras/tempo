# Tempo Local Database Storage & Encryption

Starting in `#638`, Tempo stores its local Room database (`tempo_database`) as **standard Android
SQLite** protected at rest by **OS File-Based Encryption (FBE)** rather than SQLCipher. Existing
v1.21 installs that still have a SQLCipher-encrypted database are migrated once, automatically and
crash-safely, before Room opens the file.

`net.zetetic:sqlcipher-android` remains in `gradle/libs.versions.toml` and `app/build.gradle.kts`
**transitionally only** to run this one-time reverse migration. Removing `sqlcipher-android` and
the legacy decryption migrator in a future release is tracked in
[#642](https://github.com/sherrerapiqueras/tempo/issues/642).

## Android Auto Backup & Device Transfer

| OS version | Rules file | `tempo_database*` & `attachments/` | Reason |
|:---|:---|:---|:---|
| **API 31+** | `app/src/main/res/xml/data_extraction_rules.xml` | **Included**, with `<cloud-backup disableIfNoEncryptionCapabilities="true">` | Cloud backup is strictly gated on end-to-end encryption capabilities (device screen lock). Device-to-device transfer is also supported directly. |
| **API 24–30** | `app/src/main/res/xml/backup_rules.xml` | **Excluded** | Legacy `<full-backup-content>` XML has no `disableIfNoEncryptionCapabilities` attribute, and Auto Backup on API 24–27 is not E2EE. Users on API 24–30 can use manual encrypted `.tempo` export/import. |

The following preference files stay excluded on **all** API levels in both `<cloud-backup>` and
`<device-transfer>`:

- `tempo_secure_prefs.xml` (legacy SQLCipher wrapped passphrase blob; hardware-bound, cleared after migration)
- `tempo_backup_secret_prefs.xml` and `drive_backup_prefs.xml` (legacy retired Drive backup residue, `#637`)
- `tempo_cloud_secret_prefs.xml` (optional cloud account Keystore-wrapped credentials, `#290`)
- `feature_flag_overrides.xml` (debug-only local overrides)

## One-time Reverse Migration (`DatabaseDecryptionMigrator`)

`DatabaseDecryptionMigrator` (`core/data/local/security/`) runs on `Dispatchers.IO` from
`TempoDatabase.getDatabase()` before Room opens `tempo_database`:

1. **Crash recovery & stale temp cleanup (pure `java.io.File`):**
   - If `tempo_database` is missing and `tempo_database.plain.bak` exists (or legacy v1.21 backups
     `.plaintext.bak` / `.kdf_rekey.bak` exist), restore it to `tempo_database`.
   - If `tempo_database` already exists as plaintext SQLite and `tempo_database.plain.bak` is still
     present (swap finished before cleanup), delete stale `-wal`/`-shm`/`-journal` sidecars first
     and then `.plain.bak`.
   - Delete any leftover `tempo_database.plain.tmp` (and its `-wal`/`-shm`/`-journal` sidecars).
2. **Fast path (zero SQLCipher & zero Keystore overhead):**
   - If `tempo_database` does not exist (fresh install) OR its first 16 bytes match
     `"SQLite format 3\u0000"` (already migrated), return immediately **without** calling
     `System.loadLibrary("sqlcipher")` and **without** touching Android Keystore.
   - `TempoApp.onCreate()` no longer loads `libsqlcipher.so` eagerly.
3. **Encrypted path (legacy v1.21 install):**
   - Read the existing passphrase via `DbPassphraseProvider.getExistingPassphrase()`. Unlike the
     legacy `getOrCreatePassphrase()`, this **never** mints a new passphrase — if the blob or
     Keystore key is missing, malformed, or invalidated, it throws
     `UnrecoverableDatabaseKeyException` loudly and leaves `tempo_database` untouched.
   - Load `sqlcipher` lazily via `System.loadLibrary("sqlcipher")`.
   - Probe candidate `kdf_iter` values read-only (`OPEN_READONLY`, `SELECT count(*) FROM sqlite_master`):
     if `DbKdfIterMarker` recorded `SqlCipherKdfIter.LEGACY` (`256_000`), try `[LEGACY, CURRENT]`;
     otherwise try `[CURRENT, LEGACY]`.
   - Open the matched source with `OPEN_READWRITE | CREATE_IF_NECESSARY` (required by SQLCipher for
     `ATTACH` to create a sibling file), run `PRAGMA wal_checkpoint(FULL);` (consuming the cursor),
     and read `PRAGMA user_version;`.
   - Export to sibling `tempo_database.plain.tmp`:
     - `ATTACH DATABASE ? AS plaintext KEY '';` (bound `?` parameter)
     - `SELECT sqlcipher_export('plaintext');`
     - `PRAGMA plaintext.user_version = <sourceUserVersion>;` (explicitly copied because
       `sqlcipher_export()` does not transfer `user_version` automatically)
     - `DETACH DATABASE plaintext;`
   - Verify `tempo_database.plain.tmp` before touching the original file:
     - First 16 bytes match `"SQLite format 3\u0000"`.
     - Opens via standard `android.database.sqlite.SQLiteDatabase.openDatabase(..., null, OPEN_READONLY)`.
     - `PRAGMA quick_check;` returns `"ok"`.
     - `PRAGMA user_version;` is `> 0` and equals `<sourceUserVersion>`.
   - On any export or verification failure, delete `tempo_database.plain.tmp` and its sidecars and
     rethrow so the original encrypted database stays untouched.
   - Atomically swap via `SqlCipherFileSwap.swapInPlace()` (rename original to `.plain.bak`, rename
     `.plain.tmp` to `tempo_database` with rollback to original if the second rename fails, delete
     stale `-wal`/`-shm`/`-journal` sidecars first, then delete `.plain.bak`).
4. **Best-effort post-swap cleanup:**
   - Clear `tempo_db_kdf_prefs` (`DbKdfIterMarker.clear(context)`).
   - Clear `tempo_secure_prefs` and delete Android Keystore alias `tempo_db_passphrase_key`
     (`passphraseProvider.clearPassphrase()`).
   - Failures during cleanup are non-fatal and never undo a verified, completed migration. Because
     the fast path returns before touching Keystore on later launches, any transient cleanup residue
     remains excluded from backups until `#642` removes the legacy migration stack.

> **Rollout note (`v1.21` → `v1.22`):** Because `data_extraction_rules.xml` enables API 31+ E2EE
> Auto Backup in the same release as the one-time reverse migration, if an existing v1.21 user
> auto-updates before launching the app once, a nightly backup during that window could capture
> the still-encrypted `tempo_database` without its excluded `tempo_secure_prefs.xml` key blob.
> Restoring that snapshot on another device would fail loudly with
> `UnrecoverableDatabaseKeyException` without wiping data. Once the user opens the app once, the
> database is plaintext SQLite protected by OS FBE and all subsequent backups restore cleanly.

## Legacy Keystore Model (pre-`#638`)

For context on installs migrating from v1.21:

- `KeystoreDbPassphraseProvider` wrapped a 32-byte `SecureRandom` passphrase using an AES-256-GCM
  key (`tempo_db_passphrase_key`) in `AndroidKeyStore`, storing `iv.ciphertext` (base64) in
  `tempo_secure_prefs`.
- SQLCipher stretched that passphrase via PBKDF2 (`SqlCipherKdfIter.LEGACY = 256_000` on older
  installs, `SqlCipherKdfIter.CURRENT = 16_000` on later v1.21 installs), tracked by
  `DbKdfIterMarker` in `tempo_db_kdf_prefs`.
- Never log the passphrase or sensitive SQL contents.

The migration does not change the Room schema (entities, columns, indices, or
`@Database(version = ...)`), so no schema migration or `app/schemas/` regeneration is needed.
