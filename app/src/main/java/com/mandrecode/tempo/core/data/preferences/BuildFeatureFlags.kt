package com.mandrecode.tempo.core.data.preferences

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.mandrecode.tempo.BuildConfig
import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [FeatureFlags] as this build sets them, with overrides from the hidden Settings feature flags
 * menu.
 *
 * Overrides only count in debug builds: a release build always has the values it was built with,
 * keeps the menu locked, and ignores whatever a preferences file says.
 */
@Singleton
class BuildFeatureFlags internal constructor(
    private val prefs: SharedPreferences,
    override val overridesAllowed: Boolean,
    private val buildValueProvider: (FeatureFlag) -> Boolean,
) : FeatureFlags,
    FeatureFlagOverrides {
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE),
        overridesAllowed = BuildConfig.DEBUG,
        buildValueProvider = ::buildConfigFlagValue,
    )

    override fun isEnabled(flag: FeatureFlag): Boolean =
        resolveFeatureFlag(
            buildValue = buildValue(flag),
            override = override(flag),
            overridesAllowed = overridesAllowed,
        )

    override fun isMenuUnlocked(): Boolean = overridesAllowed && prefs.getBoolean(KEY_MENU_UNLOCKED, false)

    override fun setMenuUnlocked(unlocked: Boolean) {
        if (!overridesAllowed) return
        prefs.edit(commit = true) { putBoolean(KEY_MENU_UNLOCKED, unlocked) }
    }

    override fun buildValue(flag: FeatureFlag): Boolean = buildValueProvider(flag)

    override fun override(flag: FeatureFlag): Boolean? {
        val key = flag.name
        return if (prefs.contains(key)) prefs.getBoolean(key, false) else null
    }

    override fun setOverride(
        flag: FeatureFlag,
        value: Boolean?,
    ) {
        if (!overridesAllowed) return
        prefs.edit(commit = true) { if (value == null) remove(flag.name) else putBoolean(flag.name, value) }
    }

    override fun resetAll() {
        if (!overridesAllowed) return
        prefs.edit(commit = true) {
            FeatureFlag.entries.forEach { remove(it.name) }
        }
    }

    internal companion object {
        const val PREFS = "feature_flag_overrides"
        const val KEY_MENU_UNLOCKED = "__menu_unlocked__"
    }
}

private fun buildConfigFlagValue(flag: FeatureFlag): Boolean =
    when (flag) {
        FeatureFlag.DRIVE_BACKUP -> BuildConfig.FLAG_DRIVE_BACKUP
        FeatureFlag.CLOUD_ACCOUNT -> BuildConfig.FLAG_CLOUD_ACCOUNT
    }

/** Debug-only overrides of [FeatureFlags], for the hidden Settings feature flags menu. */
interface FeatureFlagOverrides {
    /** Whether runtime overrides and the hidden Settings menu are allowed in this build. */
    val overridesAllowed: Boolean

    /** Whether the hidden feature flags menu in Settings is unlocked in this build. */
    fun isMenuUnlocked(): Boolean

    /** Persists whether the hidden feature flags menu is unlocked (no-op when [!overridesAllowed]). */
    fun setMenuUnlocked(unlocked: Boolean)

    /** The value the build was made with. */
    fun buildValue(flag: FeatureFlag): Boolean

    /** The override in force, or null when the flag follows its build value. */
    fun override(flag: FeatureFlag): Boolean?

    /** Overrides [flag], or clears its override when [value] is null. Read at the next app start. */
    fun setOverride(
        flag: FeatureFlag,
        value: Boolean?,
    )

    /** Clears all flag overrides while leaving [isMenuUnlocked] intact. */
    fun resetAll()
}

/** A flag's value: its override where overrides are allowed and one is set, its build value otherwise. */
internal fun resolveFeatureFlag(
    buildValue: Boolean,
    override: Boolean?,
    overridesAllowed: Boolean,
): Boolean = if (overridesAllowed && override != null) override else buildValue
