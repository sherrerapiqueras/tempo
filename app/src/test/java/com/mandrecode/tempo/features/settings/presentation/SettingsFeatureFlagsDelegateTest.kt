package com.mandrecode.tempo.features.settings.presentation

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.preferences.FeatureFlagOverrides
import com.mandrecode.tempo.core.domain.model.FeatureFlag
import org.junit.Test

class SettingsFeatureFlagsDelegateTest {
    @Test
    fun givenDebugBuildLocked_whenStarted_thenPopulatesFlagsAndKeepsMenuHidden() {
        val overrides = FakeFeatureFlagOverrides(overridesAllowed = true, unlocked = false)
        val delegate = SettingsFeatureFlagsDelegate(overrides)
        var state = SettingsContract.UiState()

        delegate.start { state = it(state) }

        assertThat(state.isFeatureFlagsMenuVisible).isFalse()
        assertThat(state.featureFlags).hasSize(FeatureFlag.entries.size)
        assertThat(state.featureFlags.first().flag).isEqualTo(FeatureFlag.DRIVE_BACKUP)
    }

    @Test
    fun givenDebugBuildAlreadyUnlocked_whenStarted_thenShowsMenu() {
        val overrides = FakeFeatureFlagOverrides(overridesAllowed = true, unlocked = true)
        val delegate = SettingsFeatureFlagsDelegate(overrides)
        var state = SettingsContract.UiState()

        delegate.start { state = it(state) }

        assertThat(state.isFeatureFlagsMenuVisible).isTrue()
    }

    @Test
    fun givenDebugBuild_whenVersionTappedEightTimes_thenFollowsCountdownUnlockAndAlreadyUnlockedFlow() {
        val overrides = FakeFeatureFlagOverrides(overridesAllowed = true, unlocked = false)
        val delegate = SettingsFeatureFlagsDelegate(overrides)
        var state = SettingsContract.UiState()
        val effects = mutableListOf<SettingsContract.UiEffect>()
        delegate.start { state = it(state) }

        // Taps 1..3: silent
        repeat(3) {
            delegate.onEvent(SettingsContract.UiEvent.VersionTapped, { state = it(state) }, { effects += it })
        }
        assertThat(effects).isEmpty()
        assertThat(state.isFeatureFlagsMenuVisible).isFalse()

        // Taps 4..6: countdown 3, 2, 1
        repeat(3) {
            delegate.onEvent(SettingsContract.UiEvent.VersionTapped, { state = it(state) }, { effects += it })
        }
        assertThat(effects)
            .containsExactly(
                SettingsContract.UiEffect.ShowFeatureFlagsCountdown(3),
                SettingsContract.UiEffect.ShowFeatureFlagsCountdown(2),
                SettingsContract.UiEffect.ShowFeatureFlagsCountdown(1),
            ).inOrder()
        assertThat(state.isFeatureFlagsMenuVisible).isFalse()

        // Tap 7: unlock and persist
        delegate.onEvent(SettingsContract.UiEvent.VersionTapped, { state = it(state) }, { effects += it })
        assertThat(state.isFeatureFlagsMenuVisible).isTrue()
        assertThat(overrides.isMenuUnlocked()).isTrue()
        assertThat(effects.last()).isEqualTo(SettingsContract.UiEffect.ShowFeatureFlagsUnlocked)

        // Tap 8: already unlocked
        delegate.onEvent(SettingsContract.UiEvent.VersionTapped, { state = it(state) }, { effects += it })
        assertThat(state.isFeatureFlagsMenuVisible).isTrue()
        assertThat(effects.last()).isEqualTo(SettingsContract.UiEffect.ShowFeatureFlagsAlreadyUnlocked)
    }

    @Test
    fun givenReleaseBuild_whenVersionTappedOrFlagEventsSent_thenEverythingIsNoOp() {
        val overrides = FakeFeatureFlagOverrides(overridesAllowed = false, unlocked = true)
        val delegate = SettingsFeatureFlagsDelegate(overrides)
        var state = SettingsContract.UiState()
        val effects = mutableListOf<SettingsContract.UiEffect>()

        delegate.start { state = it(state) }
        assertThat(state.isFeatureFlagsMenuVisible).isFalse()
        assertThat(state.featureFlags).isEmpty()

        listOf(
            SettingsContract.UiEvent.VersionTapped,
            SettingsContract.UiEvent.FeatureFlagToggled(FeatureFlag.DRIVE_BACKUP, false),
            SettingsContract.UiEvent.FeatureFlagReset(FeatureFlag.DRIVE_BACKUP),
            SettingsContract.UiEvent.ResetAllFeatureFlagsClicked,
            SettingsContract.UiEvent.HideFeatureFlagsMenuClicked,
            SettingsContract.UiEvent.RestartAppClicked,
        ).forEach { event ->
            delegate.onEvent(event, { state = it(state) }, { effects += it })
        }

        assertThat(state.isFeatureFlagsMenuVisible).isFalse()
        assertThat(state.featureFlags).isEmpty()
        assertThat(effects).isEmpty()
        assertThat(overrides.override(FeatureFlag.DRIVE_BACKUP)).isNull()
    }

