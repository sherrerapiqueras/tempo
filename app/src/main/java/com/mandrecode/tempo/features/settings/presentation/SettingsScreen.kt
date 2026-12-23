package com.mandrecode.tempo.features.settings.presentation

import android.app.PendingIntent
import android.widget.Toast
import androidx.activity.ExperimentalActivityApi
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.material3.TwoRowsTopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.ui.components.rememberNotificationPermissionRequest
import com.mandrecode.tempo.core.ui.glass.ambientBackground
import com.mandrecode.tempo.core.ui.navigation.adaptiveScreenContentLayout
import com.mandrecode.tempo.core.ui.navigation.floatingRailContentClearance
import com.mandrecode.tempo.core.ui.navigation.isFloatingNavigationRailLayout
import com.mandrecode.tempo.core.ui.theme.TempoMotionTokens
import com.mandrecode.tempo.core.ui.theme.settingsTopBarTitleCollapsed
import com.mandrecode.tempo.core.ui.theme.settingsTopBarTitleExpanded
import com.mandrecode.tempo.features.backup.presentation.DriveRestoreEvent
import com.mandrecode.tempo.features.cloud.presentation.CloudAccountScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    onBackClick: () -> Unit,
    onOnboardingClick: () -> Unit,
    modifier: Modifier = Modifier,
    showBackButton: Boolean = true,
    showTitle: Boolean = true,
    openDriveBackupPage: Boolean = false,
    onDriveBackupPageOpen: () -> Unit = {},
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

    val driveConsent = rememberDriveConsentLaunchers(viewModel::onEvent)
    val requestNotificationPermission = rememberNotificationPermissionRequest()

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
                driveConsent = driveConsent,
                requestNotificationPermission = requestNotificationPermission,
                launchExport = exportLauncher::launch,
                launchImport = { importLauncher.launch(arrayOf("application/json")) },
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
        openDriveBackupPage = openDriveBackupPage,
        onDriveBackupPageOpen = onDriveBackupPageOpen,
    )
}

/** The pages Settings shows inside its own overlay. */
internal enum class SettingsPage { MAIN, DRIVE_BACKUP, CLOUD_ACCOUNT, FEATURE_FLAGS }

