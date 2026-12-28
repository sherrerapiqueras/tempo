package com.mandrecode.tempo.features.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.entity.CategoryEntity
import com.mandrecode.tempo.core.data.entity.HabitChainEntity
import com.mandrecode.tempo.core.data.entity.HabitChainMemberEntity
import com.mandrecode.tempo.core.data.entity.HabitEntity
import com.mandrecode.tempo.core.data.entity.TaskEntity
import com.mandrecode.tempo.core.data.entity.TaskSectionEntity
import com.mandrecode.tempo.core.data.local.TempoDatabase
import com.mandrecode.tempo.core.data.preferences.ThemePreferencesRepository
import com.mandrecode.tempo.core.data.repository.DailyFocusActivityRepositoryImpl
import com.mandrecode.tempo.core.domain.model.DEFAULT_INBOX_UID
import com.mandrecode.tempo.core.domain.model.ThemeMode
import com.mandrecode.tempo.core.domain.model.VacationPeriod
import com.mandrecode.tempo.core.domain.repository.VacationModeRepository
import com.mandrecode.tempo.features.backup.data.BackupSettingsDataSource
import com.mandrecode.tempo.features.backup.data.mapper.toDto
import com.mandrecode.tempo.features.backup.data.repository.BACKUP_SCHEMA_VERSION
import com.mandrecode.tempo.features.backup.data.repository.BackupRepositoryImpl
import com.mandrecode.tempo.features.backup.domain.model.BackupInspection
import com.mandrecode.tempo.features.backup.domain.model.ImportMode
import com.mandrecode.tempo.features.backup.domain.model.ImportOutcome
import com.mandrecode.tempo.features.backup.domain.util.BackupPayloadValidator
import com.mandrecode.tempo.features.backup.domain.util.MergePlanner
import com.mandrecode.tempo.features.tasks.domain.repository.CompletedTaskRetentionPreferences
import com.mandrecode.tempo.infrastructure.security.BackupEncryptionService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * End-to-end backup validation and round-trip tests against a real Android Room database and JCA
 * [BackupEncryptionService] on device/emulator.
 */
@RunWith(AndroidJUnit4::class)
class BackupJsonValidationInstrumentedTest {
    private lateinit var database: TempoDatabase
    private lateinit var repository: BackupRepositoryImpl
    private lateinit var themePrefs: InMemoryThemePreferences
    private lateinit var retentionPrefs: InMemoryRetentionPreferences
    private lateinit var vacationPrefs: InMemoryVacationModeRepository
    private val encryptionService = BackupEncryptionService()
    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database =
            Room
                .inMemoryDatabaseBuilder(context, TempoDatabase::class.java)
                .allowMainThreadQueries()
                .build()
        themePrefs = InMemoryThemePreferences()
        retentionPrefs = InMemoryRetentionPreferences()
        vacationPrefs = InMemoryVacationModeRepository()
        repository =
            BackupRepositoryImpl(
                database = database,
                validator = BackupPayloadValidator(),
                mergePlanner = MergePlanner(),
                settingsDataSource = BackupSettingsDataSource(themePrefs, retentionPrefs, vacationPrefs),
                dailyFocusActivityRepository =
                    DailyFocusActivityRepositoryImpl(
                        database.dailyFocusActivityDao(),
                        Dispatchers.IO,
                    ),
                encryptionService = encryptionService,
                context = context,
            )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun plainJsonExport_roundTripsReplaceAndMergeWithFullDataIntegrity() =
        runBlocking {
            seedSampleDataset()
            themePrefs.setThemeMode(ThemeMode.DARK)
            themePrefs.setUseTempoColors(true)
            retentionPrefs.setEnabled(true)
            retentionPrefs.setRetentionDays(14)

            val exportedJson = repository.exportJson()
            assertThat(repository.inspectBackup(exportedJson)).isEqualTo(BackupInspection.ValidPlaintext)

            // Replace on wiped DB restores every table and preference verbatim.
            database.clearAllTables()
            themePrefs.setThemeMode(ThemeMode.LIGHT)
            themePrefs.setUseTempoColors(false)
            retentionPrefs.setEnabled(false)
            retentionPrefs.setRetentionDays(30)

            val replaceOutcome = repository.importFromJson(exportedJson, ImportMode.REPLACE)
            assertThat(replaceOutcome).isInstanceOf(ImportOutcome.Success::class.java)
            assertThat(database.categoryDao().getAllCategoriesSync()).hasSize(2)
            assertThat(database.taskSectionDao().getAllSectionsSync()).hasSize(1)
            assertThat(database.taskDao().getAllTasksSync()).hasSize(1)
            assertThat(database.habitDao().getAllHabitsSync()).hasSize(1)
            assertThat(database.habitChainDao().getAllHabitChainsSync()).hasSize(1)
            assertThat(database.habitChainMemberDao().getAllMembersSync()).hasSize(1)
            assertThat(themePrefs.mode.value).isEqualTo(ThemeMode.DARK)
            assertThat(themePrefs.tempoColors.value).isTrue()
            assertThat(retentionPrefs.isEnabled.value).isTrue()
            assertThat(retentionPrefs.retentionDays.value).isEqualTo(14)

            // Merging the same export again creates zero duplicates.
            val mergeOutcome = repository.importFromJson(exportedJson, ImportMode.MERGE) as ImportOutcome.Success
            assertThat(mergeOutcome.summary.totalImported).isEqualTo(0)
            assertThat(database.taskDao().getAllTasksSync()).hasSize(1)
        }

