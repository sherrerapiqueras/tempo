package com.mandrecode.tempo.features.tasks.presentation.model

import com.mandrecode.tempo.features.tasks.domain.model.Task

/**
 * A single criterion a [SortOption] applies before falling back to the user's manual order.
 *
 * Selectors return `null` for "unset" (no reminder date, no priority). Unset always sorts last,
 * so an undated task never outranks a dated one.
 */
enum class TaskSortCriterion(
    private val selector: (Task) -> Comparable<*>?,
) {
    REMINDER_DATE({ it.reminderDate }),
    PRIORITY({ it.priority?.sortOrder }),
    TITLE({ it.title.lowercase() }),
    ;

    fun compare(
        first: Task,
        second: Task,
    ): Int {
        val firstValue = selector(first)
        val secondValue = selector(second)
        return when {
            firstValue == null && secondValue == null -> 0
            firstValue == null -> 1
            secondValue == null -> -1
            else -> compareValues(firstValue, secondValue)
        }
    }
}

/**
 * The single source of truth for how each [SortOption] orders tasks.
 *
 * Both the comparator used to sort the list and the tie test used to decide which tasks the user
 * may hand-reorder are derived from the same criteria list, so they cannot drift apart — a
 * criterion the comparator applies but the tie test forgets would let a task be dragged past one
 * the sort can actually distinguish it from, and the next emission would silently undo the drag.
 */
object TaskSortCriteria {
    // Held as constants rather than built per call: areTied() runs once per adjacent pair of
    // active tasks on every emission of the tasks flow.
    private val byDate = listOf(TaskSortCriterion.REMINDER_DATE, TaskSortCriterion.PRIORITY)
    private val byPriority = listOf(TaskSortCriterion.PRIORITY, TaskSortCriterion.REMINDER_DATE)
    private val byTitle = listOf(TaskSortCriterion.TITLE)

    /** The criteria applied before manual order. Empty for [SortOption.MANUAL] — it *is* manual order. */
    fun criteriaFor(sortOption: SortOption): List<TaskSortCriterion> =
        when (sortOption) {
            SortOption.BY_DATE -> byDate
            SortOption.BY_PRIORITY -> byPriority
            SortOption.BY_TITLE -> byTitle
            SortOption.MANUAL -> emptyList()
        }

    /**
     * Total order for [sortOption]: its criteria, then the user's manual fractional [Task.rank],
     * then [Task.uid] (deterministic across synced devices), then local id as final fallback.
     */
    fun comparator(sortOption: SortOption): Comparator<Task> {
        val criteria = criteriaFor(sortOption)
        return Comparator { first, second ->
            criteria.firstNotNullOfOrNull { criterion ->
                criterion.compare(first, second).takeIf { it != 0 }
            } ?: compareValuesBy(first, second, { it.rank }, { it.uid }, { it.id })
        }
    }

    /**
     * Whether [sortOption] has no criterion left to tell these two tasks apart, so their relative
     * order is the user's to decide.
     */
    fun areTied(
        first: Task,
        second: Task,
        sortOption: SortOption,
    ): Boolean = criteriaFor(sortOption).all { it.compare(first, second) == 0 }
}
