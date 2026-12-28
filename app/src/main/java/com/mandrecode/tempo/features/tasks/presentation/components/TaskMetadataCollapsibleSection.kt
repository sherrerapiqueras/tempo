package com.mandrecode.tempo.features.tasks.presentation.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.ui.theme.LocalIsDarkTheme
import com.mandrecode.tempo.core.ui.theme.TempoMotionTokens

internal const val TASK_SHEET_METADATA_SECTION_TEST_TAG = "task_sheet_metadata_section"
internal const val TASK_SHEET_METADATA_HEADER_TEST_TAG = "task_sheet_metadata_header"
internal const val TASK_SHEET_METADATA_TOGGLE_BUTTON_TEST_TAG = "task_sheet_metadata_toggle_button"
internal const val TASK_SHEET_METADATA_EXPANDED_CONTENT_TEST_TAG = "task_sheet_metadata_expanded_content"

private val ContainerCollapsedRadius = 26.dp
private val ContainerExpandedRadius = 22.dp
private val CollapsedRowMinHeight = 52.dp
private val CollapsedHorizontalPadding = 12.dp
private val CollapsedVerticalPadding = 8.dp
private val ExpandedHeaderMinHeight = 48.dp
private val ExpandedHeaderHorizontalBleed = 6.dp
private val ExpandedHeaderStartPadding = 10.dp
private val ExpandedHeaderEndPadding = 6.dp
private val ExpandedHeaderVerticalPadding = 6.dp
private val ExpandedHeaderClipRadius = 17.dp
private val HeaderToTraySpacerHeight = 4.dp
private val HeaderToggleGap = 8.dp
private val ToggleButtonSize = 36.dp
private val ToggleButtonCollapsedRadius = 18.dp
private val ToggleButtonExpandedRadius = 11.dp
private val ToggleButtonPressedRadius = 8.dp
private val ToggleChevronSize = 20.dp
private val TrayExpandedPadding = 12.dp

private const val MODAL_DARK_TRAY_ALPHA = 0.04f
private const val DOCKED_LIGHT_TRAY_ALPHA = 0.04f
private const val HEADER_FADE_DELAY_MILLIS = 40
private const val TRAY_FADE_DELAY_MILLIS = 40
private const val CHEVRON_COLLAPSED_DEGREES = 0f
private const val CHEVRON_EXPANDED_DEGREES = 180f

private val MetadataDpSpring =
    spring<Dp>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow,
    )
private val MetadataFloatSpring =
    spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow,
    )
private val MetadataSizeSpring =
    spring<IntSize>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow,
    )
private val MetadataHeaderEnterSpec =
    expandVertically(
        animationSpec = MetadataSizeSpring,
        expandFrom = Alignment.Bottom,
    ) +
        fadeIn(
            animationSpec =
                tween(
                    durationMillis = TempoMotionTokens.DURATION_MEDIUM_MILLIS,
                    delayMillis = HEADER_FADE_DELAY_MILLIS,
                ),
        )
private val MetadataHeaderExitSpec =
    shrinkVertically(
        animationSpec = MetadataSizeSpring,
        shrinkTowards = Alignment.Bottom,
    ) + fadeOut(animationSpec = tween(durationMillis = TempoMotionTokens.DURATION_SHORT_MILLIS))

@Immutable
private data class ToggleVisualState(
    val restingRadius: Dp,
    val backgroundColor: Color,
    val contentColor: Color,
    val chevronRotation: Float,
)

/**
 * Collapsible soft tonal metadata tray ("V2-D · Organize") wrapping top-level task metadata
 * (`Category`, `Section`, `Priority`, `Reminder`, `Periodicity`, `Attachments`) above Subtasks (#663).
 *
 * When collapsed, the tray renders a compact text-free summary row. When expanded, an external
 * flush-left "Organize" header (visually aligned 1:1 with "Subtasks" at `4.dp`, with a symmetric
 * `6.dp` concentric ripple halo bleeding horizontally) appears above the tray.
 * When [attachmentErrors] is non-empty while collapsed, a local session override opens the tray
 * so inline error text is immediately visible without overwriting the persisted preference.
 */
