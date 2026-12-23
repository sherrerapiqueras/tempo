package com.mandrecode.tempo.core.data.local.security

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import net.zetetic.database.sqlcipher.SQLiteNotADatabaseException
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DatabaseDecryptionMigratorTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val dbName = "tempo_database"

    private fun dbFile(): File = File(tempFolder.root, dbName)

    private fun plaintextBytes(payload: String = "plaintext-payload"): ByteArray =
        DatabaseDecryptionMigrator.SQLITE_HEADER + payload.toByteArray(Charsets.US_ASCII)

    private fun encryptedBytes(payload: String = "encrypted-bytes-not-sqlite-header"): ByteArray {
        val bytes = payload.toByteArray(Charsets.US_ASCII)
        return bytes
    }

    @Test
    fun isPlaintextSqlite_returnsTrueOnlyForValid16ByteSqliteHeader() {
        val valid = tempFolder.newFile("valid.db").apply { writeBytes(plaintextBytes()) }
        val wrongLastByte =
            tempFolder.newFile("space.db").apply {
                writeBytes("SQLite format 3 ".toByteArray(Charsets.US_ASCII) + ByteArray(8))
            }
        val tooShort = tempFolder.newFile("short.db").apply { writeBytes(ByteArray(15)) }
        val missing = File(tempFolder.root, "missing.db")
        val directory = tempFolder.newFolder("dir.db")

        assertThat(DatabaseDecryptionMigrator.isPlaintextSqlite(valid)).isTrue()
        assertThat(DatabaseDecryptionMigrator.isPlaintextSqlite(wrongLastByte)).isFalse()
        assertThat(DatabaseDecryptionMigrator.isPlaintextSqlite(tooShort)).isFalse()
        assertThat(DatabaseDecryptionMigrator.isPlaintextSqlite(missing)).isFalse()
        assertThat(DatabaseDecryptionMigrator.isPlaintextSqlite(directory)).isFalse()
    }

    @Test
    fun candidateKdfIters_prioritizesRecordedMarker() {
        assertThat(DatabaseDecryptionMigrator.candidateKdfIters(SqlCipherKdfIter.LEGACY))
            .containsExactly(SqlCipherKdfIter.LEGACY, SqlCipherKdfIter.CURRENT)
            .inOrder()
        assertThat(DatabaseDecryptionMigrator.candidateKdfIters(SqlCipherKdfIter.CURRENT))
            .containsExactly(SqlCipherKdfIter.CURRENT, SqlCipherKdfIter.LEGACY)
            .inOrder()
        assertThat(DatabaseDecryptionMigrator.candidateKdfIters(null))
            .containsExactly(SqlCipherKdfIter.CURRENT, SqlCipherKdfIter.LEGACY)
            .inOrder()
    }

    @Test
    fun migrateIfNeeded_freshInstall_skipsSqlCipherAndKeystore() =
        runTest {
            val provider = FakeDbPassphraseProvider()
            val ops = FakeDecryptionOps()
            val migrator = migrator(provider, ops)

            migrator.migrateIfNeeded(dbName)

            assertThat(ops.loadSqlCipherCalls).isEqualTo(0)
            assertThat(provider.getExistingCalls).isEqualTo(0)
            assertThat(provider.getOrCreateCalls).isEqualTo(0)
            assertThat(provider.clearCalls).isEqualTo(0)
        }

    @Test
    fun migrateIfNeeded_alreadyPlaintextDatabase_skipsSqlCipherAndKeystore() =
        runTest {
            dbFile().writeBytes(plaintextBytes())
            val provider = FakeDbPassphraseProvider()
            val ops = FakeDecryptionOps()
            val migrator = migrator(provider, ops)

            migrator.migrateIfNeeded(dbName)

            assertThat(ops.loadSqlCipherCalls).isEqualTo(0)
            assertThat(provider.getExistingCalls).isEqualTo(0)
            assertThat(provider.getOrCreateCalls).isEqualTo(0)
            assertThat(provider.clearCalls).isEqualTo(0)
        }

    @Test
    fun migrateIfNeeded_encryptedDatabase_exportsVerifiesSwapsAndCleansUp() =
        runTest {
            dbFile().writeBytes(encryptedBytes())
            val wal = File(tempFolder.root, "$dbName-wal").apply { writeText("old-wal") }
            val shm = File(tempFolder.root, "$dbName-shm").apply { writeText("old-shm") }
            val journal = File(tempFolder.root, "$dbName-journal").apply { writeText("old-journal") }
            val staleTemp = DatabaseDecryptionMigrator.plainTempFileFor(dbFile()).apply { writeText("stale") }
            val staleTempWal = File(tempFolder.root, "${staleTemp.name}-wal").apply { writeText("stale-wal") }
            val provider = FakeDbPassphraseProvider()
            val ops =
                FakeDecryptionOps(
                    marker = SqlCipherKdfIter.CURRENT,
                    exportHandler = { _, target, _, kdfIter ->
                        assertThat(staleTemp.exists()).isFalse()
                        assertThat(staleTempWal.exists()).isFalse()
                        assertThat(kdfIter).isEqualTo(SqlCipherKdfIter.CURRENT)
                        target.writeBytes(plaintextBytes("migrated-data"))
                        17
                    },
                )

            migrator(provider, ops).migrateIfNeeded(dbName)

            assertThat(provider.getExistingCalls).isEqualTo(1)
            assertThat(provider.getOrCreateCalls).isEqualTo(0)
            assertThat(ops.loadSqlCipherCalls).isEqualTo(1)
            assertThat(ops.verifiedUserVersion).isEqualTo(17)
            assertThat(ops.clearMarkerCalls).isEqualTo(1)
            assertThat(provider.clearCalls).isEqualTo(1)
            assertThat(dbFile().readBytes()).isEqualTo(plaintextBytes("migrated-data"))
            assertThat(wal.exists()).isFalse()
            assertThat(shm.exists()).isFalse()
            assertThat(journal.exists()).isFalse()
            assertThat(DatabaseDecryptionMigrator.plainTempFileFor(dbFile()).exists()).isFalse()
            assertThat(DatabaseDecryptionMigrator.plainBackupFileFor(dbFile()).exists()).isFalse()
        }

    @Test
    fun migrateIfNeeded_fallsBackToLegacyKdfIterWhenCurrentFails() =
        runTest {
            dbFile().writeBytes(encryptedBytes())
            val provider = FakeDbPassphraseProvider()
            val ops =
                FakeDecryptionOps(
                    marker = SqlCipherKdfIter.CURRENT,
                    probeHandler = { _, _, kdfIter ->
                        if (kdfIter == SqlCipherKdfIter.CURRENT) {
                            throw SQLiteNotADatabaseException("wrong kdf_iter")
                        }
                    },
                    exportHandler = { _, target, _, kdfIter ->
                        assertThat(kdfIter).isEqualTo(SqlCipherKdfIter.LEGACY)
                        target.writeBytes(plaintextBytes("legacy-migrated"))
                        17
                    },
                )

            migrator(provider, ops).migrateIfNeeded(dbName)

            assertThat(ops.probedKdfIters)
                .containsExactly(SqlCipherKdfIter.CURRENT, SqlCipherKdfIter.LEGACY)
                .inOrder()
            assertThat(ops.attemptedKdfIters).containsExactly(SqlCipherKdfIter.LEGACY)
            assertThat(dbFile().readBytes()).isEqualTo(plaintextBytes("legacy-migrated"))
        }

    @Test
    fun migrateIfNeeded_missingKey_throwsUnrecoverableWithoutLoadingSqlCipherOrModifyingDb() =
        runTest {
            val original = encryptedBytes()
            dbFile().writeBytes(original)
            val provider = FakeDbPassphraseProvider(passphrase = null)
            val ops = FakeDecryptionOps()

            val thrown =
                runCatching { migrator(provider, ops).migrateIfNeeded(dbName) }
                    .exceptionOrNull()

            assertThat(thrown).isInstanceOf(UnrecoverableDatabaseKeyException::class.java)
            assertThat(ops.loadSqlCipherCalls).isEqualTo(0)
            assertThat(provider.getOrCreateCalls).isEqualTo(0)
            assertThat(dbFile().readBytes()).isEqualTo(original)
        }

    @Test
    fun migrateIfNeeded_cleanupFailureAfterSwap_doesNotFailMigration() =
        runTest {
            dbFile().writeBytes(encryptedBytes())
            val provider = FakeDbPassphraseProvider(clearFailure = IllegalStateException("keystore busy"))
            val ops =
                FakeDecryptionOps(
                    clearMarkerFailure = IllegalStateException("prefs write failed"),
                    exportHandler = { _, target, _, _ ->
                        target.writeBytes(plaintextBytes("safe-data"))
                        17
                    },
                )

            migrator(provider, ops).migrateIfNeeded(dbName)

            assertThat(dbFile().readBytes()).isEqualTo(plaintextBytes("safe-data"))
            assertThat(ops.clearMarkerCalls).isEqualTo(1)
            assertThat(provider.clearCalls).isEqualTo(1)
        }

    @Test
    fun migrateIfNeeded_verifyFailure_deletesTempAndLeavesOriginalIntact() =
        runTest {
            val original = encryptedBytes()
            dbFile().writeBytes(original)
            val provider = FakeDbPassphraseProvider()
            val ops =
                FakeDecryptionOps(
                    exportHandler = { _, target, _, _ ->
                        target.writeBytes(plaintextBytes("bad-temp"))
                        17
                    },
                    verifyFailure = IllegalStateException("quick_check failed"),
                )

            val thrown =
                runCatching { migrator(provider, ops).migrateIfNeeded(dbName) }
                    .exceptionOrNull()

            assertThat(thrown).isInstanceOf(IllegalStateException::class.java)
            assertThat(dbFile().readBytes()).isEqualTo(original)
            assertThat(DatabaseDecryptionMigrator.plainTempFileFor(dbFile()).exists()).isFalse()
            assertThat(ops.clearMarkerCalls).isEqualTo(0)
            assertThat(provider.clearCalls).isEqualTo(0)
        }

    @Test
    fun migrateIfNeeded_restoresPlainBackupWhenPrimaryDbMissing() =
        runTest {
            val backup =
                DatabaseDecryptionMigrator.plainBackupFileFor(dbFile()).apply {
                    writeBytes(plaintextBytes("recovered-plain"))
                }
            val provider = FakeDbPassphraseProvider()
            val ops = FakeDecryptionOps()

            migrator(provider, ops).migrateIfNeeded(dbName)

            assertThat(dbFile().readBytes()).isEqualTo(plaintextBytes("recovered-plain"))
            assertThat(backup.exists()).isFalse()
            assertThat(ops.loadSqlCipherCalls).isEqualTo(0)
        }

    @Test
    fun migrateIfNeeded_restoresLegacyBackupsWhenPrimaryDbMissing() =
        runTest {
            val legacyBackup =
                DatabaseDecryptionMigrator.legacyPlaintextBackupFileFor(dbFile()).apply {
                    writeBytes(plaintextBytes("recovered-legacy-plaintext"))
                }
            val provider = FakeDbPassphraseProvider()
            val ops = FakeDecryptionOps()

            migrator(provider, ops).migrateIfNeeded(dbName)

            assertThat(dbFile().readBytes()).isEqualTo(plaintextBytes("recovered-legacy-plaintext"))
            assertThat(legacyBackup.exists()).isFalse()
            assertThat(ops.loadSqlCipherCalls).isEqualTo(0)
        }

    @Test
    fun migrateIfNeeded_cleansLeftoverBackupAndSidecarsWhenPrimaryDbAlreadyPlaintext() =
        runTest {
            dbFile().writeBytes(plaintextBytes("already-swapped"))
            val backup = DatabaseDecryptionMigrator.plainBackupFileFor(dbFile()).apply { writeBytes(encryptedBytes()) }
            val legacyPlain =
                DatabaseDecryptionMigrator.legacyPlaintextBackupFileFor(dbFile()).apply {
                    writeBytes(plaintextBytes("stale-legacy-plain"))
                }
            val legacyRekey =
                DatabaseDecryptionMigrator.legacyRekeyBackupFileFor(dbFile()).apply {
                    writeBytes(encryptedBytes())
                }
            val legacyRekeyNew =
                File(tempFolder.root, "$dbName${DatabaseDecryptionMigrator.LEGACY_REKEY_NEW_SUFFIX}")
                    .apply { writeBytes(encryptedBytes()) }
            val legacyNew =
                File(tempFolder.root, "$dbName${DatabaseDecryptionMigrator.LEGACY_ENCRYPTED_NEW_SUFFIX}")
                    .apply { writeBytes(encryptedBytes()) }
            val staleWal = File(tempFolder.root, "$dbName-wal").apply { writeText("stale") }
            val staleShm = File(tempFolder.root, "$dbName-shm").apply { writeText("stale") }
            val staleJournal = File(tempFolder.root, "$dbName-journal").apply { writeText("stale") }
            val provider = FakeDbPassphraseProvider()
            val ops = FakeDecryptionOps()

            migrator(provider, ops).migrateIfNeeded(dbName)

            assertThat(backup.exists()).isFalse()
            assertThat(legacyPlain.exists()).isFalse()
            assertThat(legacyRekey.exists()).isFalse()
            assertThat(legacyRekeyNew.exists()).isFalse()
            assertThat(legacyNew.exists()).isFalse()
            assertThat(staleWal.exists()).isFalse()
            assertThat(staleShm.exists()).isFalse()
            assertThat(staleJournal.exists()).isFalse()
            assertThat(ops.loadSqlCipherCalls).isEqualTo(0)
            assertThat(provider.getExistingCalls).isEqualTo(0)
        }

    @Test
    fun migrateIfNeeded_zerosPassphraseAndDoesNotFallbackWhenExportFailsAfterProbe() =
        runTest {
            dbFile().writeBytes(encryptedBytes())
            val secret = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
            val provider = FakeDbPassphraseProvider(passphrase = secret)
            val ops =
                FakeDecryptionOps(
                    marker = SqlCipherKdfIter.CURRENT,
                    exportHandler = { _, _, _, _ ->
                        throw SQLiteNotADatabaseException("export error after valid probe")
                    },
                )

            val thrown =
                runCatching { migrator(provider, ops).migrateIfNeeded(dbName) }
                    .exceptionOrNull()

            assertThat(thrown).isInstanceOf(SQLiteNotADatabaseException::class.java)
            assertThat(ops.probedKdfIters).containsExactly(SqlCipherKdfIter.CURRENT)
            assertThat(ops.attemptedKdfIters).containsExactly(SqlCipherKdfIter.CURRENT)
            assertThat(secret.all { it == 0.toByte() }).isTrue()
        }

    @Test
    fun migrateIfNeeded_allKdfItersFail_rethrowsSqlCipherErrorAndCleansTemp() =
        runTest {
            val original = encryptedBytes()
            dbFile().writeBytes(original)
            val provider = FakeDbPassphraseProvider()
            val ops =
                FakeDecryptionOps(
                    probeHandler = { _, _, _ -> throw SQLiteNotADatabaseException("wrong passphrase") },
                )

            val thrown =
                runCatching { migrator(provider, ops).migrateIfNeeded(dbName) }
                    .exceptionOrNull()

            assertThat(thrown).isInstanceOf(SQLiteNotADatabaseException::class.java)
            assertThat(ops.probedKdfIters)
                .containsExactly(SqlCipherKdfIter.CURRENT, SqlCipherKdfIter.LEGACY)
                .inOrder()
            assertThat(ops.attemptedKdfIters).isEmpty()
            assertThat(dbFile().readBytes()).isEqualTo(original)
            assertThat(DatabaseDecryptionMigrator.plainTempFileFor(dbFile()).exists()).isFalse()
        }

    @Test
    fun migrateIfNeeded_zeroByteDatabase_entersEncryptedPathWithoutWiping() =
        runTest {
            dbFile().createNewFile()
            val provider = FakeDbPassphraseProvider()
            val ops =
                FakeDecryptionOps(
                    probeHandler = { _, _, _ -> throw SQLiteNotADatabaseException("empty db") },
                )

            val thrown =
                runCatching { migrator(provider, ops).migrateIfNeeded(dbName) }
                    .exceptionOrNull()

            assertThat(thrown).isInstanceOf(SQLiteNotADatabaseException::class.java)
            assertThat(dbFile().exists()).isTrue()
        }

    private fun migrator(
        provider: DbPassphraseProvider,
        ops: DatabaseDecryptionOps,
    ): DatabaseDecryptionMigrator =
        DatabaseDecryptionMigrator(
            databasePathProvider = { name -> File(tempFolder.root, name) },
            passphraseProvider = provider,
            ops = ops,
        )

    private class FakeDecryptionOps(
        private val marker: Int? = null,
        private val clearMarkerFailure: Throwable? = null,
        private val verifyFailure: Throwable? = null,
        private val probeHandler: (File, ByteArray, Int) -> Unit = { _, _, _ -> },
        private val exportHandler: (File, File, ByteArray, Int) -> Int = { _, _, _, _ -> 17 },
    ) : DatabaseDecryptionOps {
        var loadSqlCipherCalls: Int = 0
            private set
        var clearMarkerCalls: Int = 0
            private set
        var verifiedUserVersion: Int? = null
            private set
        val probedKdfIters = mutableListOf<Int>()
        val attemptedKdfIters = mutableListOf<Int>()

        override fun loadSqlCipher() {
            loadSqlCipherCalls++
        }

        override fun readKdfIterMarker(): Int? = marker

        override fun clearKdfIterMarker() {
            clearMarkerCalls++
            clearMarkerFailure?.let { throw it }
        }

        override fun probeKdfIter(
            source: File,
            passphrase: ByteArray,
            kdfIter: Int,
        ) {
            probedKdfIters += kdfIter
            probeHandler(source, passphrase, kdfIter)
        }

        override fun exportToPlaintext(
            source: File,
            target: File,
            passphrase: ByteArray,
            kdfIter: Int,
        ): Int {
            attemptedKdfIters += kdfIter
            return exportHandler(source, target, passphrase, kdfIter)
        }

        override fun verifyPlaintext(
            file: File,
            expectedUserVersion: Int,
        ) {
            verifyFailure?.let { throw it }
            verifiedUserVersion = expectedUserVersion
        }
    }
}
