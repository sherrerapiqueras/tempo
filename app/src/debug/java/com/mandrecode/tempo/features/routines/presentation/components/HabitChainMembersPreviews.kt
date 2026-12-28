package com.mandrecode.tempo.features.routines.presentation.components

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.mandrecode.tempo.core.ui.theme.LocalIsDarkTheme
import com.mandrecode.tempo.core.ui.theme.TempoTheme
import com.mandrecode.tempo.features.routines.domain.model.Habit
import com.mandrecode.tempo.features.routines.domain.model.HabitType
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.ChainMemberRef
import com.mandrecode.tempo.features.routines.presentation.RoutinesContract.HabitDraftItem
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime

private val PREVIEW_DATE = LocalDate(2026, 12, 28)
private val PREVIEW_CREATED = LocalDateTime(2026, 1, 1, 8, 0)

private val previewHabits =
    listOf(
        Habit(
            id = 1L,
            title = "Drink water",
            description = "",
            icon = "water_drop",
            createdDate = PREVIEW_CREATED,
            colorKey = "blue",
        ),
        Habit(
            id = 2L,
            title = "Stretch 5m",
            description = "",
            icon = "self_improvement",
            createdDate = PREVIEW_CREATED,
            colorKey = "blue",
            reminderDate = LocalDateTime(2026, 12, 28, 7, 30),
        ),
        Habit(
            id = 3L,
            title = "Read 10 pages",
            description = "",
            icon = "book",
            createdDate = PREVIEW_CREATED,
            colorKey = "green",
        ),
        Habit(
            id = 4L,
            title = "No caffeine",
            description = "",
            createdDate = PREVIEW_CREATED,
            habitType = HabitType.QUIT,
        ),
    )

private val previewNoOpActions =
    HabitChainMembersActions(
        onAddClick = {},
        onOpenHabit = {},
        onOpenDraftHabit = {},
        onRemoveMember = {},
        onReorderMembers = { _, _ -> },
        onToggleHabitCompletion = { _, _ -> },
    )

@Preview(name = "Empty", showBackground = true)
@Preview(name = "Empty Dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun HabitChainMembersEmptyPreview() {
    TempoTheme {
        Surface {
            HabitChainMembersSection(
                state =
                    HabitChainMembersState(
                        habits = previewHabits,
                        members = emptyList(),
                        draftHabits = emptyList(),
                        selectedDate = PREVIEW_DATE,
                        isPersistedChain = false,
                        chainColorKey = "blue",
                    ),
                actions = previewNoOpActions,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@Preview(name = "Single Member", showBackground = true)
@Composable
private fun HabitChainMembersSinglePreview() {
    TempoTheme {
        Surface {
            HabitChainMembersSection(
                state =
                    HabitChainMembersState(
                        habits = previewHabits,
                        members = listOf(ChainMemberRef.Existing(1L)),
                        draftHabits = emptyList(),
                        selectedDate = PREVIEW_DATE,
                        isPersistedChain = true,
                        chainColorKey = "blue",
                    ),
                actions = previewNoOpActions,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@Preview(name = "Populated With Draft", showBackground = true)
@Preview(name = "Populated Dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun HabitChainMembersDraftPreview() {
    TempoTheme {
        Surface {
            HabitChainMembersSection(
                state =
                    HabitChainMembersState(
                        habits = previewHabits,
                        members =
                            listOf(
                                ChainMemberRef.Existing(1L),
                                ChainMemberRef.Draft(1L),
                                ChainMemberRef.Existing(2L),
                            ),
                        draftHabits = listOf(HabitDraftItem(tempId = 1L, title = "Warm up", icon = "fitness_center")),
                        selectedDate = PREVIEW_DATE,
                        isPersistedChain = false,
                        chainColorKey = "blue",
                    ),
                actions = previewNoOpActions,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}

@Preview(name = "Add Picker Slide", showBackground = true)
@Preview(name = "Add Picker Slide Dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun HabitChainAddPickerPanePreview() {
    TempoTheme {
        Surface {
            Column(modifier = Modifier.padding(16.dp)) {
                HabitChainAddPickerPane(
                    state =
                        ChainAddPickerState(
                            parentChainTitle = "Morning Routine",
                            candidateHabits = previewHabits.filter { it.habitType == HabitType.BUILD },
                            linkedHabitIds = setOf(1L),
                            chainColorKey = "blue",
                            isPersistedChain = false,
                            colorScheme = MaterialTheme.colorScheme,
                            isDarkTheme = LocalIsDarkTheme.current,
                            placement = null,
                        ),
                    actions =
                        ChainAddPickerActions(
                            onBack = {},
                            onCreateNewHabit = {},
                            onToggleHabit = { _, _ -> },
                        ),
                )
            }
        }
    }
}
