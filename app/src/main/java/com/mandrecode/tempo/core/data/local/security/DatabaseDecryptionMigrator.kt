package com.mandrecode.tempo.core.data.local.security

import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.zetetic.database.sqlcipher.SQLiteNotADatabaseException
import java.io.File
import java.io.RandomAccessFile
import javax.inject.Inject
import android.database.sqlite.SQLiteDatabase as FrameworkSQLiteDatabase
import net.zetetic.database.sqlcipher.SQLiteDatabase as CipherSQLiteDatabase

/**
 * Seam isolating native SQLCipher, framework SQLite, and SharedPreferences calls so
 * [DatabaseDecryptionMigrator]'s control flow, fast path, recovery, and cleanup behavior can be
 * thoroughly unit-tested on the JVM without Robolectric or native binaries.
 */
internal interface DatabaseDecryptionOps {
    fun loadSqlCipher()

    fun readKdfIterMarker(): Int?

    fun clearKdfIterMarker()

    fun probeKdfIter(
        source: File,
        passphrase: ByteArray,
        kdfIter: Int,
    )

    fun exportToPlaintext(
        source: File,
        target: File,
        passphrase: ByteArray,
        kdfIter: Int,
    ): Int

    fun verifyPlaintext(
        file: File,
        expectedUserVersion: Int,
    )
}

/**
 * One-time, crash-tolerant reverse migration from a SQLCipher-encrypted `tempo_database` (v1.21
 * and earlier) to a standard Android SQLite database protected by OS File-Based Encryption.
 *
 * Fast path: when the database file does not exist (fresh install) or already begins with the
 * 16-byte SQLite header (`"SQLite format 3\u0000"`), this returns immediately without loading
 * `libsqlcipher.so` and without touching Android Keystore.
 *
 * Retained transitionally alongside `net.zetetic:sqlcipher-android`; removal is tracked in #642.
 */
