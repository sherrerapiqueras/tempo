package com.mandrecode.tempo.features.cloud.presentation

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mandrecode.tempo.BuildConfig
import com.mandrecode.tempo.features.cloud.domain.model.GoogleSignInResult
import com.mandrecode.tempo.features.cloud.domain.repository.IdentitySignInGateway
import com.mandrecode.tempo.infrastructure.cloud.CredentialManagerGoogleSignInGateway

/**
 * Navigation entry point for the Anonymous Cloud Account page inside Settings (#290, #291, #292).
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
    val googleSignInGateway: IdentitySignInGateway =
        remember(context) {
            CredentialManagerGoogleSignInGateway(
                context = context,
                webClientId = BuildConfig.TEMPO_GOOGLE_WEB_CLIENT_ID,
            )
        }
    val exportLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/json"),
        ) { uri ->
            if (uri != null) {
                viewModel.onEvent(CloudAccountContract.UiEvent.ExportDestinationPicked(uri))
            } else {
                viewModel.onEvent(CloudAccountContract.UiEvent.ExportCancelled)
            }
        }

    LaunchedEffect(viewModel, googleSignInGateway) {
        viewModel.uiEffect.collect { effect ->
            handleCloudAccountEffect(
                effect = effect,
                context = context,
                googleSignInGateway = googleSignInGateway,
                onEvent = viewModel::onEvent,
                onLaunchExportPicker = exportLauncher::launch,
                onOpenDriveBackup = currentOnOpenDriveBackup,
            )
        }
    }

    CloudAccountContent(
        uiState = uiState,
        onEvent = viewModel::onEvent,
        modifier = modifier,
    )
}

@Suppress("LongParameterList")
private suspend fun handleCloudAccountEffect(
    effect: CloudAccountContract.UiEffect,
    context: android.content.Context,
    googleSignInGateway: IdentitySignInGateway,
    onEvent: (CloudAccountContract.UiEvent) -> Unit,
    onLaunchExportPicker: (String) -> Unit,
    onOpenDriveBackup: () -> Unit,
) {
    when (effect) {
        is CloudAccountContract.UiEffect.ShowMessage -> {
            @Suppress("LocalContextGetResourceValueCall")
            Toast.makeText(context, context.getString(effect.messageRes), Toast.LENGTH_SHORT).show()
        }

        is CloudAccountContract.UiEffect.RequestGoogleIdToken -> {
            when (val result = googleSignInGateway.requestGoogleIdToken()) {
                is GoogleSignInResult.Success -> {
                    onEvent(
                        CloudAccountContract.UiEvent.GoogleCredentialReceived(
                            purpose = effect.purpose,
                            credential = result.credential,
                        ),
                    )
                }

                GoogleSignInResult.Cancelled,
                GoogleSignInResult.NoCredential,
                GoogleSignInResult.NotConfigured,
                GoogleSignInResult.Failed,
                -> {
                    onEvent(CloudAccountContract.UiEvent.GoogleSignInFailed(result))
                }
            }
        }

        is CloudAccountContract.UiEffect.LaunchCloudExportPicker -> {
            onLaunchExportPicker(effect.suggestedFileName)
        }

        CloudAccountContract.UiEffect.NavigateToDriveBackup -> {
            onOpenDriveBackup()
        }
    }
}
