package com.mandrecode.tempo.features.backup.data.repository

import androidx.room.withTransaction
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.entity.CategoryEntity
import com.mandrecode.tempo.core.data.entity.HabitChainEntity
import com.mandrecode.tempo.core.data.entity.HabitChainMemberEntity
import com.mandrecode.tempo.core.data.entity.HabitEntity
import com.mandrecode.tempo.core.data.entity.SavedSessionEntity
import com.mandrecode.tempo.core.data.entity.TaskEntity
import com.mandrecode.tempo.core.data.entity.TaskSectionEntity
import com.mandrecode.tempo.core.domain.model.DEFAULT_INBOX_UID
import com.mandrecode.tempo.core.domain.model.DayOfWeek
import com.mandrecode.tempo.core.domain.model.Periodicity
import com.mandrecode.tempo.core.domain.model.Priority
import com.mandrecode.tempo.features.backup.data.mapper.toDto
import com.mandrecode.tempo.features.backup.domain.model.BackupInspection
import com.mandrecode.tempo.features.backup.domain.model.ImportMode
import com.mandrecode.tempo.features.backup.domain.model.ImportOutcome
import com.mandrecode.tempo.features.focus.domain.model.SavedSession
import com.mandrecode.tempo.infrastructure.security.BackupEncryptionService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.encodeToString
import org.junit.Test

class BackupRepositoryImplTest : BackupRepositoryTestBase() {
    @Test
    fun `newer schema version is rejected without touching the database`() =
        runTest {
            val outcome =
                repository.importFromJson(
                    encryptedJsonOf("""{"schemaVersion":99}"""),
                    ImportMode.MERGE,
                    testPassphrase,
                )

            assertThat(outcome)
                .isEqualTo(ImportOutcome.UnsupportedVersion(fileVersion = 99, maxSupported = BACKUP_SCHEMA_VERSION))
            coVerify(exactly = 0) { taskDao.insertTask(any()) }
            coVerify(exactly = 0) { taskDao.deleteAllTasks() }
        }

    @Test
    fun `non-json content is reported as corrupt`() =
        runTest {
            assertThat(repository.importFromJson("definitely not json", ImportMode.MERGE))
                .isEqualTo(ImportOutcome.CorruptFile)
        }

    @Test
    fun `schema version below 1 is reported as corrupt`() =
        runTest {
            val outcome =
                repository.importFromJson(
                    encryptedJsonOf("""{"schemaVersion":0}"""),
                    ImportMode.REPLACE,
                    testPassphrase,
                )

            assertThat(outcome).isEqualTo(ImportOutcome.CorruptFile)
            coVerify(exactly = 0) { taskDao.deleteAllTasks() }
        }

    @Test
    fun `payload with missing schema version is reported as corrupt`() =
        runTest {
            val outcome =
                repository.importFromJson(encryptedJsonOf("""{"foo":1}"""), ImportMode.MERGE, testPassphrase)

            assertThat(outcome).isEqualTo(ImportOutcome.CorruptFile)
        }

    @Test
    fun `payload with unknown enum value is reported as corrupt`() =
        runTest {
            val json =
                """
                {"schemaVersion":1,"categories":[{"id":1,"name":"Work"}],
                 "tasks":[{"id":1,"title":"T","categoryId":1,"priority":"BANANAS"}]}
                """.trimIndent()

            val outcome = repository.importFromJson(encryptedJsonOf(json), ImportMode.MERGE, testPassphrase)

            assertThat(outcome).isEqualTo(ImportOutcome.CorruptFile)
        }

    @Test
    fun `payload failing referential validation leaves the database untouched`() =
        runTest {
            val json =
                """
                {"schemaVersion":1,"categories":[],
                 "tasks":[{"id":1,"title":"Orphan","categoryId":42}]}
                """.trimIndent()

            val outcome = repository.importFromJson(encryptedJsonOf(json), ImportMode.REPLACE, testPassphrase)

            assertThat(outcome).isInstanceOf(ImportOutcome.ValidationFailed::class.java)
            coVerify(exactly = 0) { taskDao.deleteAllTasks() }
            coVerify(exactly = 0) { taskDao.insertTask(any()) }
        }

