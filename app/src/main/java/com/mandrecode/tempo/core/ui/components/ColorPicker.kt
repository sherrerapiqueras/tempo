package com.mandrecode.tempo.core.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import com.mandrecode.tempo.core.ui.theme.ColorOption
import com.mandrecode.tempo.core.ui.theme.LocalIsDarkTheme
import com.mandrecode.tempo.core.ui.theme.getMaterialYouColors
import com.mandrecode.tempo.core.ui.theme.getMonochromeColor
import com.mandrecode.tempo.core.ui.theme.getPastelColors

@Composable
fun ColorPicker(
    selectedColorKey: String?,
    onSelectColorKey: (String) -> Unit,
    onClearColor: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    disabledMessage: String? = null,
) {
    val isDarkTheme = LocalIsDarkTheme.current
    val materialYouColors = getMaterialYouColors(MaterialTheme.colorScheme)
    val pastelColors = getPastelColors()
    val monochromeColor = getMonochromeColor()
    val allColors = materialYouColors + monochromeColor + pastelColors

    Column(
        modifier = modifier.fillMaxWidth(),
    ) {
        // Match IconPicker's row sizing (48dp items, 4dp padding each side), but the ceiling is
        // simply "however many colors exist" - there's no grouping concept to cap variety at.
        val itemSize = 48.dp
        val horizontalPadding = 4.dp
        val minItemsPerRow = 6

        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val itemsPerRow =
                calculateAdaptiveItemCount(
                    availableWidth = maxWidth,
                    itemSize = itemSize,
                    minGap = horizontalPadding,
                    horizontalPadding = horizontalPadding * 2,
                    minCount = minItemsPerRow,
                    maxCount = allColors.size,
                )
            val spacing =
                ((maxWidth - horizontalPadding * 2 - itemSize * itemsPerRow) / (itemsPerRow - 1))
                    .coerceAtLeast(0.dp)

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(spacing),
                contentPadding = PaddingValues(start = horizontalPadding, end = horizontalPadding),
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(
                    items = allColors,
                    key = { it.labelKey },
                    contentType = { if (it.isSegmented) "segmented" else "solid" },
                ) { colorOption ->
                    SegmentedColorCircle(
                        colorOption = colorOption,
                        isDarkTheme = isDarkTheme,
                        isSelected = selectedColorKey == colorOption.labelKey,
                        enabled = enabled,
                        onClick = { onSelectColorKey(colorOption.labelKey) },
                    )
                }
            }
        }

        if (!enabled && disabledMessage != null) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = disabledMessage,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

/**
 * Displays a color option as a segmented circle/squircle showing 3 accent variations,
 * matching Android system theme settings.
 */
@Composable
private fun SegmentedColorCircle(
    colorOption: ColorOption,
    isDarkTheme: Boolean,
    isSelected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val accents = colorOption.getAccents(isDarkTheme)
    val size = 48.dp

    val animatedContentSize =
        animateDpAsState(
            targetValue = if (isSelected) 32.dp else 40.dp,
            animationSpec = tween(300),
            label = "content_size",
        )

    val animatedCornerRadius =
        animateDpAsState(
            targetValue = if (isSelected) 12.dp else 16.dp,
            animationSpec = tween(300),
            label = "corner_radius",
        )
    val clipPath = remember { Path() }

    Box(
        modifier =
            Modifier
                .size(size)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    enabled = enabled,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onClick()
                    },
                ),
        contentAlignment = Alignment.Center,
    ) {
        if (isSelected) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .border(
                            width = 2.dp,
                            color = accents[0],
                            shape = SelectedColorBorderShape,
                        ),
            )
        }

        Spacer(
            modifier =
                Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val contentSizePx = animatedContentSize.value.toPx()
                        val cornerRadiusPx = animatedCornerRadius.value.toPx()
                        val left = (this.size.width - contentSizePx) / 2f
                        val top = (this.size.height - contentSizePx) / 2f
                        val swatchSize = Size(contentSizePx, contentSizePx)
                        val swatchTopLeft = Offset(left, top)
                        clipPath.rewind()
                        clipPath.addRoundRect(
                            RoundRect(
                                left = left,
                                top = top,
                                right = left + contentSizePx,
                                bottom = top + contentSizePx,
                                cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx),
                            ),
                        )
                        clipPath(clipPath) {
                            if (colorOption.isSegmented) {
                                drawArc(
                                    color = if (enabled) accents[0] else accents[0].copy(alpha = 0.3f),
                                    startAngle = 180f,
                                    sweepAngle = 180f,
                                    useCenter = true,
                                    topLeft = swatchTopLeft,
                                    size = swatchSize,
                                )
                                drawArc(
                                    color = if (enabled) accents[1] else accents[1].copy(alpha = 0.3f),
                                    startAngle = 90f,
                                    sweepAngle = 90f,
                                    useCenter = true,
                                    topLeft = swatchTopLeft,
                                    size = swatchSize,
                                )
                                drawArc(
                                    color = if (enabled) accents[2] else accents[2].copy(alpha = 0.3f),
                                    startAngle = 0f,
                                    sweepAngle = 90f,
                                    useCenter = true,
                                    topLeft = swatchTopLeft,
                                    size = swatchSize,
                                )
                            } else {
                                val solidColor = colorOption.getColor(isDarkTheme)
                                drawCircle(
                                    color = if (enabled) solidColor else solidColor.copy(alpha = 0.3f),
                                    radius = contentSizePx / 2f,
                                    center = Offset(left + contentSizePx / 2f, top + contentSizePx / 2f),
                                )
                            }
                        }
                    },
        )
    }
}

private val SelectedColorBorderShape = RoundedCornerShape(16.dp)