@Composable
internal fun TaskMetadataCollapsibleSection(
    summary: TaskMetadataSummaryData,
    isExpanded: Boolean,
    attachmentErrors: List<Int>,
    onExpandedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    sessionKey: Any = Unit,
    isDockedPane: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    var errorExpandedOverride by rememberSaveable(sessionKey) {
        mutableStateOf(attachmentErrors.isNotEmpty() && !isExpanded)
    }
    LaunchedEffect(sessionKey, attachmentErrors) {
        if (attachmentErrors.isNotEmpty() && !isExpanded) errorExpandedOverride = true
    }
    val effectiveExpanded = isExpanded || errorExpandedOverride
    val containerRadius by animateDpAsState(
        targetValue = if (effectiveExpanded) ContainerExpandedRadius else ContainerCollapsedRadius,
        animationSpec = MetadataDpSpring,
        label = "metadata_container_radius",
    )
    val trayColor = resolveTrayContainerColor(isDockedPane = isDockedPane, isDarkTheme = LocalIsDarkTheme.current)
    val toggleState = rememberToggleVisualState(isExpanded = effectiveExpanded)
    val onToggle: () -> Unit = {
        val next = !effectiveExpanded
        errorExpandedOverride = false
        onExpandedChange(next)
    }

    Column(modifier = modifier.fillMaxWidth().testTag(TASK_SHEET_METADATA_SECTION_TEST_TAG)) {
        AnimatedVisibility(
            visible = effectiveExpanded,
            enter = MetadataHeaderEnterSpec,
            exit = MetadataHeaderExitSpec,
            modifier = Modifier.bleedHorizontally(ExpandedHeaderHorizontalBleed),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                MetadataExpandedHeader(toggleState = toggleState, onToggle = onToggle)
                Spacer(modifier = Modifier.height(HeaderToTraySpacerHeight))
            }
        }
        Surface(
            shape = RoundedCornerShape(containerRadius),
            color = trayColor,
            border = null,
            modifier = Modifier.fillMaxWidth(),
        ) {
            MetadataTrayContent(
                isExpanded = effectiveExpanded,
                summary = summary,
                toggleState = toggleState,
                containerRadius = containerRadius,
                onToggle = onToggle,
                content = content,
            )
        }
    }
}

@Composable
private fun MetadataTrayContent(
    isExpanded: Boolean,
    summary: TaskMetadataSummaryData,
    toggleState: ToggleVisualState,
    containerRadius: Dp,
    onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    AnimatedContent(
        targetState = isExpanded,
        transitionSpec = { metadataTrayTransitionSpec() },
        label = "metadata_tray_content",
    ) { expanded ->
        if (expanded) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(TrayExpandedPadding)
                        .testTag(TASK_SHEET_METADATA_EXPANDED_CONTENT_TEST_TAG),
            ) {
                content()
            }
        } else {
            MetadataCollapsedRow(
                summary = summary,
                toggleState = toggleState,
                containerRadius = containerRadius,
                onToggle = onToggle,
            )
        }
    }
}

@Composable
private fun resolveTrayContainerColor(
    isDockedPane: Boolean,
    isDarkTheme: Boolean,
): Color =
    when {
        !isDockedPane && !isDarkTheme -> MaterialTheme.colorScheme.surfaceContainer
        !isDockedPane && isDarkTheme -> MaterialTheme.colorScheme.onSurface.copy(alpha = MODAL_DARK_TRAY_ALPHA)
        isDockedPane && !isDarkTheme -> MaterialTheme.colorScheme.onSurface.copy(alpha = DOCKED_LIGHT_TRAY_ALPHA)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }

@Composable
private fun rememberToggleVisualState(isExpanded: Boolean): ToggleVisualState {
    val restingRadius by animateDpAsState(
        targetValue = if (isExpanded) ToggleButtonExpandedRadius else ToggleButtonCollapsedRadius,
        animationSpec = MetadataDpSpring,
        label = "metadata_toggle_resting_radius",
    )
    val backgroundColor by animateColorAsState(
        targetValue =
            if (isExpanded) {
                MaterialTheme.colorScheme.surfaceContainerHighest
            } else {
                MaterialTheme.colorScheme.primaryContainer
            },
        animationSpec = tween(TempoMotionTokens.DURATION_MEDIUM_MILLIS),
        label = "metadata_toggle_bg",
    )
    val contentColor by animateColorAsState(
        targetValue =
            if (isExpanded) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.onPrimaryContainer
            },
        animationSpec = tween(TempoMotionTokens.DURATION_MEDIUM_MILLIS),
        label = "metadata_toggle_fg",
    )
    val chevronRotation by animateFloatAsState(
        targetValue = if (isExpanded) CHEVRON_EXPANDED_DEGREES else CHEVRON_COLLAPSED_DEGREES,
        animationSpec = MetadataFloatSpring,
        label = "metadata_toggle_rotation",
    )
    return ToggleVisualState(
        restingRadius = restingRadius,
        backgroundColor = backgroundColor,
        contentColor = contentColor,
        chevronRotation = chevronRotation,
    )
}

