package com.mandrecode.tempo.features.settings.domain.usecase

import com.mandrecode.tempo.core.domain.repository.VacationModeRepository
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import javax.inject.Inject
import kotlin.time.Clock

/** Updates app-level vacation mode periods using the injected [Clock] for *today*. */
class UpdateVacationModeUseCase
    @Inject
    constructor(
        private val vacationModeRepository: VacationModeRepository,
        private val clock: Clock,
    ) {
        fun setPaused(paused: Boolean) {
            vacationModeRepository.setPaused(today(), paused)
        }

        fun setPlannedEnd(endInclusive: LocalDate?) {
            vacationModeRepository.setPlannedEnd(today(), endInclusive)
        }

        private fun today(): LocalDate = clock.todayIn(TimeZone.currentSystemDefault())
    }