/**
 * Settings and its inner pages. An inner page slides in over the main one inside the Settings
 * overlay rather than as a route of its own: it shares the main page's ViewModel, so a flow
 * started from either (turning Drive backup on, say) shows its dialogs the same way.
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
    openDriveBackupPage: Boolean = false,
    onDriveBackupPageOpen: () -> Unit = {},
) {
    var page by rememberSaveable { mutableStateOf(SettingsPage.MAIN) }
    // A one-off request (a Drive backup failure notification): open the page holding the fix, then
    // hand the request back so a later visit to Settings starts on the main page as usual.
    val currentOnDriveBackupPageOpen by rememberUpdatedState(onDriveBackupPageOpen)
    LaunchedEffect(openDriveBackupPage) {
        if (openDriveBackupPage) {
            if (uiState.isDriveBackupAvailable) page = SettingsPage.DRIVE_BACKUP
            currentOnDriveBackupPageOpen()
        }
    }
    // Keeps each page's saved state (its scroll position above all) while another page is shown,
    // so coming back from an inner page lands where the user left the main one.
    val pageStates = rememberSaveableStateHolder()
    val scope = rememberCoroutineScope()
    val widthPx =
        with(LocalDensity.current) {
            LocalWindowInfo.current.containerSize.width
                .toFloat()
        }
    val innerOffsetX = remember { Animatable(if (page == SettingsPage.MAIN) widthPx else 0f) }
    var activeInnerPage by remember { mutableStateOf(page.takeIf { it != SettingsPage.MAIN }) }

    LaunchedEffect(page, widthPx) {
        if (page != SettingsPage.MAIN) {
            if (activeInnerPage == null) innerOffsetX.snapTo(widthPx)
            activeInnerPage = page
            innerOffsetX.animateTo(0f, animationSpec = tween(TempoMotionTokens.DURATION_STANDARD_MILLIS))
        } else if (activeInnerPage != null) {
            innerOffsetX.animateTo(widthPx, animationSpec = tween(TempoMotionTokens.DURATION_STANDARD_MILLIS))
            activeInnerPage = null
        } else {
            innerOffsetX.snapTo(widthPx)
        }
    }

    InnerPagePredictiveBackHandler(
        enabled = page != SettingsPage.MAIN,
        widthPx = widthPx,
        innerOffsetX = innerOffsetX,
        scope = scope,
        onNavigateBack = { page = SettingsPage.MAIN },
    )

    SettingsPagesStack(
        activeInnerPage = activeInnerPage,
        innerOffsetX = innerOffsetX,
        widthPx = widthPx,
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
    DriveBackupDialogHost(uiState = uiState, onEvent = onEvent)
}

@Suppress("LongParameterList")
@Composable
private fun SettingsPagesStack(
    activeInnerPage: SettingsPage?,
    innerOffsetX: Animatable<Float, *>,
    widthPx: Float,
    pageStates: androidx.compose.runtime.saveable.SaveableStateHolder,
    uiState: SettingsContract.UiState,
    onEvent: (SettingsContract.UiEvent) -> Unit,
    showBackButton: Boolean,
    showTitle: Boolean,
    onBackClick: () -> Unit,
    onOnboardingClick: () -> Unit,
    onPageChange: (SettingsPage) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize().ambientBackground()) {
        pageStates.SaveableStateProvider(SettingsPage.MAIN) {
            SettingsPageContent(
                page = SettingsPage.MAIN,
                uiState = uiState,
                onEvent = onEvent,
                showBackButton = showBackButton,
                showTitle = showTitle,
                onBackClick = onBackClick,
                onOnboardingClick = onOnboardingClick,
                onPageChange = onPageChange,
                modifier = mainUnderlayModifier(activeInnerPage, innerOffsetX, widthPx),
            )
        }
        activeInnerPage?.let { shownInner ->
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .offset { IntOffset(x = innerOffsetX.value.roundToInt(), y = 0) }
                        .ambientBackground(),
            ) {
                pageStates.SaveableStateProvider(shownInner) {
                    SettingsPageContent(
                        page = shownInner,
                        uiState = uiState,
                        onEvent = onEvent,
                        showBackButton = showBackButton,
                        showTitle = showTitle,
                        onBackClick = onBackClick,
                        onOnboardingClick = onOnboardingClick,
                        onPageChange = onPageChange,
                    )
                }
            }
        }
    }
}

private fun mainUnderlayModifier(
    activeInnerPage: SettingsPage?,
    innerOffsetX: Animatable<Float, *>,
    widthPx: Float,
): Modifier =
    if (activeInnerPage != null && widthPx > 0f) {
        val reveal = (innerOffsetX.value / widthPx).coerceIn(0f, 1f)
        Modifier.offset {
            IntOffset(
                x = (-(1f - reveal) * widthPx / UNDERLAY_SLIDE_DIVISOR).roundToInt(),
                y = 0,
            )
        }
    } else {
        Modifier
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

@Composable
private fun SettingsPageContent(
    page: SettingsPage,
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
                    onOpenDriveBackup = { onPageChange(SettingsPage.DRIVE_BACKUP) },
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

        SettingsPage.DRIVE_BACKUP -> {
            SettingsPageScaffold(
                title = stringResource(R.string.drive_backup_title),
                // An inner page always needs a way back, whatever the main page shows.
                showBackButton = true,
                showTitle = true,
                onBackClick = { onPageChange(SettingsPage.MAIN) },
                modifier = modifier,
            ) { padding ->
                DriveBackupScreenContent(
                    uiState = uiState,
                    onEvent = onEvent,
                    modifier = Modifier.padding(padding),
                )
            }
        }

        SettingsPage.CLOUD_ACCOUNT -> {
            CloudAccountSettingsPage(
                uiState = uiState,
                onPageChange = onPageChange,
                modifier = modifier,
            )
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
            modifier = modifier,
        ) { padding ->
            CloudAccountScreen(
                onOpenDriveBackup = {
                    if (uiState.isDriveBackupAvailable) {
                        onPageChange(SettingsPage.DRIVE_BACKUP)
                    }
                },
                modifier = Modifier.padding(padding),
            )
        }
    } else {
        val currentOnPageChange by rememberUpdatedState(onPageChange)
        LaunchedEffect(Unit) { currentOnPageChange(SettingsPage.MAIN) }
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SettingsPageScaffold(
    title: String,
    showBackButton: Boolean,
    showTitle: Boolean,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (PaddingValues) -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    // The ambient backdrop is painted on the Scaffold itself (Settings slides in over a tab and
    // must cover it), so the Scaffold and its top bar are transparent over it.
    val settingsContainerColor = Color.Transparent
    val isRailLayout = isFloatingNavigationRailLayout()

    Scaffold(
        containerColor = settingsContainerColor,
        contentWindowInsets = WindowInsets(0),
        modifier =
            modifier
                .adaptiveScreenContentLayout(railClearance = floatingRailContentClearance())
                .ambientBackground()
                .let {
                    if (isRailLayout) it else it.nestedScroll(scrollBehavior.nestedScrollConnection)
                },
        topBar = {
            SettingsTopBar(
                title = title,
                showTitle = showTitle,
                showBackButton = showBackButton,
                isRailLayout = isRailLayout,
                onBackClick = onBackClick,
                settingsContainerColor = settingsContainerColor,
                scrollBehavior = scrollBehavior,
            )
        },
        content = content,
    )
}

/**
 * Deliberately does not match the Tasks/Routines root-tab title treatment. Those tabs use the
 * bold [com.mandrecode.tempo.core.ui.theme.topBarTitle] typography token *and* separately apply
 * a primary title color via [com.mandrecode.tempo.core.ui.components.TempoTopBar]'s
 * `topAppBarColors`. Settings is a pushed detail screen using the M3 large-collapsing-title
 * pattern instead, so its title stays normal-weight and onSurface-colored per that pattern
 * rather than competing with the tab title's brand emphasis.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SettingsTopBar(
    title: String,
    showTitle: Boolean,
    showBackButton: Boolean,
    isRailLayout: Boolean,
    onBackClick: () -> Unit,
    settingsContainerColor: Color,
    scrollBehavior: TopAppBarScrollBehavior,
) {
    if (!showTitle) {
        Spacer(modifier = Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
        return
    }

    val navigationIcon: @Composable () -> Unit = {
        if (showBackButton) {
            IconButton(onClick = onBackClick) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                )
            }
        }
    }
    val topAppBarColors =
        TopAppBarDefaults.topAppBarColors(
            containerColor = settingsContainerColor,
            scrolledContainerColor = settingsContainerColor,
        )

    // Medium/expanded windows keep a fixed-size rail alongside this screen, so the large
    // display-style title has no scroll gesture to expand from and would just waste space.
    if (isRailLayout) {
        TopAppBar(
            title = {
                Text(
                    text = title,
                    style = MaterialTheme.typography.settingsTopBarTitleCollapsed,
                )
            },
            navigationIcon = navigationIcon,
            colors = topAppBarColors,
        )
    } else {
        TwoRowsTopAppBar(
            title = { expanded ->
                Text(
                    text = title,
                    style =
                        if (expanded) {
                            MaterialTheme.typography.settingsTopBarTitleExpanded
                        } else {
                            MaterialTheme.typography.settingsTopBarTitleCollapsed
                        },
                )
            },
            navigationIcon = navigationIcon,
            colors = topAppBarColors,
            collapsedHeight = TopAppBarDefaults.LargeAppBarCollapsedHeight,
            expandedHeight = TopAppBarDefaults.LargeAppBarExpandedHeight,
            scrollBehavior = scrollBehavior,
        )
    }
}

/** Shows Google's Drive consent (#306, #307) and reports its result to the flow that asked. */
internal class DriveConsentLaunchers(
    val forBackup: (PendingIntent) -> Unit,
    val forRestore: (PendingIntent) -> Unit,
)

@Composable
private fun rememberDriveConsentLaunchers(onEvent: (SettingsContract.UiEvent) -> Unit): DriveConsentLaunchers {
    val backup =
        rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            onEvent(SettingsContract.UiEvent.DriveBackup.ConsentFinished(result.data))
        }
    val restore =
        rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            onEvent(SettingsContract.UiEvent.DriveBackup.Restore(DriveRestoreEvent.ConsentFinished(result.data)))
        }
    return DriveConsentLaunchers(
        forBackup = { backup.launch(IntentSenderRequest.Builder(it).build()) },
        forRestore = { restore.launch(IntentSenderRequest.Builder(it).build()) },
    )
}

/** The page being covered moves a third as far as the one sliding in, like a pushed screen. */
private const val UNDERLAY_SLIDE_DIVISOR = 3
