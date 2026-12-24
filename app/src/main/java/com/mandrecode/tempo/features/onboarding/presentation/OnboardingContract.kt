package com.mandrecode.tempo.features.onboarding.presentation

import com.mandrecode.tempo.core.domain.model.ThemeMode
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

object OnboardingContract {
    /**
     * The pages, in the order they are shown. Named rather than counted at each call site: the
     * order has changed more than once, and every magic index was somewhere else that had to be
     * found and corrected when it did.
     */
    object Page {
        const val WELCOME = 0
        const val FOCUS = 1
        const val TASKS = 2
        const val ROUTINES = 3
        const val APPEARANCE = 4
    }

    const val PAGE_COUNT = 5

    data class UiState(
        val currentPage: Int = 0,
        val selectedThemeMode: ThemeMode = ThemeMode.SYSTEM,
        val availableThemeModes: ImmutableList<ThemeMode> =
            persistentListOf(ThemeMode.LIGHT, ThemeMode.DARK, ThemeMode.SYSTEM),
        val useTempoColors: Boolean = true,
    ) {
        val isFirstPage: Boolean get() = currentPage == 0
        val isLastPage: Boolean get() = currentPage == PAGE_COUNT - 1
    }

    sealed interface UiEvent {
        data object NextClicked : UiEvent

        data object BackClicked : UiEvent

        data object SkipClicked : UiEvent

        data object FinishClicked : UiEvent

        data class UseTempoColorsToggled(
            val useTempoColors: Boolean,
        ) : UiEvent

        data class ThemeModeSelected(
            val mode: ThemeMode,
        ) : UiEvent
    }

    sealed interface UiEffect {
        data object Exit : UiEffect
    }
}
