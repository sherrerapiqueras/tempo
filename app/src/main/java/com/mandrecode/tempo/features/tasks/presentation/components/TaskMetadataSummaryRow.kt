package com.mandrecode.tempo.features.tasks.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.domain.model.Priority
import com.mandrecode.tempo.core.ui.theme.LocalIsDarkTheme
import com.mandrecode.tempo.core.ui.theme.TempoIcon
import com.mandrecode.tempo.core.ui.theme.resolveColor
import com.mandrecode.tempo.core.ui.util.color
import com.mandrecode.tempo.core.ui.util.containerColor
import com.mandrecode.tempo.core.ui.util.titleResId
import com.mandrecode.tempo.features.tasks.domain.model.Category

internal const val TASK_SHEET_METADATA_SUMMARY_ROW_TEST_TAG = "task_sheet_metadata_summary_row"
internal const val TASK_SHEET_METADATA_CATEGORY_INDICATOR_TEST_TAG = "task_sheet_metadata_category_indicator"
internal const val TASK_SHEET_METADATA_SECTION_INDICATOR_TEST_TAG = "task_sheet_metadata_section_indicator"
internal const val TASK_SHEET_METADATA_PRIORITY_INDICATOR_TEST_TAG = "task_sheet_metadata_priority_indicator"
internal const val TASK_SHEET_METADATA_REMINDER_INDICATOR_TEST_TAG = "task_sheet_metadata_reminder_indicator"
internal const val TASK_SHEET_METADATA_PERIODICITY_INDICATOR_TEST_TAG = "task_sheet_metadata_periodicity_indicator"
internal const val TASK_SHEET_METADATA_ATTACHMENTS_INDICATOR_TEST_TAG = "task_sheet_metadata_attachments_indicator"

private val SummarySlotGap = 6.dp
private val ConnectedPairGap = 2.dp
private val IndicatorHeight = 32.dp
private val PrimaryIndicatorWidth = 32.dp
private val SecondaryIndicatorWidth = 28.dp
private val UnsetSlotWidth = 28.dp
private val PrimaryIconSize = 16.dp
private val SecondaryIconSize = 14.dp
private val AttachmentIconSize = 14.dp
private val AttachmentIconTextGap = 4.dp
private val AttachmentHorizontalPadding = 8.dp
private val SquircleRadius = 10.dp
private val ConnectedInnerRadius = 4.dp
private const val CATEGORY_CONTAINER_ALPHA = 0.18f
private const val UNSET_ICON_ALPHA = 0.35f

private val SingleSquircleShape = RoundedCornerShape(SquircleRadius)
private val LeadingConnectedShape =
    RoundedCornerShape(
        topStart = SquircleRadius,
        bottomStart = SquircleRadius,
        topEnd = ConnectedInnerRadius,
        bottomEnd = ConnectedInnerRadius,
    )
private val TrailingConnectedShape =
    RoundedCornerShape(
        topStart = ConnectedInnerRadius,
        bottomStart = ConnectedInnerRadius,
        topEnd = SquircleRadius,
        bottomEnd = SquircleRadius,
    )

internal data class TaskMetadataSummaryData(
    val category: Category?,
    val sectionName: String?,
    val priority: Priority?,
    val formattedReminder: String?,
    val hasPeriodicity: Boolean,
    val attachmentsCount: Int,
    val showAttachments: Boolean = true,
)

@Composable
internal fun rememberTaskMetadataSummary(
    state: TaskBottomSheetBodyState,
    showAttachments: Boolean,
): TaskMetadataSummaryData =
    remember(
        state.categories,
        state.selectedCategoryId,
        state.sections,
        state.formState.sectionId,
        state.priority,
        state.formattedReminder,
        state.formState.periodicity,
        state.attachments.size,
        showAttachments,
    ) {
        TaskMetadataSummaryData(
            category = state.categories.firstOrNull { it.id == state.selectedCategoryId },
            sectionName = state.sections.firstOrNull { it.id == state.formState.sectionId }?.name,
            priority = state.priority,
            formattedReminder = state.formattedReminder,
            hasPeriodicity = state.formattedReminder != null && state.formState.periodicity != null,
            attachmentsCount = state.attachments.size,
            showAttachments = showAttachments,
        )
    }

/**
 * Single-row icon summary rendered inside the collapsed "Organize" tray (#663).
 *
 * Always shows the 4 base slots (Category, Priority, Reminder, Attachments) in fixed order:
 * active items render in semantic `10.dp` squircle containers while unset items render as bare
 * muted icons. Conditional Section and Periodicity indicators appear only when active as
 * `2.dp`-connected mini-squircles beside their parent indicator.
 */