    @Test
    fun `merging an export of the same data inserts nothing`() =
        runTest {
            stubLocalData()
            val json = repository.exportJson()

            assertThat(repository.inspectBackup(json)).isEqualTo(BackupInspection.ValidPlaintext)
            val outcome = repository.importFromJson(json, ImportMode.MERGE) as ImportOutcome.Success

            assertThat(outcome.summary.totalImported).isEqualTo(0)
            assertThat(outcome.summary.totalConflicts).isEqualTo(0)
            assertThat(outcome.summary.totalSkipped).isEqualTo(5)
            coVerify(exactly = 0) { taskDao.insertTask(any()) }
            coVerify(exactly = 0) { categoryDao.insertCategory(any()) }
            coVerify(exactly = 0) { habitDao.insertHabit(any()) }
            coVerify(exactly = 0) { habitChainDao.insertHabitChain(any()) }
            coVerify(exactly = 0) { sectionDao.insertSection(any()) }
        }

    @Test
    fun `export then replace-import restores identical rows`() =
        runTest {
            stubLocalData()
            val json = repository.exportJson()

            val insertedCategories = mutableListOf<List<CategoryEntity>>()
            val insertedTasks = mutableListOf<List<TaskEntity>>()
            val insertedHabits = mutableListOf<List<HabitEntity>>()
            val insertedChains = mutableListOf<List<HabitChainEntity>>()
            val insertedMembers = mutableListOf<List<HabitChainMemberEntity>>()
            coEvery { categoryDao.insertCategories(capture(insertedCategories)) } returns emptyList()
            coEvery { taskDao.insertTasks(capture(insertedTasks)) } returns emptyList()
            coEvery { habitDao.insertHabits(capture(insertedHabits)) } returns emptyList()
            coEvery { habitChainDao.insertHabitChains(capture(insertedChains)) } returns emptyList()
            coEvery { memberDao.insertMembers(capture(insertedMembers)) } returns Unit

            val outcome = repository.importFromJson(json, ImportMode.REPLACE)

            assertThat(outcome).isInstanceOf(ImportOutcome.Success::class.java)
            coVerify { memberDao.deleteAllMembers() }
            coVerify { taskDao.deleteAllTasks() }
            coVerify { categoryDao.deleteAllCategories() }
            assertThat(insertedCategories.single()).containsExactlyElementsIn(localCategories())
            assertThat(insertedTasks.single()).containsExactlyElementsIn(localTasks())
            assertThat(insertedHabits.single()).containsExactlyElementsIn(localHabits())
            assertThat(insertedChains.single()).containsExactlyElementsIn(localChains())
            assertThat(insertedMembers.single()).containsExactlyElementsIn(localMembers())
            coVerify { sectionDao.deleteAll() }
            coVerify { sectionDao.insertSections(localSections()) }
        }

    @Test
    fun `frozen v1 fixture still imports both as plain json and legacy encrypted envelope`() =
        runTest {
            val plaintextJson = readFixture("/backup/v1-backup.json")
            val envelope = BackupEncryptionService().encrypt(plaintextJson, testPassphrase)
            val envelopeJson = testJsonFormat.encodeToString(envelope.toDto())
            val insertedTaskBatches = mutableListOf<List<TaskEntity>>()
            coEvery { taskDao.insertTasks(capture(insertedTaskBatches)) } returns emptyList()

            assertThat(repository.inspectBackup(envelopeJson)).isEqualTo(BackupInspection.Encrypted)
            assertThat(repository.inspectBackup(plaintextJson)).isEqualTo(BackupInspection.ValidPlaintext)

            val outcome =
                repository.importFromJson(envelopeJson, ImportMode.REPLACE, testPassphrase) as ImportOutcome.Success

            val insertedTasks = insertedTaskBatches.single()
            assertThat(outcome.summary.categories.imported).isEqualTo(2)
            assertThat(outcome.summary.tasks.imported).isEqualTo(2)
            assertThat(outcome.summary.habits.imported).isEqualTo(1)
            assertThat(outcome.summary.habitChains.imported).isEqualTo(1)
            val report = insertedTasks.first { it.title == "Report" }
            assertThat(report.priority).isEqualTo(Priority.HIGH)
            assertThat(report.periodicity).isEqualTo(Periodicity.WEEKLY)
            assertThat(report.reminderDate).isEqualTo(LocalDateTime(2026, 8, 1, 9, 0))
            assertThat(report.repeatDays).containsExactly(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY)
            val sub = insertedTasks.first { it.title == "Sub" }
            assertThat(sub.parentTaskId).isEqualTo(1L)
            // Written before sections existed (#61): everything lands unsectioned.
            assertThat(insertedTasks.map { it.sectionId }).containsExactly(null, null)
            coVerify(exactly = 0) { sectionDao.insertSection(any()) }
        }

