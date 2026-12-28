package com.mandrecode.tempo.features.tasks.domain.util

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.domain.model.MonthDayOption
import com.mandrecode.tempo.core.domain.model.Periodicity
import com.mandrecode.tempo.features.tasks.domain.model.Task
import kotlinx.datetime.LocalDateTime
import org.junit.Test
import java.util.TimeZone

class TaskReminderMonthlyRecurrenceTest {
    private val fixedNow = LocalDateTime(2026, 6, 17, 12, 0, 0)

    @Test
    fun `far-past monthly SAME_DAY fast-forwards without day drift from February`() {
        val past = LocalDateTime(2000, 1, 31, 9, 15)
        val task = task(reminderDate = past)

        val result = TaskReminderDateUtil.advanceReminderIfNeeded(task, now = fixedNow)

        // fixedNow is 2026-06-17 12:00: jumping from Jan 31 lands on 2026-06-30 (not 2026-06-28).
        assertThat(result.reminderDate).isEqualTo(LocalDateTime(2026, 6, 30, 9, 15))
    }

    @Test
    fun `far-past monthly interval 3 lands on matching cycle month`() {
        val past = LocalDateTime(2010, 2, 10, 8, 0)
        val task = task(reminderDate = past, periodicityInterval = 3)

        val result = TaskReminderDateUtil.advanceReminderIfNeeded(task, now = fixedNow)

        // Cycle months: Feb, May, Aug, Nov. Next after 2026-06-17 is 2026-08-10.
        assertThat(result.reminderDate).isEqualTo(LocalDateTime(2026, 8, 10, 8, 0))
    }

    @Test
    fun `far-past monthly FIRST_DAY and LAST_DAY preserve month edge`() {
        val past = LocalDateTime(2005, 1, 15, 7, 30)
        val firstDay = task(reminderDate = past, monthDayOption = MonthDayOption.FIRST_DAY)
        val lastDay = task(reminderDate = past, monthDayOption = MonthDayOption.LAST_DAY)

        assertThat(TaskReminderDateUtil.advanceReminderIfNeeded(firstDay, now = fixedNow).reminderDate)
            .isEqualTo(LocalDateTime(2026, 7, 1, 7, 30))
        assertThat(TaskReminderDateUtil.advanceReminderIfNeeded(lastDay, now = fixedNow).reminderDate)
            .isEqualTo(LocalDateTime(2026, 6, 30, 7, 30))
    }

    @Test
    fun `far-past monthly DST boundary preserves local wall-clock time`() {
        val originalZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
        try {
            val past = LocalDateTime(2016, 1, 15, 2, 30)
            val task = task(reminderDate = past)
            val result = TaskReminderDateUtil.advanceReminderIfNeeded(task, now = LocalDateTime(2026, 3, 1, 12, 0))

            // 2026-03-08 is US spring-forward; 2026-03-15 is well after DST and keeps 02:30.
            assertThat(result.reminderDate).isEqualTo(LocalDateTime(2026, 3, 15, 2, 30))
        } finally {
            TimeZone.setDefault(originalZone)
        }
    }

    private fun task(
        reminderDate: LocalDateTime,
        periodicityInterval: Int = 1,
        monthDayOption: MonthDayOption? = null,
    ) = Task(
        id = 1L,
        title = "Monthly Task",
        description = "Test Description",
        reminderDate = reminderDate,
        periodicity = Periodicity.MONTHLY,
        periodicityInterval = periodicityInterval,
        monthDayOption = monthDayOption,
    )
}