class DatabaseDecryptionMigrator internal constructor(
    private val databasePathProvider: (String) -> File,
    private val passphraseProvider: DbPassphraseProvider,
    private val ops: DatabaseDecryptionOps,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        passphraseProvider: DbPassphraseProvider,
    ) : this(
        databasePathProvider = { name -> context.getDatabasePath(name) },
        passphraseProvider = passphraseProvider,
        ops = AndroidDatabaseDecryptionOps(context),
    )

    suspend fun migrateIfNeeded(databaseName: String) =
        withContext(Dispatchers.IO) {
            val dbFile = databasePathProvider(databaseName)
            recoverFromInterruption(dbFile)

            if (!dbFile.exists() || isPlaintextSqlite(dbFile)) {
                return@withContext
            }

            migrateEncryptedToPlaintext(dbFile)
        }

    private suspend fun migrateEncryptedToPlaintext(dbFile: File) {
        val tempFile = plainTempFileFor(dbFile)
        val backupFile = plainBackupFileFor(dbFile)

        // Never mint a new passphrase when an encrypted DB exists on disk: fail loudly with
        // UnrecoverableDatabaseKeyException instead of masking a missing key.
        val passphrase = passphraseProvider.getExistingPassphrase()
        ops.loadSqlCipher()

        val candidates = candidateKdfIters(ops.readKdfIterMarker())
        try {
            val matchedKdfIter = resolveKdfIter(dbFile, passphrase, candidates)
            SqlCipherFileSwap.deleteWithSidecars(tempFile)
            val sourceUserVersion = ops.exportToPlaintext(dbFile, tempFile, passphrase, matchedKdfIter)
            ops.verifyPlaintext(tempFile, sourceUserVersion)
            SqlCipherFileSwap.deleteSidecars(tempFile)
            SqlCipherFileSwap.swapInPlace(dbFile, tempFile, backupFile)
        } catch (
            @Suppress("TooGenericExceptionCaught") e: Exception,
        ) {
            SqlCipherFileSwap.deleteWithSidecars(tempFile)
            throw e
        } finally {
            passphrase.fill(0)
        }

        deleteLegacyMigrationArtifacts(dbFile)
        cleanupLegacyCryptoStateBestEffort()
    }

    private fun resolveKdfIter(
        dbFile: File,
        passphrase: ByteArray,
        candidates: List<Int>,
    ): Int {
        var lastKeyError: SQLiteNotADatabaseException? = null
        for (kdfIter in candidates) {
            try {
                ops.probeKdfIter(dbFile, passphrase, kdfIter)
                return kdfIter
            } catch (e: SQLiteNotADatabaseException) {
                lastKeyError = e
            }
        }
        throw lastKeyError ?: SQLiteNotADatabaseException("Unable to decrypt database with known kdf_iter values")
    }

    private suspend fun cleanupLegacyCryptoStateBestEffort() {
        runCatching { ops.clearKdfIterMarker() }
        runCatching { passphraseProvider.clearPassphrase() }
    }

    private fun recoverFromInterruption(dbFile: File) {
        val backupFile = plainBackupFileFor(dbFile)
        if (SqlCipherFileSwap.restoreIfMissing(dbFile, backupFile)) {
            // Backup restored to primary path; clean temp files below.
        } else if (dbFile.exists() && isPlaintextSqlite(dbFile)) {
            // Swap already completed before process death; remove stale backups and temp artifacts
            // so no full plaintext/encrypted residue lingers on disk or gets backed up.
            if (backupFile.exists()) {
                SqlCipherFileSwap.deleteBackupAndSidecars(dbFile, backupFile)
            }
            deleteLegacyMigrationArtifacts(dbFile)
        } else {
            // Safety net for upgrades interrupted mid-v1.21 encryption/rekey swap.
            if (!SqlCipherFileSwap.restoreIfMissing(dbFile, legacyPlaintextBackupFileFor(dbFile))) {
                SqlCipherFileSwap.restoreIfMissing(dbFile, legacyRekeyBackupFileFor(dbFile))
            }
        }
        SqlCipherFileSwap.deleteWithSidecars(plainTempFileFor(dbFile))
    }

    private fun deleteLegacyMigrationArtifacts(dbFile: File) {
        val parent = dbFile.parentFile
        LEGACY_ARTIFACT_SUFFIXES.forEach { suffix ->
            SqlCipherFileSwap.deleteWithSidecars(File(parent, "${dbFile.name}$suffix"))
        }
    }

    internal companion object {
        const val PLAIN_TEMP_SUFFIX = ".plain.tmp"
        const val PLAIN_BACKUP_SUFFIX = ".plain.bak"
        const val LEGACY_PLAINTEXT_BACKUP_SUFFIX = ".plaintext.bak"
        const val LEGACY_REKEY_BACKUP_SUFFIX = ".kdf_rekey.bak"
        const val LEGACY_REKEY_NEW_SUFFIX = ".kdf_rekey.new"
        const val LEGACY_ENCRYPTED_NEW_SUFFIX = ".new"

        private val LEGACY_ARTIFACT_SUFFIXES =
            listOf(
                LEGACY_PLAINTEXT_BACKUP_SUFFIX,
                LEGACY_REKEY_BACKUP_SUFFIX,
                LEGACY_REKEY_NEW_SUFFIX,
                LEGACY_ENCRYPTED_NEW_SUFFIX,
            )

        val SQLITE_HEADER: ByteArray = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

        fun isPlaintextSqlite(file: File): Boolean {
            if (!file.isFile || file.length() < SQLITE_HEADER.size) return false
            val header = ByteArray(SQLITE_HEADER.size)
            RandomAccessFile(file, "r").use { it.readFully(header) }
            return header.contentEquals(SQLITE_HEADER)
        }

        fun candidateKdfIters(marker: Int?): List<Int> =
            if (marker == SqlCipherKdfIter.LEGACY) {
                listOf(SqlCipherKdfIter.LEGACY, SqlCipherKdfIter.CURRENT)
            } else {
                listOf(SqlCipherKdfIter.CURRENT, SqlCipherKdfIter.LEGACY)
            }

        fun plainTempFileFor(dbFile: File) = File(dbFile.parentFile, "${dbFile.name}$PLAIN_TEMP_SUFFIX")

        fun plainBackupFileFor(dbFile: File) = File(dbFile.parentFile, "${dbFile.name}$PLAIN_BACKUP_SUFFIX")

        fun legacyPlaintextBackupFileFor(dbFile: File): File {
            val fileName = "${dbFile.name}$LEGACY_PLAINTEXT_BACKUP_SUFFIX"
            return File(dbFile.parentFile, fileName)
        }

        fun legacyRekeyBackupFileFor(dbFile: File): File {
            val fileName = "${dbFile.name}$LEGACY_REKEY_BACKUP_SUFFIX"
            return File(dbFile.parentFile, fileName)
        }
    }
}

