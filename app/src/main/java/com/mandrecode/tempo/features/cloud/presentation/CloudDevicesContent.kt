package com.mandrecode.tempo.features.cloud.presentation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.ui.components.ExpressiveSnackbarHost
import com.mandrecode.tempo.core.ui.components.TempoLoadingIndicator
import com.mandrecode.tempo.core.ui.theme.TempoSpacing
import com.mandrecode.tempo.core.ui.theme.emptyStateTitle
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.settings.presentation.SettingsIcon
import com.mandrecode.tempo.features.settings.presentation.SettingsItemPadding
import com.mandrecode.tempo.features.settings.presentation.SettingsRowMinHeight
import com.mandrecode.tempo.features.settings.presentation.SettingsSection
import kotlin.time.Instant

internal const val CLOUD_DEVICES_LIST_TEST_TAG = "cloud_devices_list"
internal const val CLOUD_DEVICES_OFFLINE_CARD_TEST_TAG = "cloud_devices_offline_card"
private const val FULL_ROTATION_DEGREES = 360f
private const val REFRESH_SPIN_DURATION_MS = 550
private const val EMPTY_STATE_TITLE_ALPHA = 0.6f
private const val EMPTY_STATE_SUBTITLE_ALPHA = 0.4f

/**
 * Top-bar refresh action that spins `ic_sync` a full 360° per tap and loops while [isLoading].
 */
@Composable
internal fun CloudDevicesRefreshButton(
    isLoading: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    var tapCount by remember { mutableIntStateOf(0) }
    val rotation = remember { Animatable(0f) }
    val currentIsLoading by rememberUpdatedState(isLoading)

    LaunchedEffect(tapCount) {
        if (tapCount == 0) return@LaunchedEffect
        do {
            rotation.snapTo(0f)
            rotation.animateTo(
                targetValue = FULL_ROTATION_DEGREES,
                animationSpec =
                    tween(
                        durationMillis = REFRESH_SPIN_DURATION_MS,
                        easing = if (currentIsLoading) LinearEasing else FastOutSlowInEasing,
                    ),
            )
            rotation.snapTo(0f)
        } while (currentIsLoading)
    }

    IconButton(
        onClick = {
            tapCount++
            onClick()
        },
        enabled = enabled,
    ) {
        Icon(
            painter = painterResource(id = R.drawable.ic_refresh),
            contentDescription = stringResource(R.string.cloud_account_refresh_devices_action),
            modifier = Modifier.graphicsLayer { rotationZ = rotation.value },
        )
    }
}

/**
 * Pure Compose layout for the Connected Devices submenu inside Tempo account settings.
 */
