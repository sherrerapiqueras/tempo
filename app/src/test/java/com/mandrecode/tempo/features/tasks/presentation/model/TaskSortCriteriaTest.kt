package com.mandrecode.tempo.features.tasks.presentation.model

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.domain.model.Priority
import com.mandrecode.tempo.features.tasks.domain.model.Task
import kotlinx.datetime.LocalDateTime
import org.junit.Test

class TaskSortCriteriaTest {
    @Test
    fun `by date sorts by reminder date with undated last`() {
        val later = task(id = 1, reminderDate = LocalDateTime(2025, 6, 15, 10, 0))
        val undated = task(id = 2, reminderDate = null)
        val earlier = task(id = 3, reminderDate = LocalDateTime(2025, 1, 1, 10, 0))

        val sorted = listOf(later, undated, earlier).sortedWith(TaskSortCriteria.comparator(SortOption.BY_DATE))

        assertThat(sorted.map { it.id }).containsExactly(3L, 1L, 2L).inOrder()
    }

    @Test
    fun `by priority sorts by priority with unprioritised last`() {
        val low = task(id = 1, priority = Priority.LOW)
        val high = task(id = 2, priority = Priority.HIGH)
        val medium = task(id = 3, priority = Priority.MEDIUM)
        val none = task(id = 4, priority = null)

        val sorted = listOf(low, high, medium, none).sortedWith(TaskSortCriteria.comparator(SortOption.BY_PRIORITY))

        assertThat(sorted.map { it.id }).containsExactly(2L, 3L, 1L, 4L).inOrder()
    }

    @Test
    fun `by priority breaks a priority tie with the closer reminder`() {
        val nextMonth =
            task(id = 1, priority = Priority.HIGH, reminderDate = LocalDateTime(2025, 7, 1, 9, 0))
        val today =
            task(id = 2, priority = Priority.HIGH, reminderDate = LocalDateTime(2025, 6, 1, 9, 0))

        val sorted = listOf(nextMonth, today).sortedWith(TaskSortCriteria.comparator(SortOption.BY_PRIORITY))

        assertThat(sorted.map { it.id }).containsExactly(2L, 1L).inOrder()
    }

    @Test
    fun `by priority sorts a dated task above an undated one of the same priority`() {
        val undated = task(id = 1, priority = Priority.HIGH, reminderDate = null)
        val dated =
            task(id = 2, priority = Priority.HIGH, reminderDate = LocalDateTime(2025, 6, 1, 9, 0))

        val sorted = listOf(undated, dated).sortedWith(TaskSortCriteria.comparator(SortOption.BY_PRIORITY))

        assertThat(sorted.map { it.id }).containsExactly(2L, 1L).inOrder()
    }

    @Test
    fun `by date breaks a datetime tie with priority`() {
        val sameMoment = LocalDateTime(2025, 6, 1, 9, 0)
        val low = task(id = 1, priority = Priority.LOW, reminderDate = sameMoment)
        val high = task(id = 2, priority = Priority.HIGH, reminderDate = sameMoment)

        val sorted = listOf(low, high).sortedWith(TaskSortCriteria.comparator(SortOption.BY_DATE))

        assertThat(sorted.map { it.id }).containsExactly(2L, 1L).inOrder()
    }

    @Test
    fun `fully tied tasks fall back to manual rank order`() {
        val sameMoment = LocalDateTime(2025, 6, 1, 9, 0)
        val second = task(id = 1, priority = Priority.HIGH, reminderDate = sameMoment, rank = "a9")
        val first = task(id = 2, priority = Priority.HIGH, reminderDate = sameMoment, rank = "a4")

        val sorted = listOf(second, first).sortedWith(TaskSortCriteria.comparator(SortOption.BY_PRIORITY))

        assertThat(sorted.map { it.id }).containsExactly(2L, 1L).inOrder()
    }