private fun AnimatedContentTransitionScope<Boolean>.metadataTrayTransitionSpec(): ContentTransform =
    (
        fadeIn(
            animationSpec =
                tween(
                    durationMillis = TempoMotionTokens.DURATION_MEDIUM_MILLIS,
                    delayMillis = TRAY_FADE_DELAY_MILLIS,
                ),
        ) togetherWith fadeOut(animationSpec = tween(durationMillis = TempoMotionTokens.DURATION_SHORT_MILLIS))
    ).using(SizeTransform(clip = true) { _, _ -> MetadataSizeSpring })

@Composable
private fun MetadataExpandedHeader(
    toggleState: ToggleVisualState,
    onToggle: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val actionLabel = stringResource(R.string.collapse_task_organize)
    val stateLabel = stringResource(R.string.task_organize_state_expanded)

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = ExpandedHeaderMinHeight)
                .clip(RoundedCornerShape(ExpandedHeaderClipRadius))
                .clickable(
                    interactionSource = interactionSource,
                    indication = ripple(),
                    role = Role.Button,
                    onClickLabel = actionLabel,
                    onClick = onToggle,
                ).semantics { stateDescription = stateLabel }
                .padding(
                    start = ExpandedHeaderStartPadding,
                    end = ExpandedHeaderEndPadding,
                    top = ExpandedHeaderVerticalPadding,
                    bottom = ExpandedHeaderVerticalPadding,
                ).testTag(TASK_SHEET_METADATA_HEADER_TEST_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.task_organize_section_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(HeaderToggleGap))
        ShapeReactiveToggleIndicator(visualState = toggleState, interactionSource = interactionSource)
    }
}

@Composable
private fun MetadataCollapsedRow(
    summary: TaskMetadataSummaryData,
    toggleState: ToggleVisualState,
    containerRadius: Dp,
    onToggle: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val actionLabel = stringResource(R.string.expand_task_organize)
    val stateLabel = stringResource(R.string.task_organize_state_collapsed)

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = CollapsedRowMinHeight)
                .clip(RoundedCornerShape(containerRadius))
                .clickable(
                    interactionSource = interactionSource,
                    indication = ripple(),
                    role = Role.Button,
                    onClickLabel = actionLabel,
                    onClick = onToggle,
                ).semantics { stateDescription = stateLabel }
                .padding(horizontal = CollapsedHorizontalPadding, vertical = CollapsedVerticalPadding)
                .testTag(TASK_SHEET_METADATA_HEADER_TEST_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TaskMetadataSummaryRow(summary = summary, modifier = Modifier.weight(1f))
        Spacer(modifier = Modifier.width(HeaderToggleGap))
        ShapeReactiveToggleIndicator(visualState = toggleState, interactionSource = interactionSource)
    }
}

@Composable
private fun ShapeReactiveToggleIndicator(
    visualState: ToggleVisualState,
    interactionSource: MutableInteractionSource,
) {
    val isPressed by interactionSource.collectIsPressedAsState()
    val cornerRadius by animateDpAsState(
        targetValue = if (isPressed) ToggleButtonPressedRadius else visualState.restingRadius,
        animationSpec = tween(durationMillis = TempoMotionTokens.DURATION_SHORT_MILLIS),
        label = "metadata_toggle_radius",
    )

    Box(
        modifier =
            Modifier
                .size(ToggleButtonSize)
                .clip(RoundedCornerShape(cornerRadius))
                .background(visualState.backgroundColor)
                .testTag(TASK_SHEET_METADATA_TOGGLE_BUTTON_TEST_TAG),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.KeyboardArrowDown,
            contentDescription = null,
            tint = visualState.contentColor,
            modifier =
                Modifier
                    .size(ToggleChevronSize)
                    .rotate(visualState.chevronRotation),
        )
    }
}

private fun Modifier.bleedHorizontally(bleed: Dp): Modifier =
    layout { measurable, constraints ->
        if (!constraints.hasBoundedWidth) {
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) {
                placeable.placeRelative(x = 0, y = 0)
            }
        } else {
            val bleedPx = bleed.roundToPx()
            val widenedConstraints =
                constraints.copy(
                    minWidth = (constraints.minWidth + bleedPx * 2).coerceAtLeast(0),
                    maxWidth = constraints.maxWidth + bleedPx * 2,
                )
            val placeable = measurable.measure(widenedConstraints)
            layout((placeable.width - bleedPx * 2).coerceAtLeast(0), placeable.height) {
                placeable.placeRelative(x = -bleedPx, y = 0)
            }
        }
    }
