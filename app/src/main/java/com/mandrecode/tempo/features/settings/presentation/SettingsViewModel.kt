package com.mandrecode.tempo.features.settings.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mandrecode.tempo.features.settings.domain.usecase.ObserveSettingsCloudSummaryUseCase
import com.mandrecode.tempo.features.settings.domain.usecase.ObserveSettingsPreferencesUseCase
import com.mandrecode.tempo.features.settings.domain.usecase.UpdateFocusDefaultsUseCase
import com.mandrecode.tempo.features.settings.domain.usecase.UpdateMissedReminderSettingsUseCase
import com.mandrecode.tempo.features.settings.domain.usecase.UpdateThemeSettingsUseCase
import com.mandrecode.tempo.features.settings.domain.usecase.UpdateVacationModeUseCase
import com.mandrecode.tempo.features.tasks.domain.repository.CompletedTaskRetentionPreferences
import com.mandrecode.tempo.features.tasks.domain.usecase.ConfigureCompletedTaskRetentionUseCase
import com.mandrecode.tempo.util.AppVersionProvider
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel
    @Inject
    constructor(
        private val observeSettingsPreferences: ObserveSettingsPreferencesUseCase,
        private val observeSettingsCloudSummary: ObserveSettingsCloudSummaryUseCase,
        private val updateThemeSettings: UpdateThemeSettingsUseCase,
        private val updateFocusDefaults: UpdateFocusDefaultsUseCase,
        private val configureCompletedTaskRetention: ConfigureCompletedTaskRetentionUseCase,
        private val updateMissedReminderSettings: UpdateMissedReminderSettingsUseCase,
        private val updateVacationMode: UpdateVacationModeUseCase,
        private val appVersionProvider: AppVersionProvider,
        private val backupDelegate: SettingsBackupDelegate,
        private val featureFlagsDelegate: SettingsFeatureFlagsDelegate,
    ) : ViewModel() {
        private val _uiState =
            MutableStateFlow(
                SettingsContract.UiState(
                    cloudSummary = observeSettingsCloudSummary.current(),
                ),
            )
        val uiState: StateFlow<SettingsContract.UiState> = _uiState.asStateFlow()

        private val _uiEffect = Channel<SettingsContract.UiEffect>(Channel.BUFFERED)
        val uiEffect = _uiEffect.receiveAsFlow()

        private val backupHost =
            SettingsBackupDelegate.Host(
                scope = viewModelScope,
                updateState = { transform -> _uiState.update(transform) },
                sendEffect = { effect -> _uiEffect.trySend(effect) },
            )

        init {
            loadVersionInfo()
            observePreferences()
            observeCloudSummary()
            featureFlagsDelegate.start { transform -> _uiState.update(transform) }
        }

        private fun observeCloudSummary() {
            viewModelScope.launch {
                observeSettingsCloudSummary().collect { summary ->
                    _uiState.update { it.copy(cloudSummary = summary) }
                }
            }
        }

        private fun loadVersionInfo() {
            val versionInfo = appVersionProvider.getVersionInfo()
            _uiState.update {
                it.copy(appVersion = versionInfo.displayName)
            }
        }

        private fun observePreferences() {
            viewModelScope.launch {
                observeSettingsPreferences().collect { snapshot ->
                    _uiState.update {
                        it.copy(
                            selectedThemeMode = snapshot.selectedThemeMode,
                            useTempoColors = snapshot.useTempoColors,
                            autoRemoveCompletedTasksEnabled = snapshot.autoRemoveCompletedTasksEnabled,
                            completedTaskRetentionDays = snapshot.completedTaskRetentionDays,
                            missedReminderCatchUpEnabled = snapshot.missedReminderCatchUpEnabled,
                            missedReminderCatchUpTime = snapshot.missedReminderCatchUpTime,
                            focusSessionLengthMinutes = snapshot.focusSessionLengthMinutes,
                            focusBreakLengthMinutes = snapshot.focusBreakLengthMinutes,
                            vacationModeActive = snapshot.vacationModeActive,
                            vacationStartDate = snapshot.vacationStartDate,
                            vacationEndDate = snapshot.vacationEndDate,
                        )
                    }
                }
            }
        }

        fun onEvent(event: SettingsContract.UiEvent) {
            when (event) {
                is SettingsContract.UiEvent.ExportClicked,
                is SettingsContract.UiEvent.ExportDestinationPicked,
                is SettingsContract.UiEvent.ExportCancelled,
                is SettingsContract.UiEvent.ImportClicked,
                is SettingsContract.UiEvent.ImportFilePicked,
                is SettingsContract.UiEvent.ImportPassphraseEntered,
                is SettingsContract.UiEvent.ImportModeChosen,
                is SettingsContract.UiEvent.BackupDialogDismissed,
                -> {
                    backupDelegate.onEvent(event, backupHost)
                }

                is SettingsContract.UiEvent.VersionTapped,
                is SettingsContract.UiEvent.FeatureFlagToggled,
                is SettingsContract.UiEvent.FeatureFlagReset,
                is SettingsContract.UiEvent.ResetAllFeatureFlagsClicked,
                is SettingsContract.UiEvent.HideFeatureFlagsMenuClicked,
                is SettingsContract.UiEvent.RestartAppClicked,
                -> {
                    featureFlagsDelegate.onEvent(
                        event = event,
                        updateState = { transform -> _uiState.update(transform) },
                        sendEffect = { effect -> _uiEffect.trySend(effect) },
                    )
                }

                else -> {
                    onPreferenceEvent(event)
                }
            }
        }

        private fun onPreferenceEvent(event: SettingsContract.UiEvent) {
            when (event) {
                is SettingsContract.UiEvent.ThemeModeSelected -> {
                    updateThemeSettings.setThemeMode(event.mode)
                }

                is SettingsContract.UiEvent.TempoColorsToggled -> {
                    viewModelScope.launch {
                        updateThemeSettings.setUseTempoColors(event.enabled)
                    }
                }

                is SettingsContract.UiEvent.FocusSessionLengthChanged -> {
                    updateFocusDefaults.setSessionLength(event.minutes)
                }

                is SettingsContract.UiEvent.FocusBreakLengthChanged -> {
                    updateFocusDefaults.setBreakLength(event.minutes)
                }

                is SettingsContract.UiEvent.AutoRemoveCompletedTasksToggled -> {
                    updateCompletedTaskRetention(
                        enabled = event.enabled,
                        days = _uiState.value.completedTaskRetentionDays,
                    )
                }

                is SettingsContract.UiEvent.CompletedTaskRetentionDaysChanged -> {
                    updateCompletedTaskRetention(
                        enabled = _uiState.value.autoRemoveCompletedTasksEnabled,
                        days = event.days,
                    )
                }

                is SettingsContract.UiEvent.MissedReminderCatchUpToggled -> {
                    updateMissedReminderSettings.setEnabled(event.enabled)
                }

                is SettingsContract.UiEvent.MissedReminderCatchUpTimeChanged -> {
                    updateMissedReminderSettings.setCatchUpTime(event.time)
                }

                is SettingsContract.UiEvent.VacationModeToggled -> {
                    updateVacationMode.setPaused(event.enabled)
                }

                is SettingsContract.UiEvent.VacationEndDateChanged -> {
                    updateVacationMode.setPlannedEnd(event.endInclusive)
                }

                else -> {
                    Unit
                }
            }
        }

        private fun updateCompletedTaskRetention(
            enabled: Boolean,
            days: Int,
        ) {
            configureCompletedTaskRetention(enabled, days)
            _uiState.update {
                it.copy(
                    autoRemoveCompletedTasksEnabled = enabled,
                    completedTaskRetentionDays = CompletedTaskRetentionPreferences.normalizeRetentionDays(days),
                )
            }
        }
    }
