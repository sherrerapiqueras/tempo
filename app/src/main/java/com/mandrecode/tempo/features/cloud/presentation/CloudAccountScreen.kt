package com.mandrecode.tempo.features.cloud.presentation

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel

/**
 * Navigation entry point for the Anonymous Cloud Account page inside Settings (#290, #291).
 */
@Composable
fun CloudAccountScreen(
    modifier: Modifier = Modifier,
    onOpenDriveBackup: () -> Unit = {},
    viewModel: CloudAccountViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val currentOnOpenDriveBackup by rememberUpdatedState(onOpenDriveBackup)

    LaunchedEffect(viewModel) {
        viewModel.uiEffect.collect { effect ->
            when (effect) {
                is CloudAccountContract.UiEffect.ShowMessage -> {
                    @Suppress("LocalContextGetResourceValueCall")
                    Toast.makeText(context, context.getString(effect.messageRes), Toast.LENGTH_SHORT).show()
                }

                CloudAccountContract.UiEffect.NavigateToDriveBackup -> {
                    currentOnOpenDriveBackup()
                }
            }
        }
    }

    CloudAccountContent(
        uiState = uiState,
        onEvent = viewModel::onEvent,
        modifier = modifier,
    )
}
