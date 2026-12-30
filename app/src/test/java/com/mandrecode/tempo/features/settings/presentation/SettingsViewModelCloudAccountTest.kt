package com.mandrecode.tempo.features.settings.presentation

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.preferences.FeatureFlagOverrides
import com.mandrecode.tempo.core.data.preferences.ThemePreferencesRepository
import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import com.mandrecode.tempo.core.domain.model.ThemeMode
import com.mandrecode.tempo.core.domain.repository.VacationModeRepository
import com.mandrecode.tempo.features.backup.domain.repository.BackupRepository
import com.mandrecode.tempo.features.backup.domain.usecase.ExportBackupUseCase
import com.mandrecode.tempo.features.backup.domain.usecase.ImportBackupUseCase
import com.mandrecode.tempo.features.backup.domain.usecase.InspectBackupUseCase
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveCloudAccountUseCase
import com.mandrecode.tempo.features.focus.domain.repository.FocusSessionRepository
import com.mandrecode.tempo.features.settings.domain.model.SettingsCloudSummary
import com.mandrecode.tempo.features.settings.domain.usecase.ObserveSettingsCloudSummaryUseCase
import com.mandrecode.tempo.features.settings.domain.usecase.ObserveSettingsPreferencesUseCase
import com.mandrecode.tempo.features.settings.domain.usecase.UpdateFocusDefaultsUseCase
import com.mandrecode.tempo.features.settings.domain.usecase.UpdateMissedReminderSettingsUseCase
import com.mandrecode.tempo.features.settings.domain.usecase.UpdateThemeSettingsUseCase
import com.mandrecode.tempo.features.settings.domain.usecase.UpdateVacationModeUseCase
import com.mandrecode.tempo.features.sync.domain.model.SyncStatus
import com.mandrecode.tempo.features.sync.domain.model.SyncStatusSnapshot
import com.mandrecode.tempo.features.tasks.domain.repository.CompletedTaskRetentionPreferences
import com.mandrecode.tempo.features.tasks.domain.repository.MissedReminderPreferences
import com.mandrecode.tempo.features.tasks.domain.scheduler.MissedReminderScheduler
import com.mandrecode.tempo.features.tasks.domain.usecase.ConfigureCompletedTaskRetentionUseCase
import com.mandrecode.tempo.features.widget.presentation.TodayWidgetRefresher
import com.mandrecode.tempo.infrastructure.backup.BackupFileDataSource
import com.mandrecode.tempo.util.AppVersionInfo
import com.mandrecode.tempo.util.AppVersionProvider
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalTime
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.time.Clock
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelCloudAccountTest {
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `cloudSummary reflects account and sync state when flag enabled`() =
        runTest {
            val accountFlow = MutableStateFlow<CloudAccount?>(null)
            val syncFlow = MutableStateFlow(SyncStatusSnapshot())
            val syncedAt = Instant.parse("2026-12-30T09:00:00Z")
            val observeCloudAccount =
                mockk<ObserveCloudAccountUseCase> {
                    every { this@mockk.invoke() } returns accountFlow
                }
            val vm = createViewModel(true, observeCloudAccount, syncFlow)
            // Initial state must already reflect flag + account synchronously before collection runs.
            assertThat(vm.uiState.value.cloudSummary).isEqualTo(SettingsCloudSummary.Inactive)
            assertThat(vm.uiState.value.isCloudAccountAvailable).isTrue()
            assertThat(vm.uiState.value.isCloudAccountActive).isFalse()
            advanceUntilIdle()
            assertThat(vm.uiState.value.cloudSummary).isEqualTo(SettingsCloudSummary.Inactive)
            assertThat(vm.uiState.value.isCloudAccountActive).isFalse()

            accountFlow.value = CloudAccount(accountId = "acct-1", deviceId = "dev-1")
            val signedInVm = createViewModel(true, observeCloudAccount, syncFlow)
            assertThat(signedInVm.uiState.value.cloudSummary).isEqualTo(SettingsCloudSummary.Active(null))
            assertThat(signedInVm.uiState.value.isCloudAccountActive).isTrue()
            advanceUntilIdle()
            assertThat(vm.uiState.value.cloudSummary).isEqualTo(SettingsCloudSummary.Active(null))
            assertThat(vm.uiState.value.isCloudAccountActive).isTrue()

            syncFlow.value = SyncStatusSnapshot(status = SyncStatus.SYNCING, lastSuccessfulSyncAt = syncedAt)
            advanceUntilIdle()
            assertThat(vm.uiState.value.cloudSummary).isEqualTo(SettingsCloudSummary.Syncing(syncedAt))

            syncFlow.value = SyncStatusSnapshot(status = SyncStatus.FAILED, lastSuccessfulSyncAt = syncedAt)
            advanceUntilIdle()
            assertThat(vm.uiState.value.cloudSummary).isEqualTo(SettingsCloudSummary.Failed(syncedAt))

            accountFlow.value = null
            advanceUntilIdle()
            assertThat(vm.uiState.value.cloudSummary).isEqualTo(SettingsCloudSummary.Inactive)
            assertThat(vm.uiState.value.isCloudAccountActive).isFalse()
        }

    @Test
    fun `cloudSummary stays Disabled when flag disabled`() =
        runTest {
            val accountFlow = MutableStateFlow<CloudAccount?>(CloudAccount(accountId = "acct-1", deviceId = "dev-1"))
            val observeCloudAccount =
                mockk<ObserveCloudAccountUseCase> {
                    every { this@mockk.invoke() } returns accountFlow
                }
            val vm = createViewModel(false, observeCloudAccount, MutableStateFlow(SyncStatusSnapshot()))
            advanceUntilIdle()

            assertThat(vm.uiState.value.cloudSummary).isEqualTo(SettingsCloudSummary.Disabled)
            assertThat(vm.uiState.value.isCloudAccountAvailable).isFalse()
            assertThat(vm.uiState.value.isCloudAccountActive).isFalse()
        }

    private fun createViewModel(
        cloudAccountEnabled: Boolean,
        observeCloudAccount: ObserveCloudAccountUseCase,
        syncFlow: MutableStateFlow<SyncStatusSnapshot>,
    ): SettingsViewModel {
        val themePrefs =
            mockk<ThemePreferencesRepository>(relaxed = true) {
                coEvery { getThemeMode() } returns flowOf(ThemeMode.SYSTEM)
                coEvery { getUseTempoColors() } returns flowOf(false)
            }
        val retentionPrefs =
            mockk<CompletedTaskRetentionPreferences>(relaxed = true) {
                every { isEnabled } returns MutableStateFlow(false)
                every { retentionDays } returns MutableStateFlow(30)
            }
        val missedPrefs =
            mockk<MissedReminderPreferences>(relaxed = true) {
                every { isEnabled } returns MutableStateFlow(true)
                every { catchUpTime } returns MutableStateFlow(LocalTime(hour = 9, minute = 0))
            }
        val vacationRepo =
            mockk<VacationModeRepository>(relaxed = true) {
                every { periods } returns MutableStateFlow(emptyList())
            }
        val focusRepo =
            mockk<FocusSessionRepository>(relaxed = true) {
                every { defaultLengthMinutes } returns MutableStateFlow(25)
                every { breakLengthMinutes } returns MutableStateFlow(5)
            }
        return SettingsViewModel(
            ObserveSettingsPreferencesUseCase(
                themePrefs,
                retentionPrefs,
                missedPrefs,
                vacationRepo,
                focusRepo,
                Clock.System,
            ),
            ObserveSettingsCloudSummaryUseCase(
                FeatureFlags.of(FeatureFlag.CLOUD_ACCOUNT to cloudAccountEnabled),
                observeCloudAccount,
                mockk { every { this@mockk.invoke() } returns syncFlow },
            ),
            UpdateThemeSettingsUseCase(themePrefs, mockk<TodayWidgetRefresher>(relaxed = true)),
            UpdateFocusDefaultsUseCase(focusRepo),
            mockk<ConfigureCompletedTaskRetentionUseCase>(relaxed = true),
            UpdateMissedReminderSettingsUseCase(missedPrefs, mockk<MissedReminderScheduler>(relaxed = true)),
            UpdateVacationModeUseCase(vacationRepo, Clock.System),
            mockk<AppVersionProvider> { every { getVersionInfo() } returns AppVersionInfo("1.0", 1) },
            SettingsBackupDelegate(
                mockk<ExportBackupUseCase>(relaxed = true),
                mockk<ImportBackupUseCase>(relaxed = true),
                InspectBackupUseCase(mockk<BackupRepository>(relaxed = true)),
                mockk<BackupFileDataSource>(relaxed = true),
            ),
            SettingsFeatureFlagsDelegate(mockk<FeatureFlagOverrides>(relaxed = true)),
        )
    }
}
