package com.mandrecode.tempo.core.data.preferences

import android.content.SharedPreferences
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import io.mockk.every
import io.mockk.mockk
import org.junit.Test

class BuildFeatureFlagsTest {
    @Test
    fun `an override wins where overrides are allowed`() {
        assertThat(resolveFeatureFlag(buildValue = false, override = true, overridesAllowed = true)).isTrue()
        assertThat(resolveFeatureFlag(buildValue = true, override = false, overridesAllowed = true)).isFalse()
    }

    @Test
    fun `a release build ignores overrides`() {
        assertThat(resolveFeatureFlag(buildValue = false, override = true, overridesAllowed = false)).isFalse()
    }

    @Test
    fun `without an override the build value stands`() {
        assertThat(resolveFeatureFlag(buildValue = true, override = null, overridesAllowed = true)).isTrue()
        assertThat(resolveFeatureFlag(buildValue = false, override = null, overridesAllowed = true)).isFalse()
    }

    @Test
    fun `fixed flags report the listed values and treat the rest as off`() {
        assertThat(FeatureFlags.of(FeatureFlag.DRIVE_BACKUP to true).isEnabled(FeatureFlag.DRIVE_BACKUP)).isTrue()
        assertThat(FeatureFlags.of().isEnabled(FeatureFlag.DRIVE_BACKUP)).isFalse()
    }

    @Test
    fun `every flag names the issue that turns it on`() {
        FeatureFlag.entries.forEach { assertThat(it.activationIssue).isGreaterThan(0) }
    }

    @Test
    fun givenDebugBuild_whenMenuUnlockedAndFlagOverridden_thenStatePersists() {
        val prefs = inMemoryPrefs()
        val flags =
            BuildFeatureFlags(
                prefs = prefs,
                overridesAllowed = true,
                buildValueProvider = { false },
            )

        assertThat(flags.overridesAllowed).isTrue()
        assertThat(flags.isMenuUnlocked()).isFalse()
        assertThat(flags.isEnabled(FeatureFlag.DRIVE_BACKUP)).isFalse()

        flags.setMenuUnlocked(true)
        flags.setOverride(FeatureFlag.DRIVE_BACKUP, true)

        assertThat(flags.isMenuUnlocked()).isTrue()
        assertThat(flags.override(FeatureFlag.DRIVE_BACKUP)).isTrue()
        assertThat(flags.isEnabled(FeatureFlag.DRIVE_BACKUP)).isTrue()

        flags.setOverride(FeatureFlag.DRIVE_BACKUP, null)

        assertThat(flags.override(FeatureFlag.DRIVE_BACKUP)).isNull()
        assertThat(flags.isEnabled(FeatureFlag.DRIVE_BACKUP)).isFalse()
    }

    @Test
    fun givenOverriddenFlagsAndUnlockedMenu_whenResetAll_thenOverridesClearedAndMenuRemainsUnlocked() {
        val prefs = inMemoryPrefs()
        val flags =
            BuildFeatureFlags(
                prefs = prefs,
                overridesAllowed = true,
                buildValueProvider = { false },
            )
        flags.setMenuUnlocked(true)
        flags.setOverride(FeatureFlag.DRIVE_BACKUP, true)
        flags.setOverride(FeatureFlag.CLOUD_ACCOUNT, true)

        flags.resetAll()

        assertThat(flags.override(FeatureFlag.DRIVE_BACKUP)).isNull()
        assertThat(flags.override(FeatureFlag.CLOUD_ACCOUNT)).isNull()
        assertThat(flags.isMenuUnlocked()).isTrue()
    }

    @Test
    fun givenReleaseBuildWithStoredPrefs_whenReadOrWritten_thenIgnoresOverridesAndStaysLocked() {
        val store =
            mutableMapOf(
                BuildFeatureFlags.KEY_MENU_UNLOCKED to true,
                FeatureFlag.DRIVE_BACKUP.name to true,
            )
        val prefs = inMemoryPrefs(store)
        val flags =
            BuildFeatureFlags(
                prefs = prefs,
                overridesAllowed = false,
                buildValueProvider = { false },
            )

        assertThat(flags.overridesAllowed).isFalse()
        assertThat(flags.isMenuUnlocked()).isFalse()
        assertThat(flags.isEnabled(FeatureFlag.DRIVE_BACKUP)).isFalse()

        flags.setMenuUnlocked(true)
        flags.setOverride(FeatureFlag.CLOUD_ACCOUNT, true)
        flags.resetAll()

        assertThat(store[FeatureFlag.CLOUD_ACCOUNT.name]).isNull()
        assertThat(store[FeatureFlag.DRIVE_BACKUP.name]).isTrue()
        assertThat(flags.isMenuUnlocked()).isFalse()
    }

    private fun inMemoryPrefs(backingMap: MutableMap<String, Boolean> = mutableMapOf()): SharedPreferences {
        val editor =
            mockk<SharedPreferences.Editor>(relaxed = true) {
                every { putBoolean(any(), any()) } answers {
                    backingMap[firstArg()] = secondArg()
                    this@mockk
                }
                every { remove(any()) } answers {
                    backingMap.remove(firstArg())
                    this@mockk
                }
                every { commit() } returns true
            }
        return mockk {
            every { contains(any()) } answers { backingMap.containsKey(firstArg()) }
            every { getBoolean(any(), any()) } answers { backingMap[firstArg()] ?: secondArg() }
            every { edit() } returns editor
        }
    }
}
