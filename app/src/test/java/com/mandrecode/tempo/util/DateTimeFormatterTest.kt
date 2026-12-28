package com.mandrecode.tempo.util

import android.content.Context
import android.text.format.DateFormat
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.R
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.todayIn
import org.junit.Test
import java.util.Locale
import kotlin.time.Clock

class DateTimeFormatterTest {
    @Test
    fun `formatEnumPatterns_haveDifferentFormats`() {
        assertThat(DateTimeFormatter.Format.Short.pattern24h)
            .isNotEqualTo(DateTimeFormatter.Format.Full.pattern24h)
    }

    @Test
    fun `formatEnumPatterns_haveDifferent12hFormats`() {
        assertThat(DateTimeFormatter.Format.Short.pattern12h)
            .isNotEqualTo(DateTimeFormatter.Format.Full.pattern12h)
    }

    @Test
    fun `shortFormat_24h_containsExpectedPattern`() {
        assertThat(DateTimeFormatter.Format.Short.pattern24h).contains("HH:mm")
    }

    @Test
    fun `shortFormat_12h_containsExpectedPattern`() {
        assertThat(DateTimeFormatter.Format.Short.pattern12h).contains("h:mm a")
    }

    @Test
    fun `fullFormat_24h_containsDayOfWeek`() {
        assertThat(DateTimeFormatter.Format.Full.pattern24h).startsWith("E")
    }

    @Test
    fun `fullFormat_12h_containsDayOfWeek`() {
        assertThat(DateTimeFormatter.Format.Full.pattern12h).startsWith("E")
    }

    @Test
    fun `shortFormat_containsYear`() {
        assertThat(DateTimeFormatter.Format.Short.pattern24h).contains("yyyy")
        assertThat(DateTimeFormatter.Format.Short.pattern12h).contains("yyyy")
    }

    @Test
    fun `fullFormat_containsYear`() {
        assertThat(DateTimeFormatter.Format.Full.pattern24h).contains("yyyy")
        assertThat(DateTimeFormatter.Format.Full.pattern12h).contains("yyyy")
    }

    @Test
    fun `formatTimeOfDay uses 24h clock when the system prefers it`() {
        withHourFormat(is24Hour = true) { context ->
            assertThat(DateTimeFormatter.formatTimeOfDay(LocalTime(hour = 9, minute = 0), context))
                .isEqualTo("09:00")
            assertThat(DateTimeFormatter.formatTimeOfDay(LocalTime(hour = 21, minute = 5), context))
                .isEqualTo("21:05")
        }
    }

    @Test
    fun `formatTimeOfDay uses 12h clock when the system prefers it`() {
        withHourFormat(is24Hour = false) { context ->
            assertThat(DateTimeFormatter.formatTimeOfDay(LocalTime(hour = 9, minute = 0), context))
                .startsWith("9:00")
            assertThat(DateTimeFormatter.formatTimeOfDay(LocalTime(hour = 21, minute = 5), context))
                .startsWith("9:05")
        }
    }

    @Test
    fun `format uses natural labels for today yesterday and tomorrow`() {
        val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
        withHourFormat(is24Hour = true) { context ->
            every { context.getString(R.string.today) } returns "Today"
            every { context.getString(R.string.yesterday) } returns "Yesterday"
            every { context.getString(R.string.tomorrow) } returns "Tomorrow"
            every { context.getString(R.string.natural_date_format, any(), any()) } answers {
                val args = secondArg<Array<Any>>()
                "${args[0]}, ${args[1]}"
            }

            assertThat(
                DateTimeFormatter.format(
                    LocalDateTime(today, LocalTime(9, 30)),
                    DateTimeFormatter.Format.Short,
                    context,
                    useNaturalDates = true,
                ),
            ).isEqualTo("Today, 09:30")
            assertThat(
                DateTimeFormatter.format(
                    LocalDateTime(today.minus(1, DateTimeUnit.DAY), LocalTime(14, 5)),
                    DateTimeFormatter.Format.Short,
                    context,
                    useNaturalDates = true,
                ),
            ).isEqualTo("Yesterday, 14:05")
            assertThat(
                DateTimeFormatter.format(
                    LocalDateTime(today.plus(1, DateTimeUnit.DAY), LocalTime(8, 0)),
                    DateTimeFormatter.Format.Short,
                    context,
                    useNaturalDates = true,
                ),
            ).isEqualTo("Tomorrow, 08:00")
        }
    }

    @Test
    fun `format and formatDate hide current year and show other years`() {
        val originalLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
        try {
            val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
            val otherYearDate = LocalDate(today.year - 1, 5, 14)
            withHourFormat(is24Hour = true) { context ->
                assertThat(DateTimeFormatter.formatDate(LocalDate(today.year, 5, 14))).isEqualTo("14 May")
                assertThat(DateTimeFormatter.formatDate(otherYearDate)).isEqualTo("14 May ${today.year - 1}")
                assertThat(
                    DateTimeFormatter.format(
                        LocalDateTime(today.year, 5, 14, 16, 45),
                        DateTimeFormatter.Format.Short,
                        context,
                    ),
                ).isEqualTo("14 May, 16:45")
                assertThat(
                    DateTimeFormatter.format(
                        LocalDateTime(otherYearDate, LocalTime(16, 45)),
                        DateTimeFormatter.Format.Short,
                        context,
                    ),
                ).isEqualTo("14 May ${today.year - 1}, 16:45")
            }
        } finally {
            Locale.setDefault(originalLocale)
        }
    }

    @Test
    fun `formatWeekday capitalizes localized weekday`() {
        val originalLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
        try {
            // 2026-07-29 is a Wednesday.
            assertThat(DateTimeFormatter.formatWeekday(LocalDate(2026, 7, 29))).isEqualTo("Wednesday")
        } finally {
            Locale.setDefault(originalLocale)
        }
    }

    private fun withHourFormat(
        is24Hour: Boolean,
        block: (Context) -> Unit,
    ) {
        mockkStatic(DateFormat::class)
        try {
            val context = mockk<Context>()
            every { DateFormat.is24HourFormat(context) } returns is24Hour
            block(context)
        } finally {
            unmockkStatic(DateFormat::class)
        }
    }
}
