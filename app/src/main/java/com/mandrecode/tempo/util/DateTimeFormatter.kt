package com.mandrecode.tempo.util

import android.content.Context
import android.text.format.DateFormat.is24HourFormat
import com.mandrecode.tempo.R
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.todayIn
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.time.Clock
import java.util.TimeZone as JavaTimeZone

object DateTimeFormatter {
    private const val PATTERN_TIME_24H = "HH:mm"
    private const val PATTERN_TIME_12H = "h:mm a"
    private const val PATTERN_DATE_CURRENT_YEAR = "d MMM"
    private const val PATTERN_DATE_WITH_YEAR = "d MMM yyyy"
    private const val PATTERN_WEEKDAY = "EEEE"

    private data class FormatterKey(
        val pattern: String,
        val locale: Locale,
    )

    private val formattersByThread: ThreadLocal<MutableMap<FormatterKey, SimpleDateFormat>> =
        object : ThreadLocal<MutableMap<FormatterKey, SimpleDateFormat>>() {
            override fun initialValue(): MutableMap<FormatterKey, SimpleDateFormat> = HashMap()
        }

    private val calendarByThread: ThreadLocal<Calendar> =
        object : ThreadLocal<Calendar>() {
            override fun initialValue(): Calendar = Calendar.getInstance()
        }

    enum class Format(
        val pattern24h: String,
        val pattern12h: String,
    ) {
        Short("d MMM yyyy, HH:mm", "d MMM yyyy, h:mm a"),
        Full("E, d MMM yyyy, HH:mm", "E, d MMM yyyy, h:mm a"),
        ;

        internal val pattern24hWithoutYear: String = pattern24h.replace(" yyyy", "")
        internal val pattern12hWithoutYear: String = pattern12h.replace(" yyyy", "")
    }

    fun format(
        dateTime: LocalDateTime,
        format: Format,
        context: Context,
        useNaturalDates: Boolean = false,
    ): String {
        val locale = Locale.getDefault()
        val is24Hour = is24HourFormat(context)
        val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
        val javaTime = localDateTimeToDate(dateTime)

        if (useNaturalDates) {
            val naturalLabelRes =
                when (dateTime.date) {
                    today -> R.string.today
                    today.minus(1, DateTimeUnit.DAY) -> R.string.yesterday
                    today.plus(1, DateTimeUnit.DAY) -> R.string.tomorrow
                    else -> null
                }
            if (naturalLabelRes != null) {
                val timePattern = if (is24Hour) PATTERN_TIME_24H else PATTERN_TIME_12H
                val timeString = formatWithCache(pattern = timePattern, locale = locale, date = javaTime)
                return context.getString(
                    R.string.natural_date_format,
                    context.getString(naturalLabelRes),
                    timeString,
                )
            }
        }

        val showYear = dateTime.year != today.year
        val pattern =
            when {
                is24Hour && showYear -> format.pattern24h
                is24Hour -> format.pattern24hWithoutYear
                showYear -> format.pattern12h
                else -> format.pattern12hWithoutYear
            }

        return formatWithCache(pattern = pattern, locale = locale, date = javaTime)
    }

    /**
     * Time of day in the user's locale, honouring their 12h/24h system preference.
     */
    fun formatTimeOfDay(
        time: LocalTime,
        context: Context,
    ): String {
        val pattern = if (is24HourFormat(context)) PATTERN_TIME_24H else PATTERN_TIME_12H
        return formatWithCache(
            pattern = pattern,
            locale = Locale.getDefault(),
            date = localTimeToDate(time),
        )
    }

    fun formatDate(date: LocalDate): String {
        val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
        val pattern = if (date.year == today.year) PATTERN_DATE_CURRENT_YEAR else PATTERN_DATE_WITH_YEAR
        return formatWithCache(
            pattern = pattern,
            locale = Locale.getDefault(),
            date = localDateToDate(date),
        )
    }

    /** Localized weekday name, e.g. "Wednesday" — used by the Focus summary header. */
    fun formatWeekday(date: LocalDate): String {
        val locale = Locale.getDefault()
        return formatWithCache(
            pattern = PATTERN_WEEKDAY,
            locale = locale,
            date = localDateToDate(date),
        ).replaceFirstChar { it.titlecase(locale) }
    }

    /**
     * Localized date for screen-reader / UI use, optionally collapsing
     * today/yesterday to natural-language strings. Falls back to [formatDate]
     * for anything else.
     */
    fun formatDate(
        date: LocalDate,
        context: Context,
        useNaturalDates: Boolean,
    ): String {
        val natural = if (useNaturalDates) naturalDateOrNull(date, context) else null
        return natural ?: formatDate(date)
    }

    private fun naturalDateOrNull(
        date: LocalDate,
        context: Context,
    ): String? {
        val today = Clock.System.todayIn(TimeZone.currentSystemDefault())
        return when (date) {
            today -> context.getString(R.string.today)
            today.minus(1, DateTimeUnit.DAY) -> context.getString(R.string.yesterday)
            else -> null
        }
    }

    private fun formatWithCache(
        pattern: String,
        locale: Locale,
        date: Date,
    ): String {
        val key = FormatterKey(pattern = pattern, locale = locale)
        val cache = formattersByThread.get() ?: HashMap<FormatterKey, SimpleDateFormat>().also(formattersByThread::set)
        val formatter = cache.getOrPut(key) { SimpleDateFormat(pattern, locale) }
        formatter.timeZone = JavaTimeZone.getDefault()
        return formatter.format(date)
    }

    private fun localDateTimeToDate(dateTime: LocalDateTime): Date =
        withThreadLocalCalendar {
            set(dateTime.year, dateTime.month.number - 1, dateTime.day, dateTime.hour, dateTime.minute, 0)
            set(Calendar.MILLISECOND, 0)
        }

    private fun localDateToDate(date: LocalDate): Date =
        withThreadLocalCalendar {
            set(date.year, date.month.number - 1, date.day, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }

    private fun localTimeToDate(time: LocalTime): Date =
        withThreadLocalCalendar {
            set(Calendar.HOUR_OF_DAY, time.hour)
            set(Calendar.MINUTE, time.minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

    private inline fun withThreadLocalCalendar(block: Calendar.() -> Unit): Date {
        val calendar = calendarByThread.get() ?: Calendar.getInstance().also(calendarByThread::set)
        calendar.clear()
        calendar.timeZone = JavaTimeZone.getDefault()
        calendar.block()
        return calendar.time
    }
}