    @Test
    fun `by title sorts case-insensitively then by manual rank`() {
        val beta = task(id = 1, title = "beta")
        val alphaSecond = task(id = 2, title = "Alpha", rank = "a7")
        val alphaFirst = task(id = 3, title = "alpha", rank = "a3")

        val sorted = listOf(beta, alphaSecond, alphaFirst).sortedWith(TaskSortCriteria.comparator(SortOption.BY_TITLE))

        assertThat(sorted.map { it.id }).containsExactly(3L, 2L, 1L).inOrder()
    }

    @Test
    fun `manual sorts by manual rank alone`() {
        val third = task(id = 1, priority = Priority.HIGH, rank = "a8")
        val first = task(id = 2, priority = null, rank = "a1")
        val second = task(id = 3, priority = Priority.LOW, rank = "a5")

        val sorted = listOf(third, first, second).sortedWith(TaskSortCriteria.comparator(SortOption.MANUAL))

        assertThat(sorted.map { it.id }).containsExactly(2L, 3L, 1L).inOrder()
    }

    @Test
    fun `exact rank ties break deterministically by uid ascending`() {
        val second = task(id = 1, rank = "a3", uid = "zzzz")
        val first = task(id = 9, rank = "a3", uid = "aaaa")

        val sorted = listOf(second, first).sortedWith(TaskSortCriteria.comparator(SortOption.MANUAL))

        assertThat(sorted.map { it.id }).containsExactly(9L, 1L).inOrder()
    }

    @Test
    fun `tasks equal in every respect are ordered by id so reloads agree`() {
        val second = task(id = 7, rank = "a3", uid = "same")
        val first = task(id = 2, rank = "a3", uid = "same")

        val sorted = listOf(second, first).sortedWith(TaskSortCriteria.comparator(SortOption.MANUAL))

        assertThat(sorted.map { it.id }).containsExactly(2L, 7L).inOrder()
    }

    @Test
    fun `areTied is true only when every criterion of the sort compares equal`() {
        val sameMoment = LocalDateTime(2025, 6, 1, 9, 0)
        val high = task(id = 1, priority = Priority.HIGH, reminderDate = sameMoment)
        val highTwin = task(id = 2, priority = Priority.HIGH, reminderDate = sameMoment, rank = "a5")
        val highLater =
            task(id = 3, priority = Priority.HIGH, reminderDate = LocalDateTime(2025, 6, 2, 9, 0))

        assertThat(TaskSortCriteria.areTied(high, highTwin, SortOption.BY_PRIORITY)).isTrue()
        assertThat(TaskSortCriteria.areTied(high, highLater, SortOption.BY_PRIORITY)).isFalse()
        assertThat(TaskSortCriteria.areTied(high, highLater, SortOption.BY_TITLE)).isTrue()
    }

    @Test
    fun `areTied treats two unset values as equal`() {
        val first = task(id = 1, priority = null, reminderDate = null)
        val second = task(id = 2, priority = null, reminderDate = null)

        assertThat(TaskSortCriteria.areTied(first, second, SortOption.BY_PRIORITY)).isTrue()
        assertThat(TaskSortCriteria.areTied(first, second, SortOption.BY_DATE)).isTrue()
    }

    @Test
    fun `manual ties every task, so the whole list is the user's to order`() {
        val high = task(id = 1, priority = Priority.HIGH)
        val low = task(id = 2, priority = Priority.LOW, reminderDate = LocalDateTime(2025, 6, 1, 9, 0))

        assertThat(TaskSortCriteria.areTied(high, low, SortOption.MANUAL)).isTrue()
    }

    private fun task(
        id: Long,
        title: String = "Task",
        priority: Priority? = null,
        reminderDate: LocalDateTime? = null,
        rank: String = "a0",
        uid: String = "",
    ) = Task(
        id = id,
        title = title,
        description = "",
        priority = priority,
        reminderDate = reminderDate,
        rank = rank,
        uid = uid,
    )
}
