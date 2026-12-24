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
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveCloudAccountUseCase
import com.mandrecode.tempo.features.focus.domain.repository.FocusSessionRepository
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
    fun `isCloudAccountActive reflects observeCloudAccount when flag enabled`() =
        runTest {
            val accountFlow = MutableStateFlow<CloudAccount?>(null)
            val observeCloudAccount =
                mockk<ObserveCloudAccountUseCase> {
                    every { this@mockk.invoke() } returns accountFlow
                }
            val vm = createViewModel(cloudAccountEnabled = true, observeCloudAccount = observeCloudAccount)
            advanceUntilIdle()
            assertThat(vm.uiState.value.isCloudAccountActive).isFalse()

            accountFlow.value = CloudAccount(accountId = "acct-1", deviceId = "dev-1")
            advanceUntilIdle()
            assertThat(vm.uiState.value.isCloudAccountActive).isTrue()

            accountFlow.value = null
            advanceUntilIdle()
            assertThat(vm.uiState.value.isCloudAccountActive).isFalse()
        }

    @Test
    fun `isCloudAccountActive stays false when flag disabled`() =
        runTest {
            val accountFlow = MutableStateFlow<CloudAccount?>(CloudAccount(accountId = "acct-1", deviceId = "dev-1"))
            val observeCloudAccount =
                mockk<ObserveCloudAccountUseCase> {
                    every { this@mockk.invoke() } returns accountFlow
                }
            val vm = createViewModel(cloudAccountEnabled = false, observeCloudAccount = observeCloudAccount)
            advanceUntilIdle()

            assertThat(vm.uiState.value.isCloudAccountAvailable).isFalse()
            assertThat(vm.uiState.value.isCloudAccountActive).isFalse()
        }

    private fun createViewModel(
        cloudAccountEnabled: Boolean,
        observeCloudAccount: ObserveCloudAccountUseCase,
    ): SettingsViewModel =
        SettingsViewModel(
            mockk<ThemePreferencesRepository>(relaxed = true) {
                coEvery { getThemeMode() } returns flowOf(ThemeMode.SYSTEM)
                coEvery { getUseTempoColors() } returns flowOf(false)
            },
            mockk<AppVersionProvider> { every { getVersionInfo() } returns AppVersionInfo("1.0", 1) },
            mockk<CompletedTaskRetentionPreferences>(relaxed = true) {
                every { isEnabled } returns MutableStateFlow(false)
                every { retentionDays } returns MutableStateFlow(30)
            },
            mockk<ConfigureCompletedTaskRetentionUseCase>(relaxed = true),
            mockk<MissedReminderPreferences>(relaxed = true) {
                every { isEnabled } returns MutableStateFlow(true)
                every { catchUpTime } returns MutableStateFlow(LocalTime(hour = 9, minute = 0))
            },
            mockk<MissedReminderScheduler>(relaxed = true),
            SettingsBackupDelegate(
                mockk<ExportBackupUseCase>(relaxed = true),
                mockk<ImportBackupUseCase>(relaxed = true),
                mockk<BackupRepository>(relaxed = true),
                mockk<BackupFileDataSource>(relaxed = true),
            ),
            SettingsFeatureFlagsDelegate(mockk<FeatureFlagOverrides>(relaxed = true)),
            mockk<VacationModeRepository>(relaxed = true) {
                every { periods } returns MutableStateFlow(emptyList())
            },
            mockk<FocusSessionRepository>(relaxed = true) {
                every { defaultLengthMinutes } returns MutableStateFlow(25)
                every { breakLengthMinutes } returns MutableStateFlow(5)
            },
            mockk<TodayWidgetRefresher>(relaxed = true),
            FeatureFlags.of(FeatureFlag.CLOUD_ACCOUNT to cloudAccountEnabled),
            observeCloudAccount,
        )
}
