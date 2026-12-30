package com.mandrecode.tempo.features.settings.domain.usecase

import com.mandrecode.tempo.features.tasks.domain.repository.MissedReminderPreferences
import com.mandrecode.tempo.features.tasks.domain.scheduler.MissedReminderScheduler
import kotlinx.datetime.LocalTime
import javax.inject.Inject

/** Updates missed-reminder catch-up preferences and keeps the scheduler in sync. */
class UpdateMissedReminderSettingsUseCase
    @Inject
    constructor(
        private val missedReminderPreferences: MissedReminderPreferences,
        private val missedReminderScheduler: MissedReminderScheduler,
    ) {
        fun setEnabled(enabled: Boolean) {
            missedReminderPreferences.setEnabled(enabled)
            missedReminderScheduler.sync()
        }

        fun setCatchUpTime(time: LocalTime) {
            missedReminderPreferences.setCatchUpTime(time)
            missedReminderScheduler.sync()
        }
    }
