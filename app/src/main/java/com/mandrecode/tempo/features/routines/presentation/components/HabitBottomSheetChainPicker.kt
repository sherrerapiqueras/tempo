package com.mandrecode.tempo.features.routines.presentation.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.ui.editor.EDITOR_CONTROL_HEIGHT
import com.mandrecode.tempo.core.ui.editor.EditorAddButton
import com.mandrecode.tempo.core.ui.editor.EditorPropertyRow
import com.mandrecode.tempo.core.ui.theme.metadataLabel
import com.mandrecode.tempo.core.ui.util.rememberPressableButtonAnimation

private val HeaderAddButtonHeight = 36.dp

@Composable
internal fun HabitChainEmptyAddRow(
    onAddClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    EditorPropertyRow(
        iconPainter = painterResource(R.drawable.ic_list),
        iconContentDescription = stringResource(R.string.select_habits),
        iconBoxModifier = Modifier.width(48.dp).height(EDITOR_CONTROL_HEIGHT),
        modifier = modifier,
    ) {
        EditorAddButton(
            label = stringResource(R.string.chain_add_habits_empty),
            onClick = onAddClick,
            modifier =
                Modifier
                    .padding(start = 4.dp)
                    .testTag(CHAIN_ADD_HABIT_BUTTON_TEST_TAG),
        )
    }
}

@Composable
internal fun HabitChainSectionHeader(
    completedCount: Int,
    totalCount: Int,
    isPersistedChain: Boolean,
    onAddClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val badgeText = if (isPersistedChain) "$completedCount/$totalCount" else "$totalCount"
    EditorPropertyRow(
        iconPainter = painterResource(R.drawable.ic_list),
        iconContentDescription = stringResource(R.string.select_habits),
        iconBoxModifier = Modifier.width(48.dp).height(EDITOR_CONTROL_HEIGHT),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.weight(1f).padding(start = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.chain_habits_section_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Badge(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.testTag(CHAIN_HABIT_COUNT_BADGE_TEST_TAG),
            ) {
                Text(
                    text = badgeText,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    style = MaterialTheme.typography.metadataLabel,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        HabitChainHeaderAddButton(onClick = onAddClick)
    }
}

@Composable
private fun HabitChainHeaderAddButton(onClick: () -> Unit) {
    val haptic = LocalHapticFeedback.current
    val (interactionSource, cornerRadius) =
        rememberPressableButtonAnimation(baseRadius = HeaderAddButtonHeight / 2, pressedRadius = 10.dp)
    FilledTonalButton(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        },
        shape = RoundedCornerShape(cornerRadius.value),
        interactionSource = interactionSource,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
        modifier =
            Modifier
                .height(HeaderAddButtonHeight)
                .testTag(CHAIN_ADD_HABIT_BUTTON_TEST_TAG),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_add),
            contentDescription = null,
            modifier = Modifier.size(ButtonDefaults.IconSize),
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = stringResource(R.string.chain_add_habit_short),
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
        )
    }
}
