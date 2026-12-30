package com.mandrecode.tempo.features.settings.domain.usecase

import com.mandrecode.tempo.core.data.preferences.ThemePreferencesRepository
import com.mandrecode.tempo.core.domain.model.ThemeMode
import com.mandrecode.tempo.core.domain.model.VacationPeriod
import com.mandrecode.tempo.core.domain.repository.VacationModeRepository
import com.mandrecode.tempo.features.focus.domain.repository.FocusSessionRepository
import com.mandrecode.tempo.features.settings.domain.model.SettingsPreferencesSnapshot
import com.mandrecode.tempo.features.tasks.domain.repository.CompletedTaskRetentionPreferences
import com.mandrecode.tempo.features.tasks.domain.repository.MissedReminderPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import javax.inject.Inject
import kotlin.time.Clock

/**
 * Combines all local preference stores mirrored into the Settings screen into one pure-Kotlin flow.
 *
 * Vacation mode is derived from whether a stored period covers *today* rather than from a stored
 * flag, so an expired period automatically reads as inactive.
 */
class ObserveSettingsPreferencesUseCase
    @Inject
    constructor(
        private val themePreferencesRepository: ThemePreferencesRepository,
        private val completedTaskRetentionPreferences: CompletedTaskRetentionPreferences,
        private val missedReminderPreferences: MissedReminderPreferences,
        private val vacationModeRepository: VacationModeRepository,
        private val focusSessionRepository: FocusSessionRepository,
        private val clock: Clock,
    ) {
        operator fun invoke(): Flow<SettingsPreferencesSnapshot> {
            val appearanceFlow =
                combine(
                    themePreferencesRepository.getThemeMode(),
                    themePreferencesRepository.getUseTempoColors(),
                    focusSessionRepository.defaultLengthMinutes,
                    focusSessionRepository.breakLengthMinutes,
                ) { themeMode, useTempoColors, sessionLength, breakLength ->
                    AppearanceValues(themeMode, useTempoColors, sessionLength, breakLength)
                }
            val behaviorFlow =
                combine(
                    completedTaskRetentionPreferences.isEnabled,
                    completedTaskRetentionPreferences.retentionDays,
                    missedReminderPreferences.isEnabled,
                    missedReminderPreferences.catchUpTime,
                    vacationModeRepository.periods,
                ) { retentionEnabled, retentionDays, catchUpEnabled, catchUpTime, vacationPeriods ->
                    BehaviorValues(retentionEnabled, retentionDays, catchUpEnabled, catchUpTime, vacationPeriods)
                }
            return combine(appearanceFlow, behaviorFlow) { appearance, behavior ->
                val today = clock.todayIn(TimeZone.currentSystemDefault())
                val activeVacation = VacationPeriod.activeOn(behavior.vacationPeriods, today)
                SettingsPreferencesSnapshot(
                    selectedThemeMode = appearance.themeMode,
                    useTempoColors = appearance.useTempoColors,
                    autoRemoveCompletedTasksEnabled = behavior.retentionEnabled,
                    completedTaskRetentionDays =
                        CompletedTaskRetentionPreferences.normalizeRetentionDays(behavior.retentionDays),
                    missedReminderCatchUpEnabled = behavior.catchUpEnabled,
                    missedReminderCatchUpTime = behavior.catchUpTime,
                    focusSessionLengthMinutes = appearance.sessionLengthMinutes,
                    focusBreakLengthMinutes = appearance.breakLengthMinutes,
                    vacationModeActive = activeVacation != null,
                    vacationStartDate = activeVacation?.start,
                    vacationEndDate = activeVacation?.endInclusive,
                )
            }
        }

        private data class AppearanceValues(
            val themeMode: ThemeMode,
            val useTempoColors: Boolean,
            val sessionLengthMinutes: Int,
            val breakLengthMinutes: Int,
        )

        private data class BehaviorValues(
            val retentionEnabled: Boolean,
            val retentionDays: Int,
            val catchUpEnabled: Boolean,
            val catchUpTime: LocalTime,
            val vacationPeriods: List<VacationPeriod>,
        )
    }
