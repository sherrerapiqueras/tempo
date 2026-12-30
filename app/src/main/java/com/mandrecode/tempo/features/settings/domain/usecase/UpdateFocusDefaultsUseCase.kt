package com.mandrecode.tempo.features.settings.domain.usecase

import com.mandrecode.tempo.features.focus.domain.repository.FocusSessionRepository
import javax.inject.Inject

/** Updates default focus timer and break durations configured in Settings. */
class UpdateFocusDefaultsUseCase
    @Inject
    constructor(
        private val focusSessionRepository: FocusSessionRepository,
    ) {
        fun setSessionLength(minutes: Int) {
            focusSessionRepository.setDefaultLengthMinutes(minutes)
        }

        fun setBreakLength(minutes: Int) {
            focusSessionRepository.setBreakLengthMinutes(minutes)
        }
    }
