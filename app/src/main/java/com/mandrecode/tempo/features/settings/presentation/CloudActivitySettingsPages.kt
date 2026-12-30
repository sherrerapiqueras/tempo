package com.mandrecode.tempo.features.settings.presentation

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mandrecode.tempo.R
import com.mandrecode.tempo.features.cloud.presentation.CloudActivityContent
import com.mandrecode.tempo.features.cloud.presentation.CloudActivityContract
import com.mandrecode.tempo.features.cloud.presentation.CloudActivityViewModel
import com.mandrecode.tempo.features.cloud.presentation.CloudRawLogsContent
import com.mandrecode.tempo.features.cloud.presentation.copyTextToClipboard

@Composable
internal fun CloudActivitySettingsPage(
    uiState: SettingsContract.UiState,
    isForeground: Boolean,
    onPageChange: (SettingsPage) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (uiState.isCloudAccountAvailable) {
        CloudActivityPageContent(
            isForeground = isForeground,
            onBackClick = { onPageChange(SettingsPage.CLOUD_ACCOUNT) },
            onOpenRawLogs = { onPageChange(SettingsPage.CLOUD_RAW_LOGS) },
            modifier = modifier,
        )
    } else {
        val currentOnPageChange by rememberUpdatedState(onPageChange)
        LaunchedEffect(Unit) { currentOnPageChange(SettingsPage.MAIN) }
    }
}

@Composable
internal fun CloudRawLogsSettingsPage(
    uiState: SettingsContract.UiState,
    isForeground: Boolean,
    onPageChange: (SettingsPage) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (uiState.isCloudAccountAvailable) {
        CloudRawLogsPageContent(
            isForeground = isForeground,
            onBackClick = { onPageChange(SettingsPage.CLOUD_ACTIVITY) },
            modifier = modifier,
        )
    } else {
        val currentOnPageChange by rememberUpdatedState(onPageChange)
        LaunchedEffect(Unit) { currentOnPageChange(SettingsPage.MAIN) }
    }
}

@Composable
private fun CloudActivityPageContent(
    isForeground: Boolean,
    onBackClick: () -> Unit,
    onOpenRawLogs: () -> Unit,
    modifier: Modifier = Modifier,
    activityViewModel: CloudActivityViewModel = viewModel(),
) {
    val activityState by activityViewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val clearedMessage = stringResource(R.string.cloud_activity_cleared_message)

    LaunchedEffect(activityViewModel, isForeground) {
        if (!isForeground) return@LaunchedEffect
        activityViewModel.uiEffect.collect { effect ->
            if (effect is CloudActivityContract.UiEffect.LogCleared) {
                snackbarHostState.showSnackbar(clearedMessage)
            }
        }
    }

    SettingsPageScaffold(
        title = stringResource(R.string.cloud_activity_title),
        showBackButton = true,
        showTitle = true,
        onBackClick = onBackClick,
        actions = {
            if (!activityState.snapshot.isEmpty) {
                IconButton(
                    onClick = { activityViewModel.onEvent(CloudActivityContract.UiEvent.ClearClicked) },
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_delete_forever),
                        contentDescription = stringResource(R.string.cloud_activity_clear_action),
                    )
                }
            }
        },
        modifier = modifier,
    ) { padding ->
        CloudActivityContent(
            uiState = if (isForeground) activityState else activityState.copy(showClearConfirmDialog = false),
            onEvent = activityViewModel::onEvent,
            onOpenRawLogs = onOpenRawLogs,
            snackbarHostState = snackbarHostState,
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
private fun CloudRawLogsPageContent(
    isForeground: Boolean,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    activityViewModel: CloudActivityViewModel = viewModel(),
) {
    val activityState by activityViewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = LocalContext.current
    val copyLabel = stringResource(R.string.cloud_raw_logs_title)
    val copiedMessage = stringResource(R.string.cloud_raw_logs_copied_message)
    val clearedMessage = stringResource(R.string.cloud_activity_cleared_message)

    LaunchedEffect(activityViewModel, isForeground) {
        if (!isForeground) return@LaunchedEffect
        activityViewModel.uiEffect.collect { effect ->
            when (effect) {
                is CloudActivityContract.UiEffect.CopyToClipboard -> {
                    copyTextToClipboard(
                        context = context,
                        label = copyLabel,
                        value = effect.text,
                        copiedToastMessage = copiedMessage,
                        showLegacyToast = false,
                    )
                    snackbarHostState.showSnackbar(copiedMessage)
                }

                CloudActivityContract.UiEffect.LogCleared -> {
                    snackbarHostState.showSnackbar(clearedMessage)
                }
            }
        }
    }

    SettingsPageScaffold(
        title = stringResource(R.string.cloud_raw_logs_title),
        showBackButton = true,
        showTitle = true,
        onBackClick = onBackClick,
        actions = {
            if (!activityState.snapshot.isEmpty) {
                CloudRawLogsTopBarActions(
                    onCopyClick = { activityViewModel.onEvent(CloudActivityContract.UiEvent.CopyRawLogClicked) },
                    onClearClick = { activityViewModel.onEvent(CloudActivityContract.UiEvent.ClearClicked) },
                )
            }
        },
        modifier = modifier,
    ) { padding ->
        CloudRawLogsContent(
            uiState = if (isForeground) activityState else activityState.copy(showClearConfirmDialog = false),
            onEvent = activityViewModel::onEvent,
            snackbarHostState = snackbarHostState,
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
private fun CloudRawLogsTopBarActions(
    onCopyClick: () -> Unit,
    onClearClick: () -> Unit,
) {
    Row {
        IconButton(onClick = onCopyClick) {
            Icon(
                painter = painterResource(id = R.drawable.ic_content_copy),
                contentDescription = stringResource(R.string.cloud_raw_logs_copy_action),
            )
        }
        IconButton(onClick = onClearClick) {
            Icon(
                painter = painterResource(id = R.drawable.ic_delete_forever),
                contentDescription = stringResource(R.string.cloud_activity_clear_action),
            )
        }
    }
}
