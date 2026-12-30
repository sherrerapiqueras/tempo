package com.mandrecode.tempo.features.settings.domain.usecase

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.preferences.ThemePreferencesRepository
import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import com.mandrecode.tempo.core.domain.model.ThemeMode
import com.mandrecode.tempo.core.domain.model.VacationPeriod
import com.mandrecode.tempo.core.domain.repository.VacationModeRepository
import com.mandrecode.tempo.features.backup.domain.model.BackupInspection
import com.mandrecode.tempo.features.backup.domain.repository.BackupRepository
import com.mandrecode.tempo.features.backup.domain.usecase.InspectBackupUseCase
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveCloudAccountUseCase
import com.mandrecode.tempo.features.focus.domain.repository.FocusSessionRepository
import com.mandrecode.tempo.features.settings.domain.model.SettingsCloudSummary
import com.mandrecode.tempo.features.settings.domain.repository.SettingsWidgetRefresher
import com.mandrecode.tempo.features.sync.domain.model.SyncStatus
import com.mandrecode.tempo.features.sync.domain.model.SyncStatusSnapshot
import com.mandrecode.tempo.features.sync.domain.usecase.ObserveSyncStatusUseCase
import com.mandrecode.tempo.features.tasks.domain.repository.CompletedTaskRetentionPreferences
import com.mandrecode.tempo.features.tasks.domain.repository.MissedReminderPreferences
import com.mandrecode.tempo.features.tasks.domain.scheduler.MissedReminderScheduler
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import org.junit.Test
import kotlin.time.Clock
import kotlin.time.Instant

class SettingsDomainUseCasesTest {
    private val fixedInstant = Instant.parse("2026-12-30T10:00:00Z")
    private val fixedClock =
        object : Clock {
            override fun now(): Instant = fixedInstant
        }
    private val today: LocalDate = fixedClock.todayIn(TimeZone.currentSystemDefault())

