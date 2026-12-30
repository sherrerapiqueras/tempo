package com.mandrecode.tempo.features.settings.presentation

import android.widget.Toast
import androidx.activity.ExperimentalActivityApi
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.ui.glass.ambientBackground
import com.mandrecode.tempo.core.ui.theme.TempoMotionTokens
import com.mandrecode.tempo.features.cloud.presentation.CloudAccountContract
import com.mandrecode.tempo.features.cloud.presentation.CloudAccountScreen
import com.mandrecode.tempo.features.cloud.presentation.CloudAccountViewModel
import com.mandrecode.tempo.features.cloud.presentation.CloudDevicesContent
import com.mandrecode.tempo.features.cloud.presentation.CloudDevicesRefreshButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    onBackClick: () -> Unit,
    onOnboardingClick: () -> Unit,
    modifier: Modifier = Modifier,
    showBackButton: Boolean = true,
    showTitle: Boolean = true,
    viewModel: SettingsViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val exportLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.CreateDocument("application/json"),
        ) { uri ->
            if (uri != null) {
                viewModel.onEvent(SettingsContract.UiEvent.ExportDestinationPicked(uri))
            } else {
                viewModel.onEvent(SettingsContract.UiEvent.ExportCancelled)
            }
        }
    val importLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocument(),
        ) { uri ->
            uri?.let { viewModel.onEvent(SettingsContract.UiEvent.ImportFilePicked(it)) }
        }

    LaunchedEffect(viewModel) {
        var activeToast: Toast? = null
        val showReplacingToast: (String) -> Unit = { message ->
            activeToast?.cancel()
            activeToast = Toast.makeText(context, message, Toast.LENGTH_SHORT).also { it.show() }
        }
        viewModel.uiEffect.collect { effect ->
            handleSettingsEffect(
                effect = effect,
                context = context,
                launchExport = exportLauncher::launch,
                launchImport = { importLauncher.launch(arrayOf("application/json", "application/octet-stream")) },
                showReplacingToast = showReplacingToast,
            )
        }
    }

    SettingsScaffold(
        uiState = uiState,
        onEvent = viewModel::onEvent,
        onBackClick = onBackClick,
        onOnboardingClick = onOnboardingClick,
        modifier = modifier,
        showBackButton = showBackButton,
        showTitle = showTitle,
    )
}

/** The pages Settings shows inside its own overlay. */
internal enum class SettingsPage {
    MAIN,
    CLOUD_ACCOUNT,
    CLOUD_DEVICES,
    CLOUD_ACTIVITY,
    CLOUD_RAW_LOGS,
    FEATURE_FLAGS,
}

/**
 * Settings and its inner pages. An inner page slides in over the main one inside the Settings
 * overlay rather than as a route of its own.
 */
@Composable
internal fun SettingsScaffold(
    uiState: SettingsContract.UiState,
    onEvent: (SettingsContract.UiEvent) -> Unit,
    onBackClick: () -> Unit,
    onOnboardingClick: () -> Unit,
    modifier: Modifier = Modifier,
    showBackButton: Boolean = true,
    showTitle: Boolean = true,
) {
    var page by rememberSaveable { mutableStateOf(SettingsPage.MAIN) }
    val pageStates = rememberSaveableStateHolder()
    val scope = rememberCoroutineScope()
    val widthPx =
        with(LocalDensity.current) {
            LocalWindowInfo.current.containerSize.width
                .toFloat()
        }
    val targetInner = page.levelOnePage()
    val targetSub = page.levelTwoPage()
    val targetThird = page.takeIf { it == SettingsPage.CLOUD_RAW_LOGS }
    val (activeInnerPage, innerOffsetX) = rememberOverlaySlidePage(targetInner, widthPx)
    val (activeSubPage, subOffsetX) = rememberOverlaySlidePage(targetSub, widthPx)
    val (activeThirdPage, thirdOffsetX) = rememberOverlaySlidePage(targetThird, widthPx)

    InnerPagePredictiveBackHandler(
        enabled = targetInner != null && targetSub == null && targetThird == null,
        widthPx = widthPx,
        innerOffsetX = innerOffsetX,
        scope = scope,
        onNavigateBack = { page = SettingsPage.MAIN },
    )
    InnerPagePredictiveBackHandler(
        enabled = targetSub != null && targetThird == null,
        widthPx = widthPx,
        innerOffsetX = subOffsetX,
        scope = scope,
        onNavigateBack = { page = SettingsPage.CLOUD_ACCOUNT },
    )
    InnerPagePredictiveBackHandler(
        enabled = targetThird != null,
        widthPx = widthPx,
        innerOffsetX = thirdOffsetX,
        scope = scope,
        onNavigateBack = { page = SettingsPage.CLOUD_ACTIVITY },
    )

    SettingsPagesStack(
        stackState =
            SettingsPagesStackState(
                foregroundPage = page,
                activeInnerPage = activeInnerPage,
                activeSubPage = activeSubPage,
                activeThirdPage = activeThirdPage,
                innerOffsetX = innerOffsetX,
                subOffsetX = subOffsetX,
                thirdOffsetX = thirdOffsetX,
                widthPx = widthPx,
            ),
        pageStates = pageStates,
        uiState = uiState,
        onEvent = onEvent,
        showBackButton = showBackButton,
        showTitle = showTitle,
        onBackClick = onBackClick,
        onOnboardingClick = onOnboardingClick,
        onPageChange = { page = it },
        modifier = modifier,
    )
}