@Composable
fun CloudDevicesContent(
    uiState: CloudAccountContract.UiState,
    onEvent: (CloudAccountContract.UiEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val snackbarHostState = remember { SnackbarHostState() }
    CloudErrorSnackbarEffect(
        errorMessageRes = uiState.errorMessageRes,
        snackbarHostState = snackbarHostState,
        onDismiss = { onEvent(CloudAccountContract.UiEvent.DismissError) },
    )

    Box(modifier = modifier.fillMaxSize()) {
        CloudDevicesBody(uiState = uiState, onEvent = onEvent)
        ExpressiveSnackbarHost(
            hostState = snackbarHostState,
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding(),
        )
    }

    uiState.pendingRevokeDeviceId?.let { deviceId ->
        RevokeDeviceDialog(
            deviceId = deviceId,
            onConfirm = { onEvent(CloudAccountContract.UiEvent.RevokeDeviceConfirmed) },
            onDismiss = { onEvent(CloudAccountContract.UiEvent.RevokeDeviceDismissed) },
        )
    }
}

@Composable
private fun CloudDevicesBody(
    uiState: CloudAccountContract.UiState,
    onEvent: (CloudAccountContract.UiEvent) -> Unit,
) {
    val navPadding = WindowInsets.navigationBars.asPaddingValues()
    when {
        uiState.devices.isEmpty() && uiState.isLoading -> {
            TempoLoadingIndicator(
                message = stringResource(R.string.cloud_account_devices_loading),
                modifier = Modifier.fillMaxSize().padding(navPadding),
            )
        }

        uiState.devices.isEmpty() -> {
            CloudDevicesEmptyState(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(navPadding)
                        .testTag(CLOUD_DEVICES_LIST_TEST_TAG),
            )
        }

        else -> {
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(navPadding)
                        .padding(horizontal = 16.dp)
                        .padding(top = 24.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                if (uiState.isDevicesRefreshOffline) {
                    CloudDevicesOfflineCard(lastUpdatedAt = uiState.devicesUpdatedAt)
                }
                CloudDevicesSection(uiState = uiState, onEvent = onEvent)
            }
        }
    }
}

@Composable
private fun CloudDevicesSection(
    uiState: CloudAccountContract.UiState,
    onEvent: (CloudAccountContract.UiEvent) -> Unit,
) {
    val context = LocalContext.current
    val deviceIdLabel = stringResource(R.string.cloud_account_device_id_label)
    val deviceCopiedMessage = stringResource(R.string.cloud_account_device_id_copied)

    SettingsSection(
        title = stringResource(R.string.cloud_account_devices_section),
        modifier = Modifier.testTag(CLOUD_DEVICES_LIST_TEST_TAG),
    ) {
        uiState.devices.forEach { device ->
            item {
                CloudDeviceRow(
                    device = device,
                    revokeEnabled = !uiState.isBusy,
                    onCopyIdClick = {
                        copyTextToClipboard(
                            context = context,
                            label = deviceIdLabel,
                            value = device.id,
                            copiedToastMessage = deviceCopiedMessage,
                        )
                    },
                    onRevokeClick = {
                        onEvent(CloudAccountContract.UiEvent.RevokeDeviceClicked(device.id))
                    },
                )
            }
        }
    }
}

@Composable
private fun CloudDevicesOfflineCard(lastUpdatedAt: Instant?) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag(CLOUD_DEVICES_OFFLINE_CARD_TEST_TAG),
    ) {
        Row(
            modifier = Modifier.padding(SettingsItemPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SettingsIcon(
                icon = R.drawable.ic_warning,
                tint = MaterialTheme.colorScheme.error,
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(R.string.cloud_account_devices_offline_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.error,
                )
                lastUpdatedAt?.let { instant ->
                    Text(
                        text = stringResource(R.string.cloud_account_devices_last_updated, formatLastSeen(instant)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = stringResource(R.string.cloud_account_devices_offline_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun CloudDevicesEmptyState(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.padding(horizontal = 32.dp),
        contentAlignment =
            BiasAlignment(
                horizontalBias = 0f,
                verticalBias = TempoSpacing.CENTERED_CONTENT_VERTICAL_BIAS,
            ),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = stringResource(R.string.cloud_account_no_devices),
                style = MaterialTheme.typography.emptyStateTitle,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = EMPTY_STATE_TITLE_ALPHA),
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.cloud_account_no_devices_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = EMPTY_STATE_SUBTITLE_ALPHA),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun CloudDeviceRow(
    device: CloudDevice,
    revokeEnabled: Boolean,
    onCopyIdClick: () -> Unit,
    onRevokeClick: () -> Unit,
) {
    val shortId = device.id.shortenedId()
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = SettingsRowMinHeight)
                .clickable(onClick = onCopyIdClick)
                .padding(SettingsItemPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsIcon(icon = R.drawable.ic_smartphone)
        Spacer(modifier = Modifier.width(16.dp))
        CloudDeviceRowText(
            device = device,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = shortId,
            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!device.isCurrent) {
            IconButton(
                onClick = onRevokeClick,
                enabled = revokeEnabled,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_delete_forever),
                    contentDescription = stringResource(R.string.cloud_account_device_revoke_description, shortId),
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun CloudDeviceRowText(
    device: CloudDevice,
    modifier: Modifier = Modifier,
) {
    val label =
        if (device.isCurrent) {
            stringResource(R.string.cloud_account_device_current)
        } else {
            stringResource(R.string.cloud_account_device_other)
        }
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = stringResource(R.string.cloud_account_device_last_seen, formatLastSeen(device.lastSeenAt)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