    @Test
    fun `observe settings preferences combines stores and normalizes values`() =
        runTest {
            val themeRepo =
                mockk<ThemePreferencesRepository> {
                    every { getThemeMode() } returns flowOf(ThemeMode.DARK)
                    every { getUseTempoColors() } returns flowOf(true)
                }
            val retentionPrefs =
                mockk<CompletedTaskRetentionPreferences> {
                    every { isEnabled } returns MutableStateFlow(true)
                    every { retentionDays } returns MutableStateFlow(0)
                }
            val missedPrefs =
                mockk<MissedReminderPreferences> {
                    every { isEnabled } returns MutableStateFlow(false)
                    every { catchUpTime } returns MutableStateFlow(LocalTime(hour = 8, minute = 15))
                }
            val vacationRepo =
                mockk<VacationModeRepository> {
                    every { periods } returns MutableStateFlow(listOf(VacationPeriod(today)))
                }
            val focusRepo =
                mockk<FocusSessionRepository> {
                    every { defaultLengthMinutes } returns MutableStateFlow(45)
                    every { breakLengthMinutes } returns MutableStateFlow(10)
                }
            val useCase =
                ObserveSettingsPreferencesUseCase(
                    themeRepo,
                    retentionPrefs,
                    missedPrefs,
                    vacationRepo,
                    focusRepo,
                    fixedClock,
                )

            useCase().test {
                val snapshot = awaitItem()
                assertThat(snapshot.selectedThemeMode).isEqualTo(ThemeMode.DARK)
                assertThat(snapshot.useTempoColors).isTrue()
                assertThat(snapshot.autoRemoveCompletedTasksEnabled).isTrue()
                assertThat(snapshot.completedTaskRetentionDays)
                    .isEqualTo(CompletedTaskRetentionPreferences.normalizeRetentionDays(0))
                assertThat(snapshot.missedReminderCatchUpEnabled).isFalse()
                assertThat(snapshot.missedReminderCatchUpTime).isEqualTo(LocalTime(hour = 8, minute = 15))
                assertThat(snapshot.focusSessionLengthMinutes).isEqualTo(45)
                assertThat(snapshot.focusBreakLengthMinutes).isEqualTo(10)
                assertThat(snapshot.vacationModeActive).isTrue()
                assertThat(snapshot.vacationStartDate).isEqualTo(today)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `observe settings cloud summary returns Disabled without subscribing when flag is off`() =
        runTest {
            val observeAccount = mockk<ObserveCloudAccountUseCase>(relaxed = true)
            val observeSync = mockk<ObserveSyncStatusUseCase>(relaxed = true)
            val useCase =
                ObserveSettingsCloudSummaryUseCase(
                    featureFlags = FeatureFlags.of(FeatureFlag.CLOUD_ACCOUNT to false),
                    observeCloudAccount = observeAccount,
                    observeSyncStatus = observeSync,
                )

            assertThat(useCase.current()).isEqualTo(SettingsCloudSummary.Disabled)
            useCase().test {
                assertThat(awaitItem()).isEqualTo(SettingsCloudSummary.Disabled)
                awaitComplete()
            }
            verify(exactly = 0) { observeAccount() }
            verify(exactly = 0) { observeSync() }
        }

    @Test
    fun `observe settings cloud summary maps inactive active syncing and failed`() =
        runTest {
            val accountFlow = MutableStateFlow<CloudAccount?>(null)
            val syncFlow = MutableStateFlow(SyncStatusSnapshot())
            val useCase =
                ObserveSettingsCloudSummaryUseCase(
                    featureFlags = FeatureFlags.of(FeatureFlag.CLOUD_ACCOUNT to true),
                    observeCloudAccount = mockk { every { this@mockk.invoke() } returns accountFlow },
                    observeSyncStatus = mockk { every { this@mockk.invoke() } returns syncFlow },
                )

            assertThat(useCase.current()).isEqualTo(SettingsCloudSummary.Inactive)
            useCase().test {
                assertThat(awaitItem()).isEqualTo(SettingsCloudSummary.Inactive)

                accountFlow.value = CloudAccount("acc-1", "dev-1")
                assertThat(useCase.current()).isEqualTo(SettingsCloudSummary.Active(null))
                assertThat(awaitItem()).isEqualTo(SettingsCloudSummary.Active(null))

                syncFlow.value = SyncStatusSnapshot(status = SyncStatus.SYNCING, lastSuccessfulSyncAt = fixedInstant)
                assertThat(awaitItem()).isEqualTo(SettingsCloudSummary.Syncing(fixedInstant))

                syncFlow.value = SyncStatusSnapshot(status = SyncStatus.FAILED, lastSuccessfulSyncAt = fixedInstant)
                assertThat(awaitItem()).isEqualTo(SettingsCloudSummary.Failed(fixedInstant))

                syncFlow.value = SyncStatusSnapshot(status = SyncStatus.IDLE, lastSuccessfulSyncAt = fixedInstant)
                assertThat(awaitItem()).isEqualTo(SettingsCloudSummary.Active(fixedInstant))
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `update theme settings persists and refreshes widget best-effort`() =
        runTest {
            val repo = mockk<ThemePreferencesRepository>(relaxed = true)
            val refresher = mockk<SettingsWidgetRefresher>(relaxed = true)
            val useCase = UpdateThemeSettingsUseCase(repo, refresher)

            useCase.setThemeMode(ThemeMode.LIGHT)
            verify { repo.setThemeMode(ThemeMode.LIGHT) }

            useCase.setUseTempoColors(true)
            verify { repo.setUseTempoColors(true) }
            coVerify { refresher.refresh() }

            coEvery { refresher.refresh() } throws IllegalStateException("no widgets")
            useCase.setUseTempoColors(false)
            verify { repo.setUseTempoColors(false) }
        }

    @Test(expected = CancellationException::class)
    fun `update theme settings rethrows CancellationException from widget refresher`() =
        runTest {
            val repo = mockk<ThemePreferencesRepository>(relaxed = true)
            val refresher =
                mockk<SettingsWidgetRefresher> {
                    coEvery { refresh() } throws CancellationException("cancelled")
                }
            UpdateThemeSettingsUseCase(repo, refresher).setUseTempoColors(true)
        }

    @Test
    fun `focus missed reminder vacation and inspect backup use cases delegate properly`() {
        val focusRepo = mockk<FocusSessionRepository>(relaxed = true)
        UpdateFocusDefaultsUseCase(focusRepo).apply {
            setSessionLength(30)
            setBreakLength(7)
        }
        verify { focusRepo.setDefaultLengthMinutes(30) }
        verify { focusRepo.setBreakLengthMinutes(7) }

        val missedPrefs = mockk<MissedReminderPreferences>(relaxed = true)
        val missedScheduler = mockk<MissedReminderScheduler>(relaxed = true)
        val time = LocalTime(hour = 10, minute = 30)
        UpdateMissedReminderSettingsUseCase(missedPrefs, missedScheduler).apply {
            setEnabled(false)
            setCatchUpTime(time)
        }
        verify { missedPrefs.setEnabled(false) }
        verify { missedPrefs.setCatchUpTime(time) }
        verify(exactly = 2) { missedScheduler.sync() }

        val vacationRepo = mockk<VacationModeRepository>(relaxed = true)
        val end = LocalDate.fromEpochDays(today.toEpochDays() + 3)
        UpdateVacationModeUseCase(vacationRepo, fixedClock).apply {
            setPaused(true)
            setPlannedEnd(end)
        }
        verify { vacationRepo.setPaused(today, true) }
        verify { vacationRepo.setPlannedEnd(today, end) }

        val backupRepo =
            mockk<BackupRepository> {
                every { inspectBackup("{}") } returns BackupInspection.ValidPlaintext
            }
        assertThat(InspectBackupUseCase(backupRepo)("{}")).isEqualTo(BackupInspection.ValidPlaintext)
    }
}
