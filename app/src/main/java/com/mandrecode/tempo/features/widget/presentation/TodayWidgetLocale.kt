package com.mandrecode.tempo.features.widget.presentation

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.text.format.DateFormat
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.number
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone as JavaTimeZone

private data class WidgetFormatterKey(
    val pattern: String,
    val locale: Locale,
)

private val widgetFormattersByThread: ThreadLocal<MutableMap<WidgetFormatterKey, SimpleDateFormat>> =
    object : ThreadLocal<MutableMap<WidgetFormatterKey, SimpleDateFormat>>() {
        override fun initialValue(): MutableMap<WidgetFormatterKey, SimpleDateFormat> = HashMap()
    }

private val widgetCalendarByThread: ThreadLocal<Calendar> =
    object : ThreadLocal<Calendar>() {
        override fun initialValue(): Calendar = Calendar.getInstance()
    }

/**
 * [this] context in the language the user picked for Tempo (Android 13+ per-app language).
 *
 * The widget is often drawn by a process the system started only to update it, and that process's
 * resources follow the system language, not the app's: a Spanish Tempo on an English phone drew an
 * English widget. The app's own language is read back from [LocaleManager] and applied here.
 */
internal fun Context.inAppLanguage(): Context {
    val locales =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getSystemService(LocaleManager::class.java)?.applicationLocales?.takeUnless { it.isEmpty }
        } else {
            null
        }
    return locales?.let { createConfigurationContext(Configuration(resources.configuration).apply { setLocales(it) }) }
        ?: this
}

internal fun Context.widgetLocale(): Locale = resources.configuration.locales[0] ?: Locale.getDefault()

/** "Sunday, 22 Nov" in [context]'s language, which [Locale.getDefault] may not be (see above). */
internal fun widgetDateLabel(
    date: LocalDate,
    context: Context,
): String {
    val locale = context.widgetLocale()
    val time =
        withWidgetCalendar {
            set(date.year, date.month.number - 1, date.day, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
    val weekday =
        formatWidget("EEEE", locale, time).replaceFirstChar { it.titlecase(locale) }
    return "$weekday, ${formatWidget("d MMM", locale, time)}"
}

/** A task's time in [locale], honouring the system's 12/24-hour choice. */
internal fun widgetTimeLabel(
    time: LocalTime,
    locale: Locale,
    is24Hour: Boolean,
): String {
    val date =
        withWidgetCalendar {
            set(Calendar.HOUR_OF_DAY, time.hour)
            set(Calendar.MINUTE, time.minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
    val pattern = if (is24Hour) "HH:mm" else "h:mm a"
    return formatWidget(pattern, locale, date)
}

/** A task's time in [context]'s language, honouring the system's 12/24-hour choice. */
internal fun widgetTimeLabel(
    time: LocalTime,
    context: Context,
): String = widgetTimeLabel(time, context.widgetLocale(), DateFormat.is24HourFormat(context))

private fun formatWidget(
    pattern: String,
    locale: Locale,
    date: Date,
): String {
    val key = WidgetFormatterKey(pattern = pattern, locale = locale)
    val cache =
        widgetFormattersByThread.get() ?: HashMap<WidgetFormatterKey, SimpleDateFormat>().also(
            widgetFormattersByThread::set,
        )
    val formatter = cache.getOrPut(key) { SimpleDateFormat(pattern, locale) }
    formatter.timeZone = JavaTimeZone.getDefault()
    return formatter.format(date)
}

private inline fun withWidgetCalendar(block: Calendar.() -> Unit): Date {
    val calendar = widgetCalendarByThread.get() ?: Calendar.getInstance().also(widgetCalendarByThread::set)
    calendar.clear()
    calendar.timeZone = JavaTimeZone.getDefault()
    calendar.block()
    return calendar.time
}