    @Test
    fun invalidAndCloudExportPayloads_areRejectedWithoutMutatingDatabase() =
        runBlocking {
            seedSampleDataset()
            val invalidCases =
                listOf(
                    """{"exportVersion":1,"account":{"id":"acct-1"},"devices":[]}""",
                    """{"exportVersion":1,"schemaVersion":2,"categories":[]}""",
                    """{}""",
                    """[]""",
                    """not json at all""",
                    """{"schemaVersion":2,"foo":"bar"}""",
                    """{"schemaVersion":"2","categories":[]}""",
                    """{"schemaVersion":2.0,"categories":[]}""",
                    """{"schemaVersion":true,"categories":[]}""",
                    """{"schemaVersion":0,"categories":[]}""",
                    """
                    {"schemaVersion":2,"categories":[{"id":1,"name":"Work"}],
                     "tasks":[{"id":1,"title":"Bad","categoryId":1,"priority":"INVALID"}]}
                    """.trimIndent(),
                )

            invalidCases.forEach { payload ->
                assertThat(repository.inspectBackup(payload)).isEqualTo(BackupInspection.CorruptFile)
                assertThat(repository.importFromJson(payload, ImportMode.REPLACE)).isEqualTo(ImportOutcome.CorruptFile)
            }

            assertThat(repository.inspectBackup("""{"schemaVersion":99}"""))
                .isEqualTo(BackupInspection.UnsupportedVersion(99, BACKUP_SCHEMA_VERSION))
            val orphanJson =
                """{"schemaVersion":2,"categories":[],"tasks":[{"id":1,"title":"Orphan","categoryId":999}]}"""
            assertThat(repository.inspectBackup(orphanJson))
                .isInstanceOf(BackupInspection.ValidationFailed::class.java)
            assertThat(repository.importFromJson(orphanJson, ImportMode.REPLACE))
                .isInstanceOf(ImportOutcome.ValidationFailed::class.java)

            // Existing database rows must be completely untouched.
            assertThat(database.categoryDao().getAllCategoriesSync()).hasSize(2)
            assertThat(database.taskDao().getAllTasksSync()).hasSize(1)
        }

    @Test
    fun legacyEncryptedEnvelope_decryptsAndValidatesOnRealAndroidJca() =
        runBlocking {
            seedSampleDataset()
            val plaintext = repository.exportJson()
            val passphrase = "legacy-passphrase-123".toCharArray()
            val envelopeJson = json.encodeToString(encryptionService.encrypt(plaintext, passphrase).toDto())

            assertThat(repository.inspectBackup(envelopeJson)).isEqualTo(BackupInspection.Encrypted)

            // Wrong passphrase fails distinctly and keeps existing DB intact.
            assertThat(repository.importFromJson(envelopeJson, ImportMode.REPLACE, "wrong".toCharArray()))
                .isEqualTo(ImportOutcome.WrongPassphrase)
            assertThat(database.taskDao().getAllTasksSync()).hasSize(1)

            // Correct passphrase decrypts and restores after wiping DB.
            database.clearAllTables()
            val outcome = repository.importFromJson(envelopeJson, ImportMode.REPLACE, passphrase)
            assertThat(outcome).isInstanceOf(ImportOutcome.Success::class.java)
            assertThat(database.categoryDao().getAllCategoriesSync()).hasSize(2)
            assertThat(database.taskDao().getAllTasksSync()).hasSize(1)
        }

