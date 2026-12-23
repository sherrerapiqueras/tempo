package com.mandrecode.tempo.features.settings.presentation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.mandrecode.tempo.R

/**
 * Hidden Settings page for overriding build-time feature flags in debug builds.
 *
 * Adaptive layout: single-column scrollable list rendered inside `SettingsPageScaffold`, which
 * handles rail clearance, content width, and top-bar adaptation identically across compact, medium,
 * and expanded window size classes.
 */
@Composable
internal fun FeatureFlagsContent(
    uiState: SettingsContract.UiState,
    onEvent: (SettingsContract.UiEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasOverrides = uiState.featureFlags.any { it.overrideValue != null }

    Column(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(WindowInsets.navigationBars.asPaddingValues())
                .padding(horizontal = 16.dp)
                .padding(top = 24.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        SettingsSection(title = stringResource(R.string.feature_flags_flags_section_title)) {
            uiState.featureFlags.forEach { flagItem ->
                item {
                    FeatureFlagRowItem(
                        item = flagItem,
                        onToggle = { enabled ->
                            onEvent(SettingsContract.UiEvent.FeatureFlagToggled(flagItem.flag, enabled))
                        },
                        onReset = {
                            onEvent(SettingsContract.UiEvent.FeatureFlagReset(flagItem.flag))
                        },
                    )
                }
            }
        }

        Text(
            text = stringResource(R.string.feature_flags_restart_note),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )

        FeatureFlagsActionsSection(
            hasOverrides = hasOverrides,
            onEvent = onEvent,
        )
    }
}

@Composable
private fun FeatureFlagsActionsSection(
    hasOverrides: Boolean,
    onEvent: (SettingsContract.UiEvent) -> Unit,
) {
    SettingsSection(title = stringResource(R.string.feature_flags_actions_section_title)) {
        item {
            SettingsItem(
                icon = R.drawable.ic_sync,
                title = stringResource(R.string.feature_flags_restart),
                subtitle = stringResource(R.string.feature_flags_restart_description),
                onClick = { onEvent(SettingsContract.UiEvent.RestartAppClicked) },
            )
        }
        item(visible = hasOverrides) {
            SettingsItem(
                icon = R.drawable.ic_history,
                title = stringResource(R.string.feature_flags_reset_all),
                subtitle = stringResource(R.string.feature_flags_reset_all_description),
                onClick = { onEvent(SettingsContract.UiEvent.ResetAllFeatureFlagsClicked) },
            )
        }
        item {
            SettingsItem(
                icon = R.drawable.ic_close,
                title = stringResource(R.string.feature_flags_hide_menu),
                subtitle = stringResource(R.string.feature_flags_hide_menu_description),
                onClick = { onEvent(SettingsContract.UiEvent.HideFeatureFlagsMenuClicked) },
            )
        }
    }
}

@Composable
private fun FeatureFlagRowItem(
    item: SettingsContract.FeatureFlagItemUiState,
    onToggle: (Boolean) -> Unit,
    onReset: () -> Unit,
) {
    val builtLabel =
        stringResource(
            if (item.buildValue) R.string.feature_flags_on else R.string.feature_flags_off,
        )
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = SettingsRowMinHeight)
                .padding(SettingsItemPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = item.flag.name,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = item.flag.description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text =
                    stringResource(
                        R.string.feature_flags_build_value,
                        item.flag.activationIssue,
                        builtLabel,
                    ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (item.overrideValue != null) {
                OverriddenFlagRow(onReset = onReset)
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = item.effectiveValue,
            onCheckedChange = onToggle,
            modifier = Modifier.semantics { contentDescription = item.flag.name },
        )
    }
}

@Composable
private fun OverriddenFlagRow(onReset: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.feature_flags_overridden),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        TextButton(onClick = onReset) {
            Text(text = stringResource(R.string.feature_flags_reset))
        }
    }
}
