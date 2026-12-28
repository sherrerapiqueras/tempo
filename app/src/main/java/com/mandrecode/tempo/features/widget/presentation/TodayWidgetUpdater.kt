package com.mandrecode.tempo.features.widget.presentation

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.edit
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.updateAll
import com.mandrecode.tempo.BuildConfig
import com.mandrecode.tempo.features.focus.domain.usecase.GetFocusAgendaUseCase
import com.mandrecode.tempo.infrastructure.notifications.RequestCodeGenerator
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/**
 * Keeps placed Today widgets current while the app's process is alive (spec: "Widget stays
 * current").
 *
 * It watches the day's agenda only while at least one widget instance is placed, re-keyed at each
 * local midnight, and redraws the widgets when what they show changes. Zero-widget users pay no
 * DB or agenda overhead on mutations. While the process stays dead, a midnight alarm (see
 * [scheduleMidnightRefresh]) brings the new day in.
 */
@Singleton
class TodayWidgetUpdater
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val getFocusAgenda: GetFocusAgendaUseCase,
        private val clock: Clock,
    ) {
        private val watchLock = Any()
        private var appScope: CoroutineScope? = null
        private var watchJob: Job? = null

        @Volatile
        private var lastScheduledDate: LocalDate? = null

        @Volatile
        private var lastScheduledWidgetCount: Int = 0

        fun start(scope: CoroutineScope) {
            synchronized(watchLock) {
                appScope = scope
                activeInstance = this
            }
            if (hasPlacedWidgets()) {
                startWatchingIfNeeded()
            }
            scope.launch { publishGeneratedPreview() }
        }

        @OptIn(FlowPreview::class)
        internal fun startWatchingIfNeeded() {
            synchronized(watchLock) {
                val scope = appScope ?: return
                if (watchJob?.isActive == true) return
                watchJob =
                    scope.launch {
                        widgetDays(getFocusAgenda, clock)
                            // A bulk edit (clearing completed tasks, an import) settles before one redraw.
                            .debounce(RENDER_DEBOUNCE_MS)
                            // A database that can't be read leaves the widget as it was; it must not take
                            // down whatever process this is running in.
                            .catch { Log.w(TAG, "Unable to watch the day for the widget", it) }
                            .collect { day ->
                                if (!redrawPlacedWidgets()) {
                                    cancelMidnightRefresh()
                                    stopWatching()
                                    return@collect
                                }
                                scheduleMidnightRefresh(day.date)
                            }
                    }
            }
        }

        internal fun stopWatching() {
            synchronized(watchLock) {
                watchJob?.cancel()
                watchJob = null
                lastScheduledDate = null
                lastScheduledWidgetCount = 0
            }
        }

        @Suppress("TooGenericExceptionCaught") // AppWidgetManager failures are best-effort here.
        private fun hasPlacedWidgets(): Boolean =
            try {
                AppWidgetManager
                    .getInstance(context)
                    .getAppWidgetIds(ComponentName(context, QuickAddTaskWidgetReceiver::class.java))
                    .isNotEmpty()
            } catch (e: Exception) {
                Log.w(TAG, "Unable to inspect placed Today widgets", e)
                false
            }

        @Suppress("TooGenericExceptionCaught") // AppWidgetManager failures are best-effort here.
        private suspend fun redrawPlacedWidgets(): Boolean =
            try {
                val hasWidgets = GlanceAppWidgetManager(context).getGlanceIds(TodayWidget::class.java).isNotEmpty()
                if (hasWidgets) {
                    TodayWidget().updateAll(context)
                }
                hasWidgets
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Unable to redraw the Today widget", e)
                true
            }

        /**
         * Asks for one widget update just after the next local midnight, so the new day shows even if
         * the process has died by then. A non-waking, inexact alarm: it costs nothing while the
         * screen is off, and the widget only needs to be right by the time someone looks at it.
         * (Rather than `updatePeriodMillis`, which would start the process every 30 minutes.)
         * Alarms do not survive a reboot, but boot starts the process, which arms it again.
         */
        @Suppress("TooGenericExceptionCaught") // AlarmManager failures are best-effort here.
        private fun scheduleMidnightRefresh(today: LocalDate) {
            try {
                val ids =
                    AppWidgetManager
                        .getInstance(context)
                        .getAppWidgetIds(ComponentName(context, QuickAddTaskWidgetReceiver::class.java))
                if (lastScheduledDate != today || lastScheduledWidgetCount != ids.size) {
                    val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
                    val intent =
                        Intent(context, QuickAddTaskWidgetReceiver::class.java)
                            .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                    val pendingIntent =
                        PendingIntent.getBroadcast(
                            context,
                            RequestCodeGenerator.forTodayWidgetMidnight(),
                            intent,
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                        )
                    if (ids.isEmpty()) {
                        alarmManager.cancel(pendingIntent)
                        lastScheduledDate = null
                        lastScheduledWidgetCount = 0
                    } else {
                        val nextMidnight =
                            today.plus(DatePeriod(days = 1)).atStartOfDayIn(TimeZone.currentSystemDefault())
                        alarmManager.set(
                            AlarmManager.RTC,
                            nextMidnight.toEpochMilliseconds() + MIDNIGHT_SLACK_MS,
                            pendingIntent,
                        )
                        lastScheduledDate = today
                        lastScheduledWidgetCount = ids.size
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Unable to arm the widget's midnight refresh", e)
            }
        }

        @Suppress("TooGenericExceptionCaught") // AlarmManager failures are best-effort here.
        private fun cancelMidnightRefresh() {
            try {
                val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
                val intent =
                    Intent(context, QuickAddTaskWidgetReceiver::class.java)
                        .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                val pendingIntent =
                    PendingIntent.getBroadcast(
                        context,
                        RequestCodeGenerator.forTodayWidgetMidnight(),
                        intent,
                        PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
                    ) ?: return
                alarmManager.cancel(pendingIntent)
                lastScheduledDate = null
                lastScheduledWidgetCount = 0
            } catch (e: Exception) {
                Log.w(TAG, "Unable to cancel the widget's midnight refresh", e)
            }
        }

        /**
         * Hands the launcher's widget picker a preview generated from the real layout (Android 15+).
         * Once per app version: the system rate-limits these, and the layout only changes with one.
         */
        @Suppress("TooGenericExceptionCaught")
        private suspend fun publishGeneratedPreview() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) return
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (prefs.getInt(KEY_PREVIEW_VERSION, -1) == BuildConfig.VERSION_CODE) return
            try {
                val result = GlanceAppWidgetManager(context).setWidgetPreviews(QuickAddTaskWidgetReceiver::class)
                if (result == GlanceAppWidgetManager.SET_WIDGET_PREVIEWS_RESULT_SUCCESS) {
                    prefs.edit { putInt(KEY_PREVIEW_VERSION, BuildConfig.VERSION_CODE) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Unable to publish the widget preview", e)
            }
        }

        companion object {
            @Volatile
            private var activeInstance: TodayWidgetUpdater? = null

            fun onWidgetsEnabled() {
                activeInstance?.startWatchingIfNeeded()
            }

            fun onWidgetsDisabled() {
                activeInstance?.cancelMidnightRefresh()
                activeInstance?.stopWatching()
            }

            private const val TAG = "TodayWidgetUpdater"
            private const val RENDER_DEBOUNCE_MS = 500L

            /** Just past midnight, so the update never lands a moment before the date changes. */
            private const val MIDNIGHT_SLACK_MS = 60_000L
            private const val PREFS = "today_widget"
            private const val KEY_PREVIEW_VERSION = "generated_preview_version"
        }
    }

/**
 * The day the widget shows, as it changes: the Focus agenda for today, then for each following day as
 * its local midnight passes. Shared by the widget's content, which watches it while its session is
 * open, and by [TodayWidgetUpdater], which redraws the widget when it changes after the session has
 * closed.
 */
private val DATE_CHECK_INTERVAL = 15.minutes

@OptIn(ExperimentalCoroutinesApi::class)
internal fun widgetDays(
    getFocusAgenda: GetFocusAgendaUseCase,
    clock: Clock,
): Flow<WidgetDay> =
    flow {
        while (true) {
            val zone = TimeZone.currentSystemDefault()
            val now = clock.now()
            val today = now.toLocalDateTime(zone).date
            emit(today)
            // In slices rather than one sleep to midnight: a time zone or clock change moves
            // midnight, and the date is read again on every wake.
            delay(minOf(today.plus(DatePeriod(days = 1)).atStartOfDayIn(zone) - now, DATE_CHECK_INTERVAL))
        }
    }.distinctUntilChanged()
        .flatMapLatest { date -> getFocusAgenda(date).map { WidgetDay.from(date, it) } }
        .distinctUntilChanged()
