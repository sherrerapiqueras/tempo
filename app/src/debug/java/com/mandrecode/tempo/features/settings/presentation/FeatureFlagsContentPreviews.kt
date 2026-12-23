package com.mandrecode.tempo.features.settings.presentation

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.ui.theme.TempoTheme
import kotlinx.collections.immutable.persistentListOf

private val defaultFlagsState =
    SettingsContract.UiState(
        isFeatureFlagsMenuVisible = true,
        featureFlags =
            persistentListOf(
                SettingsContract.FeatureFlagItemUiState(
                    flag = FeatureFlag.DRIVE_BACKUP,
                    buildValue = true,
                    overrideValue = null,
                    effectiveValue = true,
                ),
                SettingsContract.FeatureFlagItemUiState(
                    flag = FeatureFlag.CLOUD_ACCOUNT,
                    buildValue = true,
                    overrideValue = null,
                    effectiveValue = true,
                ),
            ),
    )

private val overriddenFlagsState =
    SettingsContract.UiState(
        isFeatureFlagsMenuVisible = true,
        featureFlags =
            persistentListOf(
                SettingsContract.FeatureFlagItemUiState(
                    flag = FeatureFlag.DRIVE_BACKUP,
                    buildValue = true,
                    overrideValue = false,
                    effectiveValue = false,
                ),
                SettingsContract.FeatureFlagItemUiState(
                    flag = FeatureFlag.CLOUD_ACCOUNT,
                    buildValue = false,
                    overrideValue = true,
                    effectiveValue = true,
                ),
            ),
    )

@Preview(name = "Feature flags - Default - Light", device = "id:pixel_9", showBackground = true)
@Composable
private fun FeatureFlagsDefaultLightPreview() {
    TempoTheme {
        FeatureFlagsContent(uiState = defaultFlagsState, onEvent = {})
    }
}

@Preview(
    name = "Feature flags - Default - Dark",
    device = "id:pixel_9",
    showBackground = true,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun FeatureFlagsDefaultDarkPreview() {
    TempoTheme {
        FeatureFlagsContent(uiState = defaultFlagsState, onEvent = {})
    }
}

@Preview(name = "Feature flags - Overridden - Light", device = "id:pixel_9", showBackground = true)
@Composable
private fun FeatureFlagsOverriddenLightPreview() {
    TempoTheme {
        FeatureFlagsContent(uiState = overriddenFlagsState, onEvent = {})
    }
}

@Preview(
    name = "Feature flags - Overridden - Dark",
    device = "id:pixel_9",
    showBackground = true,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun FeatureFlagsOverriddenDarkPreview() {
    TempoTheme {
        FeatureFlagsContent(uiState = overriddenFlagsState, onEvent = {})
    }
}