@Composable
internal fun TaskMetadataSummaryRow(
    summary: TaskMetadataSummaryData,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.testTag(TASK_SHEET_METADATA_SUMMARY_ROW_TEST_TAG),
        horizontalArrangement = Arrangement.spacedBy(SummarySlotGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CategorySummaryIndicator(
            category = summary.category,
            sectionName = summary.sectionName,
        )
        PrioritySummaryIndicator(priority = summary.priority)
        ReminderSummaryIndicator(
            formattedReminder = summary.formattedReminder,
            hasPeriodicity = summary.hasPeriodicity,
        )
        if (summary.showAttachments) {
            AttachmentsSummaryIndicator(attachmentsCount = summary.attachmentsCount)
        }
    }
}

@Composable
private fun CategorySummaryIndicator(
    category: Category?,
    sectionName: String?,
) {
    val accent =
        resolveColor(
            colorKey = category?.color,
            colorScheme = MaterialTheme.colorScheme,
            isDarkTheme = LocalIsDarkTheme.current,
        )
    val containerColor = accent?.copy(alpha = CATEGORY_CONTAINER_ALPHA) ?: MaterialTheme.colorScheme.secondaryContainer
    val contentColor = accent ?: MaterialTheme.colorScheme.onSecondaryContainer
    val iconRes = category?.icon?.let { TempoIcon.fromName(it)?.iconRes } ?: R.drawable.ic_category
    val categoryName = category?.name?.takeIf { it.isNotBlank() }
    val description =
        when {
            categoryName == null -> stringResource(R.string.category_label)
            sectionName != null -> stringResource(R.string.metadata_summary_category_section, categoryName, sectionName)
            else -> stringResource(R.string.metadata_summary_category, categoryName)
        }

    SummaryTooltipAnchor(tooltipText = description) {
        if (sectionName != null) {
            ConnectedSummaryPair(
                primaryIconRes = iconRes,
                secondaryIconRes = R.drawable.ic_view_agenda,
                containerColor = containerColor,
                contentColor = contentColor,
                contentDescription = description,
                primaryTag = TASK_SHEET_METADATA_CATEGORY_INDICATOR_TEST_TAG,
                secondaryTag = TASK_SHEET_METADATA_SECTION_INDICATOR_TEST_TAG,
            )
        } else {
            ActiveIconSquircle(
                iconRes = iconRes,
                containerColor = containerColor,
                contentColor = contentColor,
                shape = SingleSquircleShape,
                modifier =
                    Modifier
                        .width(PrimaryIndicatorWidth)
                        .semantics { contentDescription = description }
                        .testTag(TASK_SHEET_METADATA_CATEGORY_INDICATOR_TEST_TAG),
            )
        }
    }
}

@Composable
private fun PrioritySummaryIndicator(priority: Priority?) {
    val description =
        if (priority != null) {
            stringResource(R.string.metadata_summary_priority, stringResource(priority.titleResId))
        } else {
            stringResource(R.string.metadata_summary_no_priority)
        }

    SummaryTooltipAnchor(tooltipText = description) {
        if (priority != null) {
            ActiveIconSquircle(
                iconRes = R.drawable.ic_flag,
                containerColor = priority.containerColor,
                contentColor = priority.color,
                shape = SingleSquircleShape,
                modifier =
                    Modifier
                        .width(PrimaryIndicatorWidth)
                        .semantics { contentDescription = description }
                        .testTag(TASK_SHEET_METADATA_PRIORITY_INDICATOR_TEST_TAG),
            )
        } else {
            UnsetSummaryIcon(
                iconRes = R.drawable.ic_flag,
                contentDescription = description,
                modifier = Modifier.testTag(TASK_SHEET_METADATA_PRIORITY_INDICATOR_TEST_TAG),
            )
        }
    }
}

