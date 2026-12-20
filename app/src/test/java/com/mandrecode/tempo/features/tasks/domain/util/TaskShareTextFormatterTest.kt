package com.mandrecode.tempo.features.tasks.domain.util

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.features.tasks.domain.model.Task
import org.junit.Test

class TaskShareTextFormatterTest {
    @Test
    fun givenBlankTitle_whenFormatted_thenReturnsNull() {
        assertThat(TaskShareTextFormatter.format(title = "", description = "Details")).isNull()
        assertThat(TaskShareTextFormatter.format(title = "   \n\t ", description = "Details")).isNull()
    }

    @Test
    fun givenTitleOnly_whenFormatted_thenReturnsTrimmedTitleWithNoTrailingBlankLines() {
        val payload =
            TaskShareTextFormatter.format(
                title = "  Buy groceries  ",
                description = "   \n ",
                subtasks = emptyList(),
            )

        assertThat(payload).isEqualTo(
            TaskSharePayload(
                subject = "Buy groceries",
                text = "Buy groceries",
            ),
        )
    }

    @Test
    fun givenTitleAndDescription_whenFormatted_thenSeparatesWithSingleBlankLine() {
        val payload =
            TaskShareTextFormatter.format(
                title = "Buy groceries",
                description = "  Get organic if available\nCheck expiry dates  ",
                subtasks = emptyList(),
            )

        assertThat(payload).isEqualTo(
            TaskSharePayload(
                subject = "Buy groceries",
                text =
                    """
                    Buy groceries

                    Get organic if available
                    Check expiry dates
                    """.trimIndent(),
            ),
        )
    }

    @Test
    fun givenTitleAndSubtasksWithoutDescription_whenFormatted_thenOmitsDescriptionAndFormatsChecklist() {
        val subtasks =
            listOf(
                Task(id = 2L, title = "Milk", description = "2% fat", isCompleted = false, parentTaskId = 1L),
                Task(id = 3L, title = "Eggs", description = "Free range", isCompleted = true, parentTaskId = 1L),
            )

        val payload =
            TaskShareTextFormatter.format(
                title = "Buy groceries",
                description = "",
                subtasks = subtasks,
            )

        assertThat(payload).isEqualTo(
            TaskSharePayload(
                subject = "Buy groceries",
                text =
                    """
                    Buy groceries

                    - [ ] Milk
                    - [x] Eggs
                    """.trimIndent(),
            ),
        )
    }

    @Test
    fun givenTitleDescriptionAndSubtasks_whenFormatted_thenIncludesAllThreeSections() {
        val subtasks =
            listOf(
                Task(id = 2L, title = "  Milk ", description = "", isCompleted = false, parentTaskId = 1L),
                Task(id = 3L, title = "Eggs", description = "", isCompleted = true, parentTaskId = 1L),
            )

        val payload =
            TaskShareTextFormatter.format(
                title = "Buy groceries",
                description = "Get organic if available",
                subtasks = subtasks,
            )

        assertThat(payload).isEqualTo(
            TaskSharePayload(
                subject = "Buy groceries",
                text =
                    """
                    Buy groceries

                    Get organic if available

                    - [ ] Milk
                    - [x] Eggs
                    """.trimIndent(),
            ),
        )
    }

    @Test
    fun givenBlankSubtaskTitles_whenFormatted_thenFiltersOutBlankSubtasks() {
        val subtasks =
            listOf(
                Task(id = 2L, title = "   ", description = "", isCompleted = false, parentTaskId = 1L),
                Task(id = 3L, title = "Bread", description = "", isCompleted = false, parentTaskId = 1L),
            )

        val payload =
            TaskShareTextFormatter.format(
                title = "Buy groceries",
                description = "",
                subtasks = subtasks,
            )

        assertThat(payload).isEqualTo(
            TaskSharePayload(
                subject = "Buy groceries",
                text = "Buy groceries\n\n- [ ] Bread",
            ),
        )
    }

    @Test
    fun givenOnlyBlankSubtaskTitles_whenFormatted_thenOmitsChecklistSection() {
        val subtasks =
            listOf(
                Task(id = 2L, title = "  ", description = "", isCompleted = false, parentTaskId = 1L),
            )

        val payload =
            TaskShareTextFormatter.format(
                title = "Buy groceries",
                description = "",
                subtasks = subtasks,
            )

        assertThat(payload).isEqualTo(
            TaskSharePayload(
                subject = "Buy groceries",
                text = "Buy groceries",
            ),
        )
    }
}