    @Test
    fun `wrong passphrase on a legacy encrypted import is reported distinctly`() =
        runTest {
            val json = encryptedJsonOf("""{"schemaVersion":2,"categories":[]}""")

            val outcome = repository.importFromJson(json, ImportMode.MERGE, "wrong passphrase".toCharArray())

            assertThat(outcome).isEqualTo(ImportOutcome.WrongPassphrase)
        }

    @Test
    fun `encrypted envelope with malformed base64 fields is reported as corrupt, not thrown`() =
        runTest {
            // Well-formed JSON (right field names/types) but the base64 payloads are garbage —
            // must not crash the import, just report CorruptFile.
            val json =
                """
                {"encryptionVersion":1,"kdf":"PBKDF2WithHmacSHA256","iterations":200000,
                 "salt":"not-valid-base64!!!","iv":"also-not-base64!!!","ciphertext":"nope!!!"}
                """.trimIndent()

            val outcome = repository.importFromJson(json, ImportMode.MERGE, testPassphrase)

            assertThat(outcome).isEqualTo(ImportOutcome.CorruptFile)
        }

    @Test
    fun `envelope with an unsupported encryption version is not treated as an envelope`() =
        runTest {
            // A future, newer envelope version this build doesn't understand must fall back to
            // "not decryptable" rather than risk decrypting a payload laid out differently than
            // this code assumes.
            val json =
                """
                {"encryptionVersion":2,"kdf":"PBKDF2WithHmacSHA256","iterations":200000,
                 "salt":"c2FsdA==","iv":"aXY=","ciphertext":"Y2lwaGVy"}
                """.trimIndent()

            assertThat(repository.inspectBackup(json)).isEqualTo(BackupInspection.CorruptFile)
            val outcome = repository.importFromJson(json, ImportMode.MERGE, testPassphrase)
            assertThat(outcome).isEqualTo(ImportOutcome.CorruptFile)
        }

    @Test
    fun `replace writes daily focus history inside the same transaction as the rest`() =
        runTest {
            var depth = 0
            var historyWrittenInTransaction = false
            @Suppress("UNCHECKED_CAST")
            coEvery { database.withTransaction(any<suspend () -> Any?>()) } coAnswers {
                depth++
                try {
                    (args[1] as (suspend () -> Any?)).invoke()
                } finally {
                    depth--
                }
            }
            coEvery { dailyFocusActivityRepository.replaceAll(any()) } coAnswers {
                historyWrittenInTransaction = depth > 0
            }

            val json = encryptedJsonOf("""{"schemaVersion":1,"categories":[]}""")

            repository.importFromJson(json, ImportMode.REPLACE, testPassphrase)

            assertThat(historyWrittenInTransaction).isTrue()
        }

    @Test
    fun `replace payload without a default but containing inbox id marks it default`() =
        runTest {
            val json =
                """
                {"schemaVersion":1,"categories":[{"id":-1,"name":"Inbox"}]}
                """.trimIndent()

            repository.importFromJson(encryptedJsonOf(json), ImportMode.REPLACE, testPassphrase)

            coVerify { categoryDao.setDefault(-1L) }
        }

    @Test
    fun `replace payload without any default category re-seeds inbox`() =
        runTest {
            val insertedBatches = mutableListOf<List<CategoryEntity>>()
            val singleInserted = mutableListOf<CategoryEntity>()
            coEvery { categoryDao.insertCategories(capture(insertedBatches)) } returns emptyList()
            coEvery { categoryDao.insertCategory(capture(singleInserted)) } returns 0
            val json =
                """
                {"schemaVersion":1,"categories":[{"id":1,"name":"Work"}]}
                """.trimIndent()

            val outcome =
                repository.importFromJson(
                    encryptedJsonOf(json),
                    ImportMode.REPLACE,
                    testPassphrase,
                ) as ImportOutcome.Success

            val inbox = singleInserted.single { it.uid == DEFAULT_INBOX_UID }
            assertThat(inbox.id).isEqualTo(0L) // the database assigns it; no reserved id
            assertThat(inbox.isDefault).isTrue()
            assertThat(inbox.icon).isEqualTo("inbox")
            // The re-seeded Inbox row counts as an imported category.
            assertThat(outcome.summary.categories.imported).isEqualTo(2)
        }