private fun SettingsPage.levelOnePage(): SettingsPage? =
    when (this) {
        SettingsPage.MAIN -> null

        SettingsPage.CLOUD_ACCOUNT,
        SettingsPage.CLOUD_DEVICES,
        SettingsPage.CLOUD_ACTIVITY,
        SettingsPage.CLOUD_RAW_LOGS,
        -> SettingsPage.CLOUD_ACCOUNT

        SettingsPage.FEATURE_FLAGS -> SettingsPage.FEATURE_FLAGS
    }

private fun SettingsPage.levelTwoPage(): SettingsPage? =
    when (this) {
        SettingsPage.CLOUD_DEVICES -> SettingsPage.CLOUD_DEVICES
        SettingsPage.CLOUD_ACTIVITY, SettingsPage.CLOUD_RAW_LOGS -> SettingsPage.CLOUD_ACTIVITY
        else -> null
    }

private data class SettingsPagesStackState(
    val foregroundPage: SettingsPage,
    val activeInnerPage: SettingsPage?,
    val activeSubPage: SettingsPage?,
    val activeThirdPage: SettingsPage?,
    val innerOffsetX: Animatable<Float, *>,
    val subOffsetX: Animatable<Float, *>,
    val thirdOffsetX: Animatable<Float, *>,
    val widthPx: Float,
)

@Suppress("LongParameterList")
@Composable
private fun SettingsPagesStack(
    stackState: SettingsPagesStackState,
    pageStates: SaveableStateHolder,
    uiState: SettingsContract.UiState,
    onEvent: (SettingsContract.UiEvent) -> Unit,
    showBackButton: Boolean,
    showTitle: Boolean,
    onBackClick: () -> Unit,
    onOnboardingClick: () -> Unit,
    onPageChange: (SettingsPage) -> Unit,
    modifier: Modifier = Modifier,
) {
    val renderPage: @Composable (SettingsPage, Modifier) -> Unit = { page, pageModifier ->
        pageStates.SaveableStateProvider(page) {
            SettingsPageContent(
                page = page,
                isForeground = page == stackState.foregroundPage,
                uiState = uiState,
                onEvent = onEvent,
                showBackButton = showBackButton,
                showTitle = showTitle,
                onBackClick = onBackClick,
                onOnboardingClick = onOnboardingClick,
                onPageChange = onPageChange,
                modifier = pageModifier,
            )
        }
    }

    Box(modifier = modifier.fillMaxSize().ambientBackground()) {
        renderPage(
            SettingsPage.MAIN,
            underlayModifier(stackState.activeInnerPage, stackState.innerOffsetX, stackState.widthPx),
        )
        stackState.activeInnerPage?.let { shownInner ->
            SlidingOverlayLayer(offsetX = stackState.innerOffsetX) {
                renderPage(
                    shownInner,
                    underlayModifier(stackState.activeSubPage, stackState.subOffsetX, stackState.widthPx),
                )
            }
        }
        stackState.activeSubPage?.let { shownSub ->
            SlidingOverlayLayer(offsetX = stackState.subOffsetX) {
                renderPage(
                    shownSub,
                    underlayModifier(stackState.activeThirdPage, stackState.thirdOffsetX, stackState.widthPx),
                )
            }
        }
        stackState.activeThirdPage?.let { shownThird ->
            SlidingOverlayLayer(offsetX = stackState.thirdOffsetX) {
                renderPage(shownThird, Modifier)
            }
        }
    }
}

@OptIn(ExperimentalActivityApi::class)
@Composable
private fun InnerPagePredictiveBackHandler(
    enabled: Boolean,
    widthPx: Float,
    innerOffsetX: Animatable<Float, *>,
    scope: kotlinx.coroutines.CoroutineScope,
    onNavigateBack: () -> Unit,
) {
    PredictiveBackHandler(enabled = enabled) { progress ->
        try {
            progress.collect { backEvent ->
                innerOffsetX.snapTo(backEvent.progress * widthPx)
            }
            onNavigateBack()
        } catch (cancellation: CancellationException) {
            scope.launch {
                innerOffsetX.animateTo(0f, animationSpec = tween(TempoMotionTokens.DURATION_STANDARD_MILLIS))
            }
            throw cancellation
        }
    }
}

