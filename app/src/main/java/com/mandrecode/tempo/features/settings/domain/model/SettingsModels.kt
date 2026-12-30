package com.mandrecode.tempo.features.settings.domain.model

import com.mandrecode.tempo.core.domain.model.ThemeMode
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.time.Instant

/** Snapshot of all user preference stores mirrored into Settings state, emitted as one value. */
data class SettingsPreferencesSnapshot(
    val selectedThemeMode: ThemeMode,
    val useTempoColors: Boolean,
    val autoRemoveCompletedTasksEnabled: Boolean,
    val completedTaskRetentionDays: Int,
    val missedReminderCatchUpEnabled: Boolean,
    val missedReminderCatchUpTime: LocalTime,
    val focusSessionLengthMinutes: Int,
    val focusBreakLengthMinutes: Int,
    val vacationModeActive: Boolean,
    val vacationStartDate: LocalDate?,
    val vacationEndDate: LocalDate?,
)

/** Summary of optional cloud account and sync health shown in the main Settings entry row. */
sealed interface SettingsCloudSummary {
    /** `FeatureFlag.CLOUD_ACCOUNT` is disabled in this build. */
    data object Disabled : SettingsCloudSummary

    /** Flag is enabled, but no cloud account exists locally. */
    data object Inactive : SettingsCloudSummary

    /** Account is active and sync is idle. */
    data class Active(
        val lastSuccessfulSyncAt: Instant? = null,
    ) : SettingsCloudSummary

    /** Account is active and a sync cycle is running. */
    data class Syncing(
        val lastSuccessfulSyncAt: Instant? = null,
    ) : SettingsCloudSummary

    /** Account is active and the most recent sync attempt failed. */
    data class Failed(
        val lastSuccessfulSyncAt: Instant? = null,
    ) : SettingsCloudSummary
}