private const val LOG_TAG = "DbDecryptionMigrator"

private class AndroidDatabaseDecryptionOps(
    private val context: Context,
) : DatabaseDecryptionOps {
    override fun loadSqlCipher() {
        System.loadLibrary("sqlcipher")
    }

    override fun readKdfIterMarker(): Int? = DbKdfIterMarker.readOrNull(context)

    override fun clearKdfIterMarker() {
        DbKdfIterMarker.clear(context)
    }

    override fun probeKdfIter(
        source: File,
        passphrase: ByteArray,
        kdfIter: Int,
    ) {
        // Probe read-only first so a mismatched kdf_iter never touches the database or its WAL.
        val db =
            CipherSQLiteDatabase.openDatabase(
                source.absolutePath,
                passphrase,
                null,
                CipherSQLiteDatabase.OPEN_READONLY,
                SqlCipherKdfIter.hookFor(kdfIter),
            )
        try {
            db.rawQuery("SELECT count(*) FROM sqlite_master", null).use { cursor ->
                check(cursor.moveToFirst()) { "Encrypted database probe query returned no rows" }
            }
        } finally {
            db.close()
        }
    }

    override fun exportToPlaintext(
        source: File,
        target: File,
        passphrase: ByteArray,
        kdfIter: Int,
    ): Int {
        // CREATE_IF_NECESSARY is required by SQLCipher for ATTACH to create a new sibling file.
        val sourceDb =
            CipherSQLiteDatabase.openDatabase(
                source.absolutePath,
                passphrase,
                null,
                CipherSQLiteDatabase.OPEN_READWRITE or CipherSQLiteDatabase.CREATE_IF_NECESSARY,
                SqlCipherKdfIter.hookFor(kdfIter),
            )
        try {
            checkpointWal(sourceDb)
            val sourceUserVersion =
                sourceDb.rawQuery("PRAGMA user_version;", null).use { cursor ->
                    if (cursor.moveToFirst()) cursor.getInt(0) else 0
                }
            sourceDb.execSQL(
                "ATTACH DATABASE ? AS plaintext KEY '';",
                arrayOf<Any>(target.absolutePath),
            )
            sourceDb.rawExecSQL("SELECT sqlcipher_export('plaintext');")
            // sqlcipher_export() does not copy user_version automatically.
            sourceDb.execSQL("PRAGMA plaintext.user_version = $sourceUserVersion;")
            sourceDb.execSQL("DETACH DATABASE plaintext;")
            return sourceUserVersion
        } finally {
            sourceDb.close()
        }
    }

    private fun checkpointWal(sourceDb: CipherSQLiteDatabase) {
        sourceDb.rawQuery("PRAGMA wal_checkpoint(FULL);", null).use { cursor ->
            if (cursor.moveToFirst()) {
                val busy = cursor.getInt(0)
                val logFrames = cursor.getInt(1)
                val checkpointedFrames = cursor.getInt(2)
                if (busy != 0 || checkpointedFrames < logFrames) {
                    Log.w(
                        LOG_TAG,
                        "WAL checkpoint incomplete (busy=$busy, log=$logFrames, checkpointed=$checkpointedFrames); " +
                            "continuing export on same connection.",
                    )
                }
            }
        }
    }

    override fun verifyPlaintext(
        file: File,
        expectedUserVersion: Int,
    ) {
        check(DatabaseDecryptionMigrator.isPlaintextSqlite(file)) {
            "Exported database does not start with the SQLite format header"
        }
        val db =
            FrameworkSQLiteDatabase.openDatabase(
                file.absolutePath,
                null,
                FrameworkSQLiteDatabase.OPEN_READONLY,
            )
        try {
            db.rawQuery("PRAGMA quick_check;", null).use { cursor ->
                val result = if (cursor.moveToFirst()) cursor.getString(0) else null
                check(result.equals("ok", ignoreCase = true)) {
                    "Exported plaintext database failed PRAGMA quick_check: $result"
                }
            }
            db.rawQuery("PRAGMA user_version;", null).use { cursor ->
                val version = if (cursor.moveToFirst()) cursor.getInt(0) else 0
                check(version > 0) {
                    "Exported plaintext database has invalid user_version: $version"
                }
                check(version == expectedUserVersion) {
                    "Exported plaintext database user_version ($version) != source ($expectedUserVersion)"
                }
            }
        } finally {
            db.close()
        }
    }
}