    @Test
    fun givenDebugBuild_whenFlagToggledResetAndResetAll_thenUpdatesOverridesAndPreservesUnlock() {
        val overrides =
            FakeFeatureFlagOverrides(
                overridesAllowed = true,
                unlocked = true,
                buildValues = mapOf(FeatureFlag.DRIVE_BACKUP to true, FeatureFlag.CLOUD_ACCOUNT to false),
            )
        val delegate = SettingsFeatureFlagsDelegate(overrides)
        var state = SettingsContract.UiState()
        delegate.start { state = it(state) }

        delegate.onEvent(
            SettingsContract.UiEvent.FeatureFlagToggled(FeatureFlag.DRIVE_BACKUP, false),
            { state = it(state) },
            {},
        )
        delegate.onEvent(
            SettingsContract.UiEvent.FeatureFlagToggled(FeatureFlag.CLOUD_ACCOUNT, true),
            { state = it(state) },
            {},
        )
        assertThat(overrides.override(FeatureFlag.DRIVE_BACKUP)).isFalse()
        assertThat(overrides.override(FeatureFlag.CLOUD_ACCOUNT)).isTrue()
        assertThat(state.featureFlags.first { it.flag == FeatureFlag.DRIVE_BACKUP }.effectiveValue).isFalse()
        assertThat(state.featureFlags.first { it.flag == FeatureFlag.CLOUD_ACCOUNT }.effectiveValue).isTrue()

        delegate.onEvent(
            SettingsContract.UiEvent.FeatureFlagReset(FeatureFlag.DRIVE_BACKUP),
            { state = it(state) },
            {},
        )
        assertThat(overrides.override(FeatureFlag.DRIVE_BACKUP)).isNull()
        assertThat(overrides.override(FeatureFlag.CLOUD_ACCOUNT)).isTrue()
        assertThat(state.featureFlags.first { it.flag == FeatureFlag.DRIVE_BACKUP }.effectiveValue).isTrue()

        delegate.onEvent(SettingsContract.UiEvent.ResetAllFeatureFlagsClicked, { state = it(state) }, {})
        assertThat(overrides.override(FeatureFlag.CLOUD_ACCOUNT)).isNull()
        assertThat(overrides.isMenuUnlocked()).isTrue()
        assertThat(state.isFeatureFlagsMenuVisible).isTrue()
        assertThat(state.featureFlags.all { it.overrideValue == null }).isTrue()
    }

    @Test
    fun givenUnlockedMenu_whenHideAndRestartClicked_thenHidesMenuResetsTapCountAndEmitsRestart() {
        val overrides = FakeFeatureFlagOverrides(overridesAllowed = true, unlocked = true)
        val delegate = SettingsFeatureFlagsDelegate(overrides)
        var state = SettingsContract.UiState()
        val effects = mutableListOf<SettingsContract.UiEffect>()
        delegate.start { state = it(state) }

        delegate.onEvent(SettingsContract.UiEvent.RestartAppClicked, { state = it(state) }, { effects += it })
        assertThat(effects).containsExactly(SettingsContract.UiEffect.RestartApp)

        effects.clear()
        delegate.onEvent(SettingsContract.UiEvent.HideFeatureFlagsMenuClicked, { state = it(state) }, { effects += it })
        assertThat(overrides.isMenuUnlocked()).isFalse()
        assertThat(state.isFeatureFlagsMenuVisible).isFalse()

        // After hiding, taps start over from 1 (taps 1..3 are silent again).
        repeat(3) {
            delegate.onEvent(SettingsContract.UiEvent.VersionTapped, { state = it(state) }, { effects += it })
        }
        assertThat(effects).isEmpty()
    }

    private class FakeFeatureFlagOverrides(
        override val overridesAllowed: Boolean,
        private var unlocked: Boolean,
        private val buildValues: Map<FeatureFlag, Boolean> = emptyMap(),
    ) : FeatureFlagOverrides {
        private val overrides = mutableMapOf<FeatureFlag, Boolean>()

        override fun isMenuUnlocked(): Boolean = overridesAllowed && unlocked

        override fun setMenuUnlocked(unlocked: Boolean) {
            if (!overridesAllowed) return
            this.unlocked = unlocked
        }

        override fun buildValue(flag: FeatureFlag): Boolean = buildValues[flag] ?: false

        override fun override(flag: FeatureFlag): Boolean? = overrides[flag]

        override fun setOverride(
            flag: FeatureFlag,
            value: Boolean?,
        ) {
            if (!overridesAllowed) return
            if (value == null) overrides.remove(flag) else overrides[flag] = value
        }

        override fun resetAll() {
            if (!overridesAllowed) return
            overrides.clear()
        }
    }
}
