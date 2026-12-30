package com.mandrecode.tempo.features.settings.domain.usecase

import com.mandrecode.tempo.core.data.preferences.ThemePreferencesRepository
import com.mandrecode.tempo.core.domain.model.ThemeMode
import com.mandrecode.tempo.features.settings.domain.repository.SettingsWidgetRefresher
import kotlinx.coroutines.CancellationException
import javax.inject.Inject

/** Updates theme mode and Tempo palette preferences, refreshing placed widgets best-effort. */
class UpdateThemeSettingsUseCase
    @Inject
    constructor(
        private val themePreferencesRepository: ThemePreferencesRepository,
        private val settingsWidgetRefresher: SettingsWidgetRefresher,
    ) {
        fun setThemeMode(mode: ThemeMode) {
            themePreferencesRepository.setThemeMode(mode)
        }

        // Best-effort refresh: failures (e.g. no placed widget instances) must never break the
        // Settings toggle, while coroutine cancellation propagates normally.
        @Suppress("TooGenericExceptionCaught")
        suspend fun setUseTempoColors(enabled: Boolean) {
            themePreferencesRepository.setUseTempoColors(enabled)
            try {
                settingsWidgetRefresher.refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Best-effort widget redraw.
            }
        }
    }
