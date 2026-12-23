package com.mandrecode.tempo.features.cloud.presentation

import android.widget.Toast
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

    LaunchedEffect(viewModel, googleSignInGateway) {
        viewModel.uiEffect.collect { effect ->
            when (effect) {
                is CloudAccountContract.UiEffect.ShowMessage -> {
                    @Suppress("LocalContextGetResourceValueCall")
                    Toast.makeText(context, context.getString(effect.messageRes), Toast.LENGTH_SHORT).show()
                }

                is CloudAccountContract.UiEffect.RequestGoogleIdToken -> {
                    when (val result = googleSignInGateway.requestGoogleIdToken()) {
                        is GoogleSignInResult.Success -> {
                            viewModel.onEvent(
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
                            viewModel.onEvent(CloudAccountContract.UiEvent.GoogleSignInFailed(result))
                        }
                    }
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