@Suppress("LongParameterList")
@Composable
private fun SettingsPageContent(
    page: SettingsPage,
    isForeground: Boolean,
    uiState: SettingsContract.UiState,
    onEvent: (SettingsContract.UiEvent) -> Unit,
    showBackButton: Boolean,
    showTitle: Boolean,
    onBackClick: () -> Unit,
    onOnboardingClick: () -> Unit,
    onPageChange: (SettingsPage) -> Unit,
    modifier: Modifier = Modifier,
) {
    when (page) {
        SettingsPage.MAIN -> {
            SettingsPageScaffold(
                title = stringResource(R.string.settings),
                showBackButton = showBackButton,
                showTitle = showTitle,
                onBackClick = onBackClick,
                modifier = modifier,
            ) { padding ->
                SettingsContent(
                    uiState = uiState,
                    onEvent = onEvent,
                    onOnboardingClick = onOnboardingClick,
                    onOpenCloudAccount = {
                        if (uiState.isCloudAccountAvailable) onPageChange(SettingsPage.CLOUD_ACCOUNT)
                    },
                    onOpenFeatureFlags = {
                        if (uiState.isFeatureFlagsMenuVisible) onPageChange(SettingsPage.FEATURE_FLAGS)
                    },
                    modifier = Modifier.padding(padding),
                )
            }
        }

        SettingsPage.CLOUD_ACCOUNT -> {
            CloudAccountSettingsPage(uiState, onPageChange, modifier)
        }

        SettingsPage.CLOUD_DEVICES -> {
            CloudDevicesSettingsPage(uiState, onPageChange, modifier)
        }

        SettingsPage.CLOUD_ACTIVITY -> {
            CloudActivitySettingsPage(uiState, isForeground, onPageChange, modifier)
        }

        SettingsPage.CLOUD_RAW_LOGS -> {
            CloudRawLogsSettingsPage(uiState, isForeground, onPageChange, modifier)
        }

        SettingsPage.FEATURE_FLAGS -> {
            FeatureFlagsSettingsPage(
                uiState = uiState,
                onEvent = onEvent,
                onPageChange = onPageChange,
                modifier = modifier,
            )
        }
    }
}

@Composable
private fun CloudAccountSettingsPage(
    uiState: SettingsContract.UiState,
    onPageChange: (SettingsPage) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (uiState.isCloudAccountAvailable) {
        SettingsPageScaffold(
            title = stringResource(R.string.cloud_account_title),
            showBackButton = true,
            showTitle = true,
            onBackClick = { onPageChange(SettingsPage.MAIN) },
            resetScrollKey = uiState.isCloudAccountActive,
            modifier = modifier,
        ) { padding ->
            CloudAccountScreen(
                onOpenDevices = { onPageChange(SettingsPage.CLOUD_DEVICES) },
                onOpenActivity = { onPageChange(SettingsPage.CLOUD_ACTIVITY) },
                modifier = Modifier.padding(padding),
            )
        }
    } else {
        val currentOnPageChange by rememberUpdatedState(onPageChange)
        LaunchedEffect(Unit) { currentOnPageChange(SettingsPage.MAIN) }
    }
}

@Composable
private fun CloudDevicesSettingsPage(
    uiState: SettingsContract.UiState,
    onPageChange: (SettingsPage) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (uiState.isCloudAccountAvailable && uiState.isCloudAccountActive) {
        CloudDevicesSettingsPageContent(
            onBackClick = { onPageChange(SettingsPage.CLOUD_ACCOUNT) },
            modifier = modifier,
        )
    } else {
        val currentOnPageChange by rememberUpdatedState(onPageChange)
        LaunchedEffect(uiState.isCloudAccountAvailable) {
            currentOnPageChange(
                if (uiState.isCloudAccountAvailable) SettingsPage.CLOUD_ACCOUNT else SettingsPage.MAIN,
            )
        }
    }
}

@Composable
private fun CloudDevicesSettingsPageContent(
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    cloudViewModel: CloudAccountViewModel = viewModel(),
) {
    val cloudUiState by cloudViewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(cloudViewModel) {
        cloudViewModel.onEvent(CloudAccountContract.UiEvent.RefreshDevicesClicked)
    }
    SettingsPageScaffold(
        title = stringResource(R.string.cloud_account_devices_title),
        showBackButton = true,
        showTitle = true,
        onBackClick = onBackClick,
        actions = {
            CloudDevicesRefreshButton(
                isLoading = cloudUiState.isLoading,
                enabled = !cloudUiState.isLoading && !cloudUiState.isBusy,
                onClick = { cloudViewModel.onEvent(CloudAccountContract.UiEvent.RefreshDevicesClicked) },
            )
        },
        modifier = modifier,
    ) { padding ->
        CloudDevicesContent(
            uiState = cloudUiState,
            onEvent = cloudViewModel::onEvent,
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
private fun FeatureFlagsSettingsPage(
    uiState: SettingsContract.UiState,
    onEvent: (SettingsContract.UiEvent) -> Unit,
    onPageChange: (SettingsPage) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (uiState.isFeatureFlagsMenuVisible) {
        SettingsPageScaffold(
            title = stringResource(R.string.feature_flags_title),
            showBackButton = true,
            showTitle = true,
            onBackClick = { onPageChange(SettingsPage.MAIN) },
            modifier = modifier,
        ) { padding ->
            FeatureFlagsContent(
                uiState = uiState,
                onEvent = onEvent,
                modifier = Modifier.padding(padding),
            )
        }
    } else {
        val currentOnPageChange by rememberUpdatedState(onPageChange)
        LaunchedEffect(Unit) { currentOnPageChange(SettingsPage.MAIN) }
    }
}