    @Test
    fun `replace payload with its own default adds no inbox and keeps that default`() =
        runTest {
            val insertedBatches = mutableListOf<List<CategoryEntity>>()
            coEvery { categoryDao.insertCategories(capture(insertedBatches)) } returns emptyList()
            val json =
                """
                {"schemaVersion":1,"categories":[{"id":5,"name":"Work","isDefault":true}]}
                """.trimIndent()

            repository.importFromJson(encryptedJsonOf(json), ImportMode.REPLACE, testPassphrase)

            val inserted = insertedBatches.single()
            // Nothing references the Inbox by a reserved id any more (#326): no extra row is needed.
            assertThat(inserted.map { it.name }).containsExactly("Work")
            assertThat(inserted.single().isDefault).isTrue()
            coVerify(exactly = 0) { categoryDao.insertCategory(any()) }
            coVerify(exactly = 0) { categoryDao.setDefault(any()) }
        }

    @Test
    fun `merge remaps subtask parents and next-instance links to fresh ids`() =
        runTest {
            val insertedTasks = mutableListOf<TaskEntity>()
            var nextId = 100L
            coEvery { categoryDao.insertCategory(any()) } returns 10L
            coEvery { taskDao.insertTask(capture(insertedTasks)) } answers { nextId++ }
            val json =
                """
                {"schemaVersion":1,
                 "categories":[{"id":1,"name":"Work"}],
                 "tasks":[
                   {"id":1,"title":"Parent","categoryId":1,"nextInstanceId":2},
                   {"id":2,"title":"Next","categoryId":1},
                   {"id":3,"title":"Sub","categoryId":1,"parentTaskId":1}
                 ]}
                """.trimIndent()

            val outcome =
                repository.importFromJson(
                    encryptedJsonOf(json),
                    ImportMode.MERGE,
                    testPassphrase,
                ) as ImportOutcome.Success

            assertThat(outcome.summary.tasks.imported).isEqualTo(3)
            val parent = insertedTasks.first { it.title == "Parent" }
            assertThat(parent.categoryId).isEqualTo(10L)
            assertThat(parent.nextInstanceId).isNull()
            val sub = insertedTasks.first { it.title == "Sub" }
            assertThat(sub.parentTaskId).isEqualTo(100L)
            coVerify { taskDao.updateTaskNextInstanceId(100L, any()) }
        }

    @Test
    fun `export carries the current settings and replace-import applies them`() =
        runTest {
            stubLocalData()
            val json = repository.exportJson()

            repository.importFromJson(json, ImportMode.REPLACE)

            io.mockk.verify { settingsDataSource.apply(backupSettings()) }
        }

    @Test
    fun `merge never applies the file settings`() =
        runTest {
            stubLocalData()
            val json = repository.exportJson()

            repository.importFromJson(json, ImportMode.MERGE)

            io.mockk.verify(exactly = 0) { settingsDataSource.apply(any()) }
        }

    @Test
    fun `replace still reports success when applying settings throws`() =
        runTest {
            stubLocalData()
            val json = repository.exportJson()
            every { settingsDataSource.apply(any()) } throws IllegalStateException("prefs unavailable")

            val outcome = repository.importFromJson(json, ImportMode.REPLACE)

            assertThat(outcome).isInstanceOf(ImportOutcome.Success::class.java)
        }

    @Test
    fun `replace of a file without a settings section leaves settings untouched`() =
        runTest {
            val json = """{"schemaVersion":1,"categories":[{"id":-1,"name":"Inbox","isDefault":true}]}"""

            repository.importFromJson(encryptedJsonOf(json), ImportMode.REPLACE, testPassphrase)

            io.mockk.verify(exactly = 0) { settingsDataSource.apply(any()) }
        }

