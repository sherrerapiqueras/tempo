package com.mandrecode.tempo.features.focus.domain.usecase

import com.mandrecode.tempo.core.domain.model.VacationPeriod
import com.mandrecode.tempo.core.domain.repository.DailyFocusActivityRepository
import com.mandrecode.tempo.core.domain.repository.VacationModeRepository
import jakarta.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

/**
 * Consecutive days with at least one completion, counted backwards from today.
 *
 * Forgiving by design, in two specific ways:
 *
 * - A day with nothing scheduled is skipped rather than treated as a break. This mirrors what
 *   `CompletionHistoryUtil.getCurrentStreak` already does for habits outside their repeat days, and
 *   it is why the history can show a quiet square on a day the streak still spans.
 * - Today never breaks the streak, it only extends it. The day is still in progress, so a run built
 *   up to yesterday stays intact until tomorrow.
 * - A day paused by vacation mode is optional, on exactly the terms habits already get: missing one
 *   never breaks the run, and work done on one still counts. Vacation exists so that a break does
 *   not read as failure, and a second streak that it silently broke would be the feature working
 *   against itself.
 *
 * A day with no record at all is treated as a break rather than a skip: nothing was ever completed
 * then, and skipping it would let a streak span arbitrary stretches of inactivity.
 */
class GetFocusStreakUseCase
    @Inject
    constructor(
        private val repository: DailyFocusActivityRepository,
        private val vacationModeRepository: VacationModeRepository,
    ) {
        suspend operator fun invoke(today: LocalDate): Int {
            val vacationPeriods = vacationModeRepository.periods.value
            var streak = 0
            var cursor = today
            var windowEnd = today
            var isToday = true
            var broken = false

            while (!broken) {
                val windowStart = windowEnd.minus(STREAK_WINDOW_DAYS - 1, DateTimeUnit.DAY)
                val byDate = repository.observeRange(windowStart, windowEnd).first().associateBy { it.date }

                while (!broken && cursor >= windowStart) {
                    val day = byDate[cursor]
                    when {
                        day != null && day.hasActivity -> streak++

                        day != null && day.isUnscheduled -> Unit

                        isToday -> Unit

                        // Read after activity, never before it: a day away that you worked anyway is
                        // credited by the first branch rather than quietly skipped by this one.
                        VacationPeriod.activeOn(vacationPeriods, cursor) != null -> Unit

                        else -> broken = true
                    }
                    isToday = false
                    cursor = cursor.minus(1, DateTimeUnit.DAY)
                }

                if (!broken && byDate.isEmpty()) {
                    val skipped = skipEmptyVacationSpan(vacationPeriods, cursor)
                    if (skipped == null) {
                        // Nothing recorded in the window and no vacation covering the boundary.
                        broken = true
                    } else {
                        streak += skipped.second
                        cursor = skipped.first
                    }
                }

                windowEnd = cursor
            }
            return streak
        }

        /**
         * Walks backward across a long/open-ended vacation span in one bounded query instead of
         * issuing empty 90-day queries. Returns `(nextCursor, creditedDays)` or null when no
         * vacation covers [startCursor].
         */
        private suspend fun skipEmptyVacationSpan(
            vacationPeriods: List<VacationPeriod>,
            startCursor: LocalDate,
        ): Pair<LocalDate, Int>? {
            val covering = VacationPeriod.activeOn(vacationPeriods, startCursor) ?: return null
            return if (covering.start >= startCursor) {
                startCursor to 0
            } else {
                val vacationByDate =
                    repository
                        .observeRange(covering.start, startCursor)
                        .first()
                        .associateBy { it.date }
                var cursor = startCursor
                var credited = 0
                while (cursor >= covering.start) {
                    if (vacationByDate[cursor]?.hasActivity == true) credited++
                    cursor = cursor.minus(1, DateTimeUnit.DAY)
                }
                cursor to credited
            }
        }

        private companion object {
            const val STREAK_WINDOW_DAYS = 90
        }
    }