    private suspend fun seedSampleDataset() {
        database.categoryDao().insertCategory(
            CategoryEntity(id = 1, name = "Inbox", icon = "inbox", isDefault = true, uid = DEFAULT_INBOX_UID),
        )
        database.categoryDao().insertCategory(
            CategoryEntity(
                id = 2,
                name = "Work",
                isDefault = false,
                uid = "0195a1b2-c3d4-7e5f-8a6b-000000000002",
            ),
        )
        database.taskSectionDao().insertSection(
            TaskSectionEntity(
                id = 1,
                categoryId = 2,
                name = "Sprint",
                sortOrder = 0,
                uid = "0195a1b2-c3d4-7e5f-8a6b-000000000003",
            ),
        )
        database.taskDao().insertTask(
            TaskEntity(
                id = 1,
                title = "Ship JSON backups",
                description = "",
                categoryId = 2,
                sectionId = 1,
                uid = "0195a1b2-c3d4-7e5f-8a6b-000000000004",
            ),
        )
        database.habitDao().insertHabit(
            HabitEntity(
                id = 1,
                title = "Hydrate",
                description = "",
                createdDate = LocalDateTime(2026, 12, 23, 8, 0),
                uid = "0195a1b2-c3d4-7e5f-8a6b-000000000005",
            ),
        )
        database.habitChainDao().insertHabitChain(
            HabitChainEntity(
                id = 1,
                title = "Morning",
                createdDate = LocalDateTime(2026, 12, 23, 8, 0),
                uid = "0195a1b2-c3d4-7e5f-8a6b-000000000006",
            ),
        )
        database.habitChainMemberDao().insertMembers(
            listOf(HabitChainMemberEntity(chainId = 1, habitId = 1, sortOrder = 0)),
        )
    }

    private class InMemoryThemePreferences : ThemePreferencesRepository {
        val mode = MutableStateFlow(ThemeMode.SYSTEM)
        val tempoColors = MutableStateFlow(false)

        override fun getThemeMode(): Flow<ThemeMode> = mode

        override fun setThemeMode(mode: ThemeMode) {
            this.mode.value = mode
        }

        override fun getUseTempoColors(): Flow<Boolean> = tempoColors

        override fun currentUseTempoColors(): Boolean = tempoColors.value

        override fun setUseTempoColors(enabled: Boolean) {
            tempoColors.value = enabled
        }
    }

    private class InMemoryRetentionPreferences : CompletedTaskRetentionPreferences {
        private val enabledFlow = MutableStateFlow(CompletedTaskRetentionPreferences.DEFAULT_ENABLED)
        private val daysFlow = MutableStateFlow(CompletedTaskRetentionPreferences.DEFAULT_RETENTION_DAYS)

        override val isEnabled: StateFlow<Boolean> = enabledFlow
        override val retentionDays: StateFlow<Int> = daysFlow

        override fun setEnabled(enabled: Boolean) {
            enabledFlow.value = enabled
        }

        override fun setRetentionDays(days: Int) {
            daysFlow.value = days
        }
    }

    private class InMemoryVacationModeRepository : VacationModeRepository {
        private val periodsFlow = MutableStateFlow<List<VacationPeriod>>(emptyList())

        override val periods: StateFlow<List<VacationPeriod>> = periodsFlow

        override fun setPaused(
            today: LocalDate,
            paused: Boolean,
        ) = Unit

        override fun setPlannedEnd(
            today: LocalDate,
            endInclusive: LocalDate?,
        ) = Unit

        override fun replaceAll(periods: List<VacationPeriod>) {
            periodsFlow.value = periods
        }
    }
}
