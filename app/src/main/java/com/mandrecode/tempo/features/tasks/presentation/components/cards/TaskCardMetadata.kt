package com.mandrecode.tempo.features.tasks.presentation.components.cards

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.domain.model.Priority
import com.mandrecode.tempo.core.ui.components.CardGroupPosition
import com.mandrecode.tempo.core.ui.theme.LocalIsDarkTheme
import com.mandrecode.tempo.core.ui.theme.TempoIcon
import com.mandrecode.tempo.core.ui.theme.metadataLabel
import com.mandrecode.tempo.core.ui.theme.resolveColor
import com.mandrecode.tempo.core.ui.theme.subtaskTitle
import com.mandrecode.tempo.core.ui.util.color
import com.mandrecode.tempo.core.ui.util.containerColor
import com.mandrecode.tempo.features.tasks.domain.model.Category
import com.mandrecode.tempo.features.tasks.domain.model.Task

/** A ceiling for the category badge, so a long name can never crowd the date out of the row. */
private val CategoryBadgeMaxWidth = 140.dp

@Composable
internal fun SubtaskItem(
    subtask: Task,
    onToggleCompletion: (Task) -> Unit,
    onEdit: (Task) -> Unit,
    haptic: HapticFeedback,
    modifier: Modifier = Modifier,
    groupPosition: CardGroupPosition = CardGroupPosition.SINGLE,
    reorderable: Boolean = false,
    extraBadgeLabel: String? = null,
) {
    val hasMetadata =
        subtask.priority != null ||
            subtask.reminderDate != null ||
            (subtask.isCompleted && subtask.completedAt != null) ||
            subtask.description.isNotBlank() ||
            subtask.hasAttachments ||
            extraBadgeLabel != null

    val checkboxRadius by animateDpAsState(
        targetValue = if (subtask.isCompleted) 12.dp else 18.dp,
        animationSpec =
            spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMedium,
            ),
        label = "subtask_checkbox_radius",
    )

    val subtaskShape = groupPosition.animatedShape(20.dp)

    val subtaskColor by animateColorAsState(
        targetValue =
            if (subtask.isCompleted) {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.02f)
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)
            },
        animationSpec = tween(CARD_CONTENT_ANIM_DURATION_MS),
        label = "subtask_color",
    )

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(subtaskShape)
                .background(subtaskColor)
                .clickable { onEdit(subtask) }
                .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (reorderable) {
            Icon(
                painter = painterResource(R.drawable.ic_drag_handle),
                contentDescription = stringResource(R.string.reorder_subtask),
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f),
            )

            Spacer(modifier = Modifier.width(8.dp))
        }

        SubtaskCheckbox(
            isCompleted = subtask.isCompleted,
            checkboxRadius = checkboxRadius,
            onToggle = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onToggleCompletion(subtask)
            },
        )

        Spacer(modifier = Modifier.width(16.dp))

        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .animateContentSize(animationSpec = tween(CARD_CONTENT_ANIM_DURATION_MS)),
        ) {
            Text(
                text = subtask.title,
                style =
                    MaterialTheme.typography.subtaskTitle.copy(
                        textDecoration = if (subtask.isCompleted) TextDecoration.LineThrough else null,
                    ),
                color =
                    if (subtask.isCompleted) {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f)
                    },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            AnimatedVisibility(
                visible = hasMetadata,
                enter = fadeIn(animationSpec = tween(METADATA_ROW_FADE_IN_MS)),
                exit = fadeOut(animationSpec = tween(METADATA_ROW_FADE_OUT_MS)),
            ) {
                SubtaskMetadataRow(subtask = subtask, extraBadgeLabel = extraBadgeLabel)
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        Icon(
            painter = painterResource(R.drawable.ic_chevron_right),
            contentDescription = stringResource(R.string.open_subtask),
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
        )
    }
}