@Composable
private fun ReminderSummaryIndicator(
    formattedReminder: String?,
    hasPeriodicity: Boolean,
) {
    val description =
        when {
            formattedReminder == null -> stringResource(R.string.metadata_summary_no_reminder)
            hasPeriodicity -> stringResource(R.string.metadata_summary_reminder_repeating, formattedReminder)
            else -> stringResource(R.string.metadata_summary_reminder, formattedReminder)
        }
    val containerColor = MaterialTheme.colorScheme.tertiaryContainer
    val contentColor = MaterialTheme.colorScheme.onTertiaryContainer

    SummaryTooltipAnchor(tooltipText = description) {
        when {
            formattedReminder != null && hasPeriodicity -> {
                ConnectedSummaryPair(
                    primaryIconRes = R.drawable.ic_reminder,
                    secondaryIconRes = R.drawable.ic_repeat,
                    containerColor = containerColor,
                    contentColor = contentColor,
                    contentDescription = description,
                    primaryTag = TASK_SHEET_METADATA_REMINDER_INDICATOR_TEST_TAG,
                    secondaryTag = TASK_SHEET_METADATA_PERIODICITY_INDICATOR_TEST_TAG,
                )
            }

            formattedReminder != null -> {
                ActiveIconSquircle(
                    iconRes = R.drawable.ic_reminder,
                    containerColor = containerColor,
                    contentColor = contentColor,
                    shape = SingleSquircleShape,
                    modifier =
                        Modifier
                            .width(PrimaryIndicatorWidth)
                            .semantics { contentDescription = description }
                            .testTag(TASK_SHEET_METADATA_REMINDER_INDICATOR_TEST_TAG),
                )
            }

            else -> {
                UnsetSummaryIcon(
                    iconRes = R.drawable.ic_reminder,
                    contentDescription = description,
                    modifier = Modifier.testTag(TASK_SHEET_METADATA_REMINDER_INDICATOR_TEST_TAG),
                )
            }
        }
    }
}

@Composable
private fun ConnectedSummaryPair(
    primaryIconRes: Int,
    secondaryIconRes: Int,
    containerColor: Color,
    contentColor: Color,
    contentDescription: String,
    primaryTag: String,
    secondaryTag: String,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(ConnectedPairGap),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.semantics(mergeDescendants = true) { this.contentDescription = contentDescription },
    ) {
        ActiveIconSquircle(
            iconRes = primaryIconRes,
            containerColor = containerColor,
            contentColor = contentColor,
            shape = LeadingConnectedShape,
            modifier = Modifier.width(PrimaryIndicatorWidth).testTag(primaryTag),
        )
        ActiveIconSquircle(
            iconRes = secondaryIconRes,
            containerColor = containerColor,
            contentColor = contentColor,
            shape = TrailingConnectedShape,
            iconSize = SecondaryIconSize,
            modifier = Modifier.width(SecondaryIndicatorWidth).testTag(secondaryTag),
        )
    }
}

@Composable
private fun AttachmentsSummaryIndicator(attachmentsCount: Int) {
    val description =
        if (attachmentsCount > 0) {
            pluralStringResource(R.plurals.metadata_summary_attachments_count, attachmentsCount, attachmentsCount)
        } else {
            stringResource(R.string.metadata_summary_no_attachments)
        }

    SummaryTooltipAnchor(tooltipText = description) {
        if (attachmentsCount > 0) {
            Row(
                modifier =
                    Modifier
                        .height(IndicatorHeight)
                        .clip(SingleSquircleShape)
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                        .padding(horizontal = AttachmentHorizontalPadding)
                        .semantics(mergeDescendants = true) { contentDescription = description }
                        .testTag(TASK_SHEET_METADATA_ATTACHMENTS_INDICATOR_TEST_TAG),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_attach_file),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(AttachmentIconSize),
                )
                Spacer(modifier = Modifier.width(AttachmentIconTextGap))
                Text(
                    text = attachmentsCount.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                )
            }
        } else {
            UnsetSummaryIcon(
                iconRes = R.drawable.ic_attach_file,
                contentDescription = description,
                modifier = Modifier.testTag(TASK_SHEET_METADATA_ATTACHMENTS_INDICATOR_TEST_TAG),
            )
        }
    }
}

@Composable
private fun ActiveIconSquircle(
    iconRes: Int,
    containerColor: Color,
    contentColor: Color,
    shape: RoundedCornerShape,
    modifier: Modifier = Modifier,
    iconSize: androidx.compose.ui.unit.Dp = PrimaryIconSize,
) {
    Box(
        modifier =
            modifier
                .height(IndicatorHeight)
                .clip(shape)
                .background(containerColor),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
private fun UnsetSummaryIcon(
    iconRes: Int,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .width(UnsetSlotWidth)
                .height(IndicatorHeight)
                .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = UNSET_ICON_ALPHA),
            modifier = Modifier.size(PrimaryIconSize),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SummaryTooltipAnchor(
    tooltipText: String,
    content: @Composable () -> Unit,
) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(text = tooltipText) } },
        state = rememberTooltipState(),
        focusable = false,
        enableUserInput = true,
        content = content,
    )
}
