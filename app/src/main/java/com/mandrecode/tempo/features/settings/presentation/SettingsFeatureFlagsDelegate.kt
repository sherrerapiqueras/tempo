package com.mandrecode.tempo.features.settings.presentation

import com.mandrecode.tempo.core.data.preferences.FeatureFlagOverrides
import com.mandrecode.tempo.core.domain.model.FeatureFlag
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import javax.inject.Inject

/**
 * Owns the hidden 7-tap Feature flags menu in Settings for [SettingsViewModel].
 *
 * When [FeatureFlagOverrides.overridesAllowed] is `false` (release builds), every event is a
 * complete no-op and the menu stays permanently locked and hidden.
 */
class SettingsFeatureFlagsDelegate
    @Inject
    constructor(
        private val overrides: FeatureFlagOverrides,
    ) {
        private var tapCount = 0

        /** Populates the initial feature flag state and menu visibility. */
        fun start(updateState: ((SettingsContract.UiState) -> SettingsContract.UiState) -> Unit) {
            val allowed = overrides.overridesAllowed
            updateState { state ->
                state.copy(
                    featureFlags = if (allowed) buildItems() else persistentListOf(),
                    isFeatureFlagsMenuVisible = allowed && overrides.isMenuUnlocked(),
                )
            }
        }

        fun onEvent(
            event: SettingsContract.UiEvent,
            updateState: ((SettingsContract.UiState) -> SettingsContract.UiState) -> Unit,
            sendEffect: (SettingsContract.UiEffect) -> Unit,
        ) {
            if (!overrides.overridesAllowed) return
            when (event) {
                SettingsContract.UiEvent.VersionTapped -> {
                    handleVersionTapped(updateState, sendEffect)
                }

                is SettingsContract.UiEvent.FeatureFlagToggled -> {
                    overrides.setOverride(event.flag, event.enabled)
                    refreshFlags(updateState)
                }

                is SettingsContract.UiEvent.FeatureFlagReset -> {
                    overrides.setOverride(event.flag, null)
                    refreshFlags(updateState)
                }

                SettingsContract.UiEvent.ResetAllFeatureFlagsClicked -> {
                    overrides.resetAll()
                    refreshFlags(updateState)
                }

                SettingsContract.UiEvent.HideFeatureFlagsMenuClicked -> {
                    tapCount = 0
                    overrides.setMenuUnlocked(false)
                    updateState { it.copy(isFeatureFlagsMenuVisible = false) }
                }

                SettingsContract.UiEvent.RestartAppClicked -> {
                    sendEffect(SettingsContract.UiEffect.RestartApp)
                }

                else -> {
                    Unit
                }
            }
        }

        private fun handleVersionTapped(
            updateState: ((SettingsContract.UiState) -> SettingsContract.UiState) -> Unit,
            sendEffect: (SettingsContract.UiEffect) -> Unit,
        ) {
            if (overrides.isMenuUnlocked()) {
                sendEffect(SettingsContract.UiEffect.ShowFeatureFlagsAlreadyUnlocked)
                return
            }
            tapCount++
            when {
                tapCount >= UNLOCK_TAP_COUNT -> {
                    tapCount = 0
                    overrides.setMenuUnlocked(true)
                    updateState { state ->
                        state.copy(
                            featureFlags = buildItems(),
                            isFeatureFlagsMenuVisible = true,
                        )
                    }
                    sendEffect(SettingsContract.UiEffect.ShowFeatureFlagsUnlocked)
                }

                tapCount >= COUNTDOWN_START_TAP -> {
                    sendEffect(
                        SettingsContract.UiEffect.ShowFeatureFlagsCountdown(
                            stepsRemaining = UNLOCK_TAP_COUNT - tapCount,
                        ),
                    )
                }
            }
        }

        private fun refreshFlags(updateState: ((SettingsContract.UiState) -> SettingsContract.UiState) -> Unit) {
            val items = buildItems()
            updateState { it.copy(featureFlags = items) }
        }

        private fun buildItems(): ImmutableList<SettingsContract.FeatureFlagItemUiState> =
            FeatureFlag.entries
                .map { flag ->
                    val buildValue = overrides.buildValue(flag)
                    val overrideValue = overrides.override(flag)
                    SettingsContract.FeatureFlagItemUiState(
                        flag = flag,
                        buildValue = buildValue,
                        overrideValue = overrideValue,
                        effectiveValue = overrideValue ?: buildValue,
                    )
                }.toImmutableList()

        internal companion object {
            const val UNLOCK_TAP_COUNT = 7
            const val COUNTDOWN_START_TAP = 4
        }
    }
