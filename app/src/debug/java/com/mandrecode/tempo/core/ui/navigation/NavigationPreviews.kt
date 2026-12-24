package com.mandrecode.tempo.core.ui.navigation

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.ui.theme.TempoTheme

private const val LANDSCAPE_DEVICE = "spec:parent=pixel_9,orientation=landscape"

/**
 * Preview-only stand-in for [TempoBottomNavigation], which can't be previewed directly because it
 * requires a live NavController + NavigationPreferencesRepository. This mirrors the production pill
 * (surfaceContainer Surface, secondaryContainer selected item) for the "both tabs" scenarios.
 */
@Composable
private fun NavBarPillPreviewStub(
    routinesSelected: Boolean,
    isRailLayout: Boolean,
) {
    Surface(
        shape = RoundedCornerShape(36.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        if (isRailLayout) {
            Column(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(FloatingToolbarItemSpacing),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                NavBarPillItems(routinesSelected)
            }
        } else {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(FloatingToolbarItemSpacing, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NavBarPillItems(routinesSelected)
            }
        }
    }
}

@Composable
private fun NavBarPillItems(routinesSelected: Boolean) {
    NavBarPillItem(
        selectedIcon = R.drawable.ic_routine,
        unselectedIcon = R.drawable.ic_routine_outlined,
        titleRes = R.string.routines,
        selected = routinesSelected,
    )
    NavBarPillItem(
        selectedIcon = R.drawable.ic_tasks,
        unselectedIcon = R.drawable.ic_tasks_outlined,
        titleRes = R.string.tasks,
        selected = !routinesSelected,
    )
}

@Composable
private fun NavBarPillItem(
    selectedIcon: Int,
    unselectedIcon: Int,
    titleRes: Int,
    selected: Boolean,
) {
    val iconRes = if (selected) selectedIcon else unselectedIcon
    if (selected) {
        FilledIconButton(
            onClick = {},
            modifier = Modifier.size(FloatingToolbarItemSize),
            shape = CircleShape,
            colors =
                IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                ),
        ) {
            Icon(
                painter = painterResource(id = iconRes),
                contentDescription = stringResource(titleRes),
            )
        }
    } else {
        IconButton(
            onClick = {},
            modifier = Modifier.size(FloatingToolbarItemSize),
        ) {
            Icon(
                painter = painterResource(id = iconRes),
                contentDescription = stringResource(titleRes),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Preview(name = "Both tabs · portrait · light", showBackground = true, device = "id:pixel_9")
@Preview(
    name = "Both tabs · portrait · dark",
    showBackground = true,
    device = "id:pixel_9",
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun BothTabsPortraitPreview() {
    TempoTheme {
        TempoBottomRail(
            navigationContent = { NavBarPillPreviewStub(routinesSelected = false, isRailLayout = false) },
            actionButton = {
                TempoBottomRailActionButton(
                    iconRes = R.drawable.ic_add,
                    contentDescription = stringResource(R.string.add_task),
                    onClick = {},
                )
            },
            soloActionContent = null,
            isRailLayout = false,
        )
    }
}

@Preview(name = "Routines only · portrait · light", showBackground = true, device = "id:pixel_9")
@Preview(
    name = "Routines only · portrait · dark",
    showBackground = true,
    device = "id:pixel_9",
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun RoutinesOnlyPortraitPreview() {
    TempoTheme {
        TempoBottomRail(
            navigationContent = {},
            soloActionContent = {
                TempoSoloActionButton(
                    iconRes = R.drawable.ic_add,
                    label = stringResource(R.string.add_habit),
                    onClick = {},
                    expanded = true,
                )
            },
            isRailLayout = false,
        )
    }
}

@Preview(name = "Tasks only · portrait · light", showBackground = true, device = "id:pixel_9")
@Preview(
    name = "Tasks only · portrait · dark",
    showBackground = true,
    device = "id:pixel_9",
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun TasksOnlyPortraitPreview() {
    TempoTheme {
        TempoBottomRail(
            navigationContent = {},
            soloActionContent = {
                TempoSoloActionButton(
                    iconRes = R.drawable.ic_add,
                    label = stringResource(R.string.add_task),
                    onClick = {},
                    expanded = true,
                )
            },
            isRailLayout = false,
        )
    }
}

@Preview(name = "Tasks only · scrolled (collapsed) · light", showBackground = true, device = "id:pixel_9")
@Preview(
    name = "Tasks only · scrolled (collapsed) · dark",
    showBackground = true,
    device = "id:pixel_9",
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun TasksOnlyCollapsedPreview() {
    TempoTheme {
        TempoBottomRail(
            navigationContent = {},
            soloActionContent = {
                TempoSoloActionButton(
                    iconRes = R.drawable.ic_add,
                    label = stringResource(R.string.add_task),
                    onClick = {},
                    expanded = false,
                )
            },
            isRailLayout = false,
        )
    }
}

@Preview(name = "Both tabs · landscape rail · light", showBackground = true, device = LANDSCAPE_DEVICE)
@Preview(
    name = "Both tabs · landscape rail · dark",
    showBackground = true,
    device = LANDSCAPE_DEVICE,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun BothTabsLandscapePreview() {
    TempoTheme {
        TempoBottomRail(
            navigationContent = { NavBarPillPreviewStub(routinesSelected = true, isRailLayout = true) },
            actionButton = {
                TempoBottomRailActionButton(
                    iconRes = R.drawable.ic_add,
                    contentDescription = stringResource(R.string.add_habit),
                    onClick = {},
                )
            },
            soloActionContent = null,
            isRailLayout = true,
        )
    }
}

@Preview(name = "Tasks only · landscape · light", showBackground = true, device = LANDSCAPE_DEVICE)
@Preview(
    name = "Tasks only · landscape · dark",
    showBackground = true,
    device = LANDSCAPE_DEVICE,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun TasksOnlyLandscapePreview() {
    TempoTheme {
        TempoBottomRail(
            navigationContent = {},
            soloActionContent = {
                TempoSoloActionButton(
                    iconRes = R.drawable.ic_add,
                    label = stringResource(R.string.add_task),
                    onClick = {},
                    expanded = true,
                )
            },
            isRailLayout = true,
        )
    }
}

/**
 * Preview-only stand-in for the expanded rail pill (production rows live in
 * [TempoBottomNavigation]): icon+label rows at [FloatingRailExpandedSurfaceWidth], selected row
 * highlighted as a full pill.
 */
@Composable
private fun ExpandedRailPillPreviewStub(routinesSelected: Boolean) {
    Surface(
        shape = RoundedCornerShape(36.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier =
                Modifier
                    .width(FloatingRailExpandedSurfaceWidth)
                    .padding(horizontal = 8.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(FloatingToolbarItemSpacing),
        ) {
            ExpandedRailRowStub(
                iconRes = if (routinesSelected) R.drawable.ic_routine else R.drawable.ic_routine_outlined,
                titleRes = R.string.routines,
                selected = routinesSelected,
            )
            ExpandedRailRowStub(
                iconRes = if (routinesSelected) R.drawable.ic_tasks_outlined else R.drawable.ic_tasks,
                titleRes = R.string.tasks,
                selected = !routinesSelected,
            )
        }
    }
}

@Composable
private fun ExpandedRailRowStub(
    iconRes: Int,
    titleRes: Int,
    selected: Boolean,
) {
    Surface(
        onClick = {},
        modifier =
            Modifier
                .fillMaxWidth()
                .height(FloatingToolbarItemSize),
        shape = CircleShape,
        color =
            if (selected) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                Color.Transparent
            },
        contentColor =
            if (selected) {
                MaterialTheme.colorScheme.onSecondaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(id = iconRes),
                contentDescription = null,
            )
            Text(
                text = stringResource(titleRes),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Preview(name = "Expanded rail hierarchy · light", showBackground = true, device = "id:pixel_tablet")
@Preview(
    name = "Expanded rail hierarchy · dark",
    showBackground = true,
    device = "id:pixel_tablet",
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun ExpandedRailHierarchyPreview() {
    TempoTheme {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(FloatingToolbarItemSpacing),
            horizontalAlignment = Alignment.Start,
        ) {
            TempoSoloActionButton(
                iconRes = R.drawable.ic_add,
                label = stringResource(R.string.add_task),
                onClick = {},
                expanded = true,
            )
            ExpandedRailPillPreviewStub(routinesSelected = false)
        }
    }
}

@Preview(name = "Moving indicator · bottom bar · light", showBackground = true, device = "id:pixel_9")
@Preview(
    name = "Moving indicator · bottom bar · dark",
    showBackground = true,
    device = "id:pixel_9",
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun NavPillIndicatorHorizontalPreview() {
    TempoTheme {
        Surface(
            shape = RoundedCornerShape(36.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            NavPillIndicatorContainer(
                selectedIndex = 1,
                axis = IndicatorAxis.Horizontal,
                indicatorColor = MaterialTheme.colorScheme.primary,
                cornerRadius = FloatingToolbarItemSize / 2,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            ) { slotModifier ->
                Row(
                    horizontalArrangement = Arrangement.spacedBy(FloatingToolbarItemSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_routine_outlined),
                        contentDescription = stringResource(R.string.routines),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = slotModifier(0).size(FloatingToolbarItemSize).padding(12.dp),
                    )
                    Row(
                        modifier = slotModifier(1).height(FloatingToolbarItemSize).padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_focus),
                            contentDescription = stringResource(R.string.focus),
                            tint = MaterialTheme.colorScheme.onPrimary,
                        )
                        Text(
                            text = stringResource(R.string.focus),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                    Icon(
                        painter = painterResource(id = R.drawable.ic_tasks_outlined),
                        contentDescription = stringResource(R.string.tasks),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = slotModifier(2).size(FloatingToolbarItemSize).padding(12.dp),
                    )
                }
            }
        }
    }
}
