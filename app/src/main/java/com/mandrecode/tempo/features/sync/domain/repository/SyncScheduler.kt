package com.mandrecode.tempo.features.sync.domain.repository

/** Schedules background, debounced local-change, foreground, and immediate sync runs (#294). */
interface SyncScheduler {
    fun schedulePeriodicIfActive()

    fun scheduleDebounced()

    fun requestForegroundSync()

    fun requestImmediateSync()

    fun cancelAll()
}
