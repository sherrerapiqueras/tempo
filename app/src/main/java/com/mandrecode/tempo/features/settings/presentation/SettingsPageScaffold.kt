package com.mandrecode.tempo.features.settings.presentation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.ui.glass.ambientBackground
import com.mandrecode.tempo.core.ui.navigation.adaptiveScreenContentLayout
import com.mandrecode.tempo.core.ui.navigation.floatingRailContentClearance
import com.mandrecode.tempo.core.ui.navigation.isFloatingNavigationRailLayout
import com.mandrecode.tempo.core.ui.theme.TempoMotionTokens
import com.mandrecode.tempo.core.ui.theme.settingsTopBarTitleCollapsed
import com.mandrecode.tempo.core.ui.theme.settingsTopBarTitleExpanded
import kotlin.math.roundToInt

/** Manages animated slide-in state for one overlay layer inside [SettingsScaffold]. */
@Composable
internal fun rememberOverlaySlidePage(
    targetPage: SettingsPage?,
    widthPx: Float,
): Pair<SettingsPage?, Animatable<Float, *>> {
    val offsetX = remember { Animatable(if (targetPage == null) widthPx else 0f) }
    var activePage by remember { mutableStateOf(targetPage) }

    LaunchedEffect(targetPage, widthPx) {
        if (targetPage != null) {
            if (activePage == null) offsetX.snapTo(widthPx)
            activePage = targetPage
            offsetX.animateTo(0f, animationSpec = tween(TempoMotionTokens.DURATION_STANDARD_MILLIS))
        } else if (activePage != null) {
            offsetX.animateTo(widthPx, animationSpec = tween(TempoMotionTokens.DURATION_STANDARD_MILLIS))
            activePage = null
        } else {
            offsetX.snapTo(widthPx)
        }
    }
    return activePage to offsetX
}

@Composable
internal fun SlidingOverlayLayer(
    offsetX: Animatable<Float, *>,
    content: @Composable () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .offset { IntOffset(x = offsetX.value.roundToInt(), y = 0) }
                .ambientBackground(),
    ) {
        content()
    }
}

internal fun underlayModifier(
    activeOverlayPage: SettingsPage?,
    overlayOffsetX: Animatable<Float, *>,
    widthPx: Float,
): Modifier =
    if (activeOverlayPage != null && widthPx > 0f) {
        Modifier.offset {
            val reveal = (overlayOffsetX.value / widthPx).coerceIn(0f, 1f)
            IntOffset(
                x = (-(1f - reveal) * widthPx / UNDERLAY_SLIDE_DIVISOR).roundToInt(),
                y = 0,
            )
        }
    } else {
        Modifier
    }

@Suppress("LongParameterList")
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SettingsPageScaffold(
    title: String,
    showBackButton: Boolean,
    showTitle: Boolean,
    onBackClick: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
    resetScrollKey: Any? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    LaunchedEffect(resetScrollKey) {
        if (resetScrollKey != null) {
            scrollBehavior.state.heightOffset = 0f
            scrollBehavior.state.contentOffset = 0f
        }
    }
    // The ambient backdrop is painted on the Scaffold itself (Settings slides in over a tab and
    // must cover it), so the Scaffold and expanded top bar stay transparent over it.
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
                actions = actions,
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
@Suppress("LongParameterList")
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
    actions: @Composable RowScope.() -> Unit = {},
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
            actions = actions,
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
            actions = actions,
            colors = topAppBarColors,
            collapsedHeight = TopAppBarDefaults.LargeAppBarCollapsedHeight,
            expandedHeight = TopAppBarDefaults.LargeAppBarExpandedHeight,
            scrollBehavior = scrollBehavior,
        )
    }
}

/** The page being covered moves a third as far as the one sliding in, like a pushed screen. */
private const val UNDERLAY_SLIDE_DIVISOR = 3