    @Test
    fun `unknown extra json fields are tolerated on import`() =
        runTest {
            val json =
                """
                {"schemaVersion":1,"someFutureField":"ignored",
                 "categories":[{"id":1,"name":"Work","futureFlag":true}]}
                """.trimIndent()

            val outcome =
                repository.importFromJson(
                    encryptedJsonOf(json),
                    ImportMode.MERGE,
                    testPassphrase,
                ) as ImportOutcome.Success

            assertThat(outcome.summary.categories.imported).isEqualTo(1)
        }

    @Test
    fun `merge remaps sections and unsections tasks whose section did not come across`() =
        runTest {
            val insertedTasks = mutableListOf<TaskEntity>()
            val insertedSections = mutableListOf<TaskSectionEntity>()
            var nextId = 100L
            coEvery { categoryDao.insertCategory(any()) } returns 10L
            coEvery { sectionDao.insertSection(capture(insertedSections)) } returns 50L
            coEvery { taskDao.insertTask(capture(insertedTasks)) } answers { nextId++ }
            val json =
                """
                {"schemaVersion":1,
                 "categories":[{"id":1,"name":"S&V"}],
                 "taskSections":[{"id":5,"categoryId":1,"name":"Cat","sortOrder":0}],
                 "tasks":[
                   {"id":1,"title":"Buy litter","categoryId":1,"sectionId":5},
                   {"id":2,"title":"Stray","categoryId":1,"sectionId":99}
                 ]}
                """.trimIndent()

            repository.importFromJson(encryptedJsonOf(json), ImportMode.MERGE, testPassphrase)

            assertThat(insertedSections.single())
                .isEqualTo(TaskSectionEntity(categoryId = 10L, name = "Cat", sortOrder = 0))
            assertThat(insertedTasks.first { it.title == "Buy litter" }.sectionId).isEqualTo(50L)
            assertThat(insertedTasks.first { it.title == "Stray" }.sectionId).isNull()
        }

    @Test
    fun `merge into an existing category reuses its same-named section`() =
        runTest {
            stubLocalData()
            val insertedTasks = mutableListOf<TaskEntity>()
            coEvery { taskDao.insertTask(capture(insertedTasks)) } returns 100L
            val json =
                """
                {"schemaVersion":1,
                 "categories":[{"id":7,"name":"Work","color":"red"}],
                 "taskSections":[{"id":3,"categoryId":7,"name":"Q3"}],
                 "tasks":[{"id":1,"title":"Budget","categoryId":7,"sectionId":3}]}
                """.trimIndent()

            repository.importFromJson(encryptedJsonOf(json), ImportMode.MERGE, testPassphrase)

            coVerify(exactly = 0) { sectionDao.insertSection(any()) }
            assertThat(insertedTasks.single().sectionId).isEqualTo(4L)
        }

    @Test
    fun `export then replace-import restores recent sessions with their ids, keeping only the recent few`() =
        runTest {
            stubLocalData()
            coEvery { savedSessionDao.getAllSync() } returns listOf(study, reading)
            val json = repository.exportJson()
            val insertedBatches = mutableListOf<List<SavedSessionEntity>>()
            coEvery { savedSessionDao.insertAll(capture(insertedBatches)) } returns emptyList()

            val outcome = repository.importFromJson(json, ImportMode.REPLACE)

            assertThat(outcome).isInstanceOf(ImportOutcome.Success::class.java)
            coVerify { savedSessionDao.deleteAll() }
            assertThat(insertedBatches.single()).containsExactly(study, reading).inOrder()
            coVerify { savedSessionDao.trimTo(SavedSession.RECENT_LIMIT) }
        }

    @Test
    fun `merging an export of the same data adds no recent session twice`() =
        runTest {
            stubLocalData()
            coEvery { savedSessionDao.getAllSync() } returns listOf(study, reading)
            val json = repository.exportJson()

            repository.importFromJson(json, ImportMode.MERGE)

            coVerify(exactly = 0) { savedSessionDao.insert(any()) }
        }