@Composable
private fun SubtaskCheckbox(
    isCompleted: Boolean,
    checkboxRadius: Dp,
    onToggle: () -> Unit,
) {
    val backgroundColor =
        if (isCompleted) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f)
        }
    val borderModifier =
        if (!isCompleted) {
            Modifier.border(
                width = 2.dp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f),
                shape = RoundedCornerShape(checkboxRadius),
            )
        } else {
            Modifier
        }

    Box(
        modifier =
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(checkboxRadius))
                .clickable(onClick = onToggle)
                .background(backgroundColor)
                .then(borderModifier),
        contentAlignment = Alignment.Center,
    ) {
        if (isCompleted) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = stringResource(R.string.completed),
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun SubtaskMetadataRow(
    subtask: Task,
    extraBadgeLabel: String? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.padding(top = 4.dp),
    ) {
        if (subtask.description.isNotBlank()) {
            Icon(
                painter = painterResource(R.drawable.ic_short_text),
                contentDescription = stringResource(R.string.description),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp),
            )
        }

        if (subtask.priority != null) {
            PriorityFlagIcon(priority = subtask.priority, badgeSize = 20.dp, iconSize = 12.dp)
        }

        if (subtask.hasAttachments) {
            Icon(
                painter = painterResource(R.drawable.ic_attach_file),
                contentDescription = stringResource(R.string.attachments),
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(14.dp),
            )
        }

        if (extraBadgeLabel != null) {
            Badge(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Text(
                    text = extraBadgeLabel,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    style = MaterialTheme.typography.metadataLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }

        Box(modifier = Modifier.heightIn(min = 20.dp), contentAlignment = Alignment.CenterStart) {
            val badgeState = subtask.metadataBadgeState()
            AnimatedContent(
                targetState = badgeState,
                transitionSpec = {
                    (
                        fadeIn(animationSpec = tween(durationMillis = 180)) togetherWith
                            fadeOut(animationSpec = tween(durationMillis = 120))
                    ).using(SizeTransform(clip = false))
                },
                label = "subtaskBadge",
            ) { kind ->
                when (kind) {
                    is MetadataBadgeState.Completed -> {
                        Badge(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier =
                                    Modifier.padding(
                                        horizontal = 6.dp,
                                        vertical = 2.dp,
                                    ),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = stringResource(R.string.completed),
                                    modifier = Modifier.size(10.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = getSimpleFormattedDate(kind.completedAt),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.metadataLabel,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    is MetadataBadgeState.Reminder -> {
                        Badge(
                            containerColor =
                                MaterialTheme.colorScheme.tertiaryContainer.copy(
                                    alpha = 0.6f,
                                ),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier =
                                    Modifier.padding(
                                        horizontal = 6.dp,
                                        vertical = 2.dp,
                                    ),
                            ) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_reminder),
                                    contentDescription = stringResource(R.string.reminder_label),
                                    modifier = Modifier.size(10.dp),
                                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = getSimpleFormattedDate(kind.reminderDate),
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    style = MaterialTheme.typography.metadataLabel,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    MetadataBadgeState.None -> {
                        Spacer(modifier = Modifier.size(0.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun PriorityFlagIcon(
    priority: Priority,
    badgeSize: Dp,
    iconSize: Dp,
) {
    Box(
        modifier =
            Modifier
                .size(badgeSize)
                .clip(CircleShape)
                .background(priority.containerColor),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_flag),
            contentDescription = stringResource(R.string.priority_label),
            tint = priority.color,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
internal fun MetadataRow(
    task: Task,
    subtasks: List<Task>,
    category: Category? = null,
) {
    val taskBadgeState = task.metadataBadgeState()

    val completedCount = remember(subtasks) { subtasks.count { it.isCompleted } }
    val metadataItems =
        buildList<MetadataItem> {
            // First, because it is the one piece of context the list around the card cannot supply:
            // wherever a task is shown next to work from every other part of someone's life, the
            // category is what tells two similarly-named errands apart.
            if (category != null) {
                // Not flexible. A weighted child is *capped* at its share and does not hand back
                // what it leaves unused, so two of them split the row down the middle — which had
                // a short "Inbox" sitting in half a row while the date beside it ellipsised into
                // empty space. Only the date flexes now, and it gets everything the rest leaves.
                add(
                    MetadataItem("category") {
                        // A wider gap after the category than between the badges that follow it. It
                        // is a different kind of fact — where the task lives, rather than something
                        // about the task — and flush against the priority disc the two coloured
                        // pills scanned as one two-tone control.
                        Box(modifier = Modifier.padding(end = 4.dp)) { CategoryBadge(category) }
                    },
                )
            }
            if (task.priority != null) {
                add(
                    MetadataItem("priority") {
                        PriorityFlagIcon(priority = task.priority, badgeSize = 18.dp, iconSize = 12.dp)
                    },
                )
            }
            if (task.periodicity != null) {
                add(
                    MetadataItem("periodicity") {
                        MetadataIcon(R.drawable.ic_repeat, stringResource(R.string.periodicity_label))
                    },
                )
            }
            if (task.hasAttachments) {
                add(
                    MetadataItem("attachments") {
                        MetadataIcon(R.drawable.ic_attach_file, stringResource(R.string.attachments))
                    },
                )
            }
            if (taskBadgeState != MetadataBadgeState.None) {
                add(
                    MetadataItem("taskBadge", flexible = true) {
                        TaskDateBadge(taskBadgeState)
                    },
                )
            }
            if (subtasks.isNotEmpty()) {
                add(
                    MetadataItem("subtaskCount") {
                        SubtaskCountBadge(
                            completedCount = completedCount,
                            totalCount = subtasks.size,
                        )
                    },
                )
            }
        }

    MetadataOverflowRow(
        items = metadataItems,
        modifier = Modifier.padding(top = 4.dp),
    )
}

/** A bare fact about the task — it repeats, it has files — told by its icon alone. */
@Composable
private fun MetadataIcon(
    @DrawableRes iconRes: Int,
    contentDescription: String,
) {
    Icon(
        painter = painterResource(iconRes),
        contentDescription = contentDescription,
        tint = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.size(16.dp),
    )
}

private data class MetadataItem(
    val key: String,
    val flexible: Boolean = false,
    val content: @Composable () -> Unit,
)

@Composable
private fun MetadataOverflowRow(
    items: List<MetadataItem>,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return

    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier,
    ) {
        items.forEach { item ->
            if (item.flexible) {
                Box(modifier = Modifier.weight(1f, fill = false)) {
                    item.content()
                }
            } else {
                item.content()
            }
        }
    }
}

/**
 * The task's category, drawn to the same recipe as the date and count badges beside it so the row
 * reads as one set of labels rather than a badge plus something else.
 *
 * The icon is decorative here — the name is right next to it, and a screen reader announcing
 * "briefcase, Work" would be saying the same thing twice — so the name carries the description.
 *
 * The badge speaks with one voice, and nothing inside it speaks at all. Merely describing the row
 * would leave the name underneath still contributing its own text, and this badge lives inside a
 * clickable card that merges everything below it into a single announcement — where the category
 * would then be read twice, once as "Category: Work" and again as "Work".
 */
@Composable
private fun CategoryBadge(category: Category) {
    val iconRes = TempoIcon.fromName(category.icon)?.iconRes
    val accent =
        resolveColor(
            colorKey = category.color,
            colorScheme = MaterialTheme.colorScheme,
            isDarkTheme = LocalIsDarkTheme.current,
        ) ?: MaterialTheme.colorScheme.onSurfaceVariant
    val label = stringResource(R.string.task_category_badge_description, category.name)

    Badge(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier =
                Modifier
                    // Unweighted, so without a ceiling a very long category name would measure its
                    // full width and leave the date nothing. Wide enough for the names people
                    // actually write; past it the name ellipsises rather than the date vanishing.
                    .widthIn(max = CategoryBadgeMaxWidth)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
                    .clearAndSetSemantics { contentDescription = label },
        ) {
            if (iconRes != null) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    modifier = Modifier.size(10.dp),
                    tint = accent,
                )
                Spacer(modifier = Modifier.width(3.dp))
            }
            Text(
                text = category.name,
                color = accent,
                style = MaterialTheme.typography.metadataLabel,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SubtaskCountBadge(
    completedCount: Int,
    totalCount: Int,
) {
    Badge(
        containerColor =
            MaterialTheme.colorScheme.secondaryContainer.copy(
                alpha = 0.3f,
            ),
    ) {
        Text(
            text = "$completedCount/$totalCount",
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier.padding(
                    horizontal = 6.dp,
                    vertical = 2.dp,
                ),
            style = MaterialTheme.typography.metadataLabel,
        )
    }
}
