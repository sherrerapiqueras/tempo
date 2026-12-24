package com.mandrecode.tempo.core.data.local.security

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.entity.CategoryEntity
import com.mandrecode.tempo.core.data.entity.TaskEntity
import com.mandrecode.tempo.core.data.local.TempoDatabase
import kotlinx.coroutines.test.runTest
import net.zetetic.database.sqlcipher.SQLiteNotADatabaseException
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.SecureRandom
import android.database.sqlite.SQLiteDatabase as FrameworkSQLiteDatabase
import net.zetetic.database.sqlcipher.SQLiteDatabase as CipherSQLiteDatabase

@RunWith(AndroidJUnit4::class)
class DatabaseDecryptionMigratorInstrumentedTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val dbName = "decryption_migrator_test_db"
    private val passphrase = ByteArray(32).also { SecureRandom().nextBytes(it) }
    private var openRoomDb: TempoDatabase? = null

    private fun dbFile(): File = context.getDatabasePath(dbName)

    private fun plainTempFile() = DatabaseDecryptionMigrator.plainTempFileFor(dbFile())

    private fun plainBackupFile() = DatabaseDecryptionMigrator.plainBackupFileFor(dbFile())

    @Before
    fun setUp() {
        // TempoApp no longer loads SQLCipher eagerly; test fixtures seed encrypted DBs directly.
        System.loadLibrary("sqlcipher")
        deleteArtifacts()
    }

    @After
    fun tearDown() {
        openRoomDb?.close()
        openRoomDb = null
        deleteArtifacts()
    }

    private fun deleteArtifacts() {
        SqlCipherFileSwap.deleteWithSidecars(dbFile())
        SqlCipherFileSwap.deleteWithSidecars(plainTempFile())
        SqlCipherFileSwap.deleteWithSidecars(plainBackupFile())
        DbKdfIterMarker.clear(context)
    }

    private fun migratorWith(provider: DbPassphraseProvider): DatabaseDecryptionMigrator = DatabaseDecryptionMigrator(context, provider)

    private suspend fun seedEncryptedTempoDatabase(
        kdfIter: Int,
        categoryName: String,
        taskTitle: String,
    ) {
        val encrypted =
            TempoDatabase
                .configure(
                    Room
                        .databaseBuilder(context, TempoDatabase::class.java, dbName)
                        .openHelperFactory(
                            SupportOpenHelperFactory(
                                passphrase,
                                SqlCipherKdfIter.hookFor(kdfIter),
                                false,
                            ),
                        ),
                    context,
                    allowDestructiveDowngrade = false,
                ).build()
        val categoryId =
            encrypted.categoryDao().insertCategory(CategoryEntity(name = categoryName, sortOrder = 1))
        encrypted.taskDao().insertTask(
            TaskEntity(
                categoryId = categoryId,
                title = taskTitle,
                description = "Migrated description",
            ),
        )
        // Flush and close cleanly so Room writes full schema & rows before migration test.
        encrypted.close()
        DbKdfIterMarker.write(context, kdfIter)
    }

    private fun openPlainRoomDatabase(): TempoDatabase =
        TempoDatabase
            .configure(
                Room.databaseBuilder(context, TempoDatabase::class.java, dbName),
                context,
                allowDestructiveDowngrade = false,
            ).build()
            .also { openRoomDb = it }

    private fun assertReadableByStandardSqlite(expectedVersion: Int) {
        assertThat(DatabaseDecryptionMigrator.isPlaintextSqlite(dbFile())).isTrue()
        FrameworkSQLiteDatabase
            .openDatabase(dbFile().absolutePath, null, FrameworkSQLiteDatabase.OPEN_READONLY)
            .use { raw ->
                assertThat(raw.version).isEqualTo(expectedVersion)
                raw.rawQuery("PRAGMA quick_check;", null).use { cursor ->
                    assertThat(cursor.moveToFirst()).isTrue()
                    assertThat(cursor.getString(0)).isEqualTo("ok")
                }
            }
    }

    @Test
    fun migrateIfNeeded_currentKdfIterEncryptedDb_migratesLosslesslyToTempoDatabase() =
        runTest {
            seedEncryptedTempoDatabase(
                kdfIter = SqlCipherKdfIter.CURRENT,
                categoryName = "Current Work",
                taskTitle = "Survives CURRENT migration",
            )
            assertThat(DatabaseDecryptionMigrator.isPlaintextSqlite(dbFile())).isFalse()
            val provider = FakeTestPassphraseProvider(passphrase)

            migratorWith(provider).migrateIfNeeded(dbName)

            assertReadableByStandardSqlite(expectedVersion = 17)
            assertThat(provider.clearCalls).isEqualTo(1)
            assertThat(DbKdfIterMarker.readOrNull(context)).isNull()
            assertThat(plainTempFile().exists()).isFalse()
            assertThat(plainBackupFile().exists()).isFalse()

            val plain = openPlainRoomDatabase()
            assertThat(plain.categoryDao().getAllCategoriesSync().map { it.name }).contains("Current Work")
            assertThat(plain.taskDao().getAllTasksSync().map { it.title })
                .containsExactly("Survives CURRENT migration")
        }

    @Test
    fun migrateIfNeeded_legacyKdfIterEncryptedDb_migratesLosslesslyEvenWithStaleMarker() =
        runTest {
            seedEncryptedTempoDatabase(
                kdfIter = SqlCipherKdfIter.LEGACY,
                categoryName = "Legacy Personal",
                taskTitle = "Survives LEGACY migration",
            )
            // Simulate a stale marker pointing at CURRENT to prove fallback works.
            DbKdfIterMarker.write(context, SqlCipherKdfIter.CURRENT)
            val provider = FakeTestPassphraseProvider(passphrase)

            migratorWith(provider).migrateIfNeeded(dbName)

            assertReadableByStandardSqlite(expectedVersion = 17)
            assertThat(DbKdfIterMarker.readOrNull(context)).isNull()

            val plain = openPlainRoomDatabase()
            assertThat(plain.categoryDao().getAllCategoriesSync().map { it.name }).contains("Legacy Personal")
            assertThat(plain.taskDao().getAllTasksSync().map { it.title })
                .containsExactly("Survives LEGACY migration")
        }

    @Test
    fun migrateIfNeeded_cleansUpStalePlainTempFileAndSidecars() =
        runTest {
            seedEncryptedTempoDatabase(
                kdfIter = SqlCipherKdfIter.CURRENT,
                categoryName = "Work",
                taskTitle = "Stale temp cleanup",
            )
            plainTempFile().writeText("partial leftover temp db")
            File(dbFile().parentFile, "${plainTempFile().name}-wal").writeText("stale wal")
            File(dbFile().parentFile, "${plainTempFile().name}-shm").writeText("stale shm")
            File(dbFile().parentFile, "${plainTempFile().name}-journal").writeText("stale journal")

            migratorWith(FakeTestPassphraseProvider(passphrase)).migrateIfNeeded(dbName)

            assertReadableByStandardSqlite(expectedVersion = 17)
            assertThat(plainTempFile().exists()).isFalse()
            assertThat(File(dbFile().parentFile, "${plainTempFile().name}-wal").exists()).isFalse()
            assertThat(File(dbFile().parentFile, "${plainTempFile().name}-shm").exists()).isFalse()
            assertThat(File(dbFile().parentFile, "${plainTempFile().name}-journal").exists()).isFalse()
        }

    @Test
    fun migrateIfNeeded_secondRunOnPlaintextDb_isSafeNoOpWithoutTouchingKeystore() =
        runTest {
            seedEncryptedTempoDatabase(
                kdfIter = SqlCipherKdfIter.CURRENT,
                categoryName = "Repeat",
                taskTitle = "Idempotent row",
            )
            migratorWith(FakeTestPassphraseProvider(passphrase)).migrateIfNeeded(dbName)

            val missingProvider = FakeTestPassphraseProvider(passphrase = null)
            migratorWith(missingProvider).migrateIfNeeded(dbName)

            assertThat(missingProvider.getExistingCalls).isEqualTo(0)
            assertThat(missingProvider.getOrCreateCalls).isEqualTo(0)
            val plain = openPlainRoomDatabase()
            assertThat(plain.taskDao().getAllTasksSync().map { it.title }).containsExactly("Idempotent row")
        }

    @Test
    fun migrateIfNeeded_wrongKey_failsLoudlyAndLeavesOriginalEncryptedDbIntact() =
        runTest {
            seedEncryptedTempoDatabase(
                kdfIter = SqlCipherKdfIter.CURRENT,
                categoryName = "Protected",
                taskTitle = "Must not be overwritten",
            )
            val wrongPassphrase = ByteArray(32).also { SecureRandom().nextBytes(it) }

            val thrown =
                runCatching { migratorWith(FakeTestPassphraseProvider(wrongPassphrase)).migrateIfNeeded(dbName) }
                    .exceptionOrNull()

            assertThat(thrown).isInstanceOf(SQLiteNotADatabaseException::class.java)
            assertThat(DatabaseDecryptionMigrator.isPlaintextSqlite(dbFile())).isFalse()
            assertThat(plainTempFile().exists()).isFalse()

            // Original encrypted DB is still readable with the real passphrase.
            val checkDb =
                CipherSQLiteDatabase.openDatabase(
                    dbFile().absolutePath,
                    passphrase,
                    null,
                    CipherSQLiteDatabase.OPEN_READONLY,
                    SqlCipherKdfIter.hookFor(SqlCipherKdfIter.CURRENT),
                )
            checkDb.use { db ->
                db.rawQuery("SELECT title FROM tasks", null).use { cursor ->
                    assertThat(cursor.moveToFirst()).isTrue()
                    assertThat(cursor.getString(0)).isEqualTo("Must not be overwritten")
                }
            }
        }

    @Test
    fun migrateIfNeeded_missingKey_throwsUnrecoverableWithoutOverwritingDb() =
        runTest {
            seedEncryptedTempoDatabase(
                kdfIter = SqlCipherKdfIter.CURRENT,
                categoryName = "Protected",
                taskTitle = "Key missing",
            )
            val missingProvider = FakeTestPassphraseProvider(passphrase = null)

            val thrown =
                runCatching { migratorWith(missingProvider).migrateIfNeeded(dbName) }
                    .exceptionOrNull()

            assertThat(thrown).isInstanceOf(UnrecoverableDatabaseKeyException::class.java)
            assertThat(missingProvider.getOrCreateCalls).isEqualTo(0)
            assertThat(DatabaseDecryptionMigrator.isPlaintextSqlite(dbFile())).isFalse()
        }

    @Test
    fun migrateIfNeeded_recoversEncryptedBackupWhenInterruptedBetweenSwapRenames() =
        runTest {
            seedEncryptedTempoDatabase(
                kdfIter = SqlCipherKdfIter.CURRENT,
                categoryName = "Recovered",
                taskTitle = "Survives interrupted swap",
            )
            assertThat(dbFile().renameTo(plainBackupFile())).isTrue()
            assertThat(dbFile().exists()).isFalse()

            migratorWith(FakeTestPassphraseProvider(passphrase)).migrateIfNeeded(dbName)

            assertReadableByStandardSqlite(expectedVersion = 17)
            assertThat(plainBackupFile().exists()).isFalse()
            val plain = openPlainRoomDatabase()
            assertThat(plain.taskDao().getAllTasksSync().map { it.title })
                .containsExactly("Survives interrupted swap")
        }

    @Test
    fun migrateIfNeeded_preservesUncheckpointedWalRows() =
        runTest {
            seedEncryptedTempoDatabase(
                kdfIter = SqlCipherKdfIter.CURRENT,
                categoryName = "WAL",
                taskTitle = "Committed before WAL write",
            )
            val walDb =
                CipherSQLiteDatabase.openDatabase(
                    dbFile().absolutePath,
                    passphrase,
                    null,
                    CipherSQLiteDatabase.OPEN_READWRITE,
                    SqlCipherKdfIter.hookFor(SqlCipherKdfIter.CURRENT),
                )
            walDb.rawQuery("PRAGMA journal_mode=WAL;", null).use { it.moveToFirst() }
            walDb.rawQuery("PRAGMA wal_autocheckpoint=0;", null).use { it.moveToFirst() }
            walDb.execSQL(
                "INSERT INTO tasks (categoryId, title, description, isCompleted, priority, " +
                    "periodicity, periodicityInterval, sortOrder, uid, createdAt, updatedAt) " +
                    "VALUES (1, 'Lives in WAL', '', 0, NULL, NULL, 1, 0, 'wal-uid-1', 1, 1)",
            )
            // Keep WAL file populated without closing cleanly via Room.
            walDb.close()

            migratorWith(FakeTestPassphraseProvider(passphrase)).migrateIfNeeded(dbName)

            assertReadableByStandardSqlite(expectedVersion = 17)
            val plain = openPlainRoomDatabase()
            assertThat(plain.taskDao().getAllTasksSync().map { it.title })
                .containsAtLeast("Committed before WAL write", "Lives in WAL")
        }

    private class FakeTestPassphraseProvider(
        private val passphrase: ByteArray?,
    ) : DbPassphraseProvider {
        var getOrCreateCalls: Int = 0
            private set
        var getExistingCalls: Int = 0
            private set
        var clearCalls: Int = 0
            private set

        override suspend fun getOrCreatePassphrase(): ByteArray {
            getOrCreateCalls++
            return passphrase ?: throw UnrecoverableDatabaseKeyException("Missing passphrase")
        }

        override suspend fun getExistingPassphrase(): ByteArray {
            getExistingCalls++
            return passphrase ?: throw UnrecoverableDatabaseKeyException("Missing passphrase")
        }

        override suspend fun clearPassphrase() {
            clearCalls++
        }
    }
}