    @Test
    fun `merging adds the topics this device lacks, once by name, then trims to the recent few`() =
        runTest {
            stubLocalData()
            coEvery { savedSessionDao.getAllSync() } returns
                listOf(study, study.copy(id = 9, title = "study"), reading)
            val json = repository.exportJson()
            coEvery { savedSessionDao.getAllSync() } returns listOf(reading)
            val inserted = mutableListOf<SavedSessionEntity>()
            coEvery { savedSessionDao.insert(capture(inserted)) } returns 0

            repository.importFromJson(json, ImportMode.MERGE)

            // "study" is the same topic as "Study", so the second copy is not added again.
            assertThat(inserted).containsExactly(study.copy(id = 0))
            coVerify { savedSessionDao.trimTo(SavedSession.RECENT_LIMIT) }
        }

    @Test
    fun `strict inspection rejects cloud exports, unrelated json, arrays, and bad schemaVersion types`() =
        runTest {
            val invalidPayloads =
                listOf(
                    """{"exportVersion":1,"account":{"id":"abc"},"devices":[]}""",
                    """{"exportVersion":1,"schemaVersion":2,"categories":[]}""",
                    """{}""",
                    """[]""",
                    """"just a string"""",
                    """{"schemaVersion":2,"foo":"bar"}""",
                    """{"schemaVersion":"2","categories":[]}""",
                    """{"schemaVersion":2.0,"categories":[]}""",
                    """{"schemaVersion":true,"categories":[]}""",
                    """{"schemaVersion":0,"categories":[]}""",
                    """
                    {"schemaVersion":2,"categories":[{"id":1,"name":"Work"}],
                     "tasks":[{"id":1,"title":"T","categoryId":1,"priority":"BANANAS"}]}
                    """.trimIndent(),
                )

            invalidPayloads.forEach { payload ->
                assertThat(repository.inspectBackup(payload)).isEqualTo(BackupInspection.CorruptFile)
                assertThat(repository.importFromJson(payload, ImportMode.REPLACE)).isEqualTo(ImportOutcome.CorruptFile)
            }
            coVerify(exactly = 0) { taskDao.deleteAllTasks() }
            coVerify(exactly = 0) { categoryDao.deleteAllCategories() }
        }

    @Test
    fun `strict inspection reports unsupported version and validation failures before import`() =
        runTest {
            assertThat(repository.inspectBackup("""{"schemaVersion":99}"""))
                .isEqualTo(BackupInspection.UnsupportedVersion(fileVersion = 99, maxSupported = BACKUP_SCHEMA_VERSION))

            val orphanJson =
                """{"schemaVersion":2,"categories":[],"tasks":[{"id":1,"title":"Orphan","categoryId":42}]}"""
            assertThat(repository.inspectBackup(orphanJson))
                .isInstanceOf(BackupInspection.ValidationFailed::class.java)
        }

    @Test
    fun `unsupported version with breaking payload shape still reports UnsupportedVersion`() =
        runTest {
            val futureBreaking =
                """{"schemaVersion":99,"tasks":[{"unexpectedObject":{"nested":true},"id":"not-a-long"}]}"""
            val futureCloud =
                """{"schemaVersion":99,"exportVersion":1,"tasks":[{"id":"not-a-long"}]}"""
            val futureBadType =
                """{"schemaVersion":"99","tasks":[{"id":"not-a-long"}]}"""

            assertThat(repository.inspectBackup(futureBreaking))
                .isEqualTo(BackupInspection.UnsupportedVersion(fileVersion = 99, maxSupported = BACKUP_SCHEMA_VERSION))
            assertThat(repository.inspectBackup(futureCloud)).isEqualTo(BackupInspection.CorruptFile)
            assertThat(repository.inspectBackup(futureBadType)).isEqualTo(BackupInspection.CorruptFile)
        }

    @Test
    fun `backup with any single supported payload section passes structural check`() =
        runTest {
            val singleSectionPayloads =
                listOf(
                    """{"schemaVersion":2,"habits":[]}""",
                    """{"schemaVersion":2,"habitChains":[]}""",
                    """{"schemaVersion":2,"habitChainMembers":[]}""",
                    """{"schemaVersion":2,"settings":{}}""",
                    """{"schemaVersion":2,"dailyFocusActivity":[]}""",
                    """{"schemaVersion":2,"taskSections":[]}""",
                    """{"schemaVersion":2,"focusSessions":[]}""",
                )

            singleSectionPayloads.forEach { payload ->
                assertThat(repository.inspectBackup(payload)).isEqualTo(BackupInspection.ValidPlaintext)
            }
        }
}
