package com.mandrecode.tempo.features.settings.domain.repository

/**
 * Pure-Kotlin port allowing Settings theme use cases to refresh placed home-screen widgets
 * without depending on Glance or Android framework classes.
 */
fun interface SettingsWidgetRefresher {
    suspend fun refresh()
}
