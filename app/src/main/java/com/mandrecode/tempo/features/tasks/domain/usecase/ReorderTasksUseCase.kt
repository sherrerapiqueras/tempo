package com.mandrecode.tempo.features.tasks.domain.usecase

import com.mandrecode.tempo.core.domain.util.FractionalRank
import com.mandrecode.tempo.features.sharing.domain.repository.CategorySharingRepository
import com.mandrecode.tempo.features.tasks.domain.model.Task
import com.mandrecode.tempo.features.tasks.domain.repository.TaskRepository
import jakarta.inject.Inject

/**
 * Moves the task at [fromIndex] to [toIndex] within [tasks] using fractional indexing so only the
 * moved row is written (1 `pending_changes` entry) unless a collision or length guard triggers a
 * scoped rebalance (#659).
 */
class ReorderTasksUseCase
    @Inject
    constructor(
        private val taskRepository: TaskRepository,
        private val categorySharingRepository: CategorySharingRepository,
    ) {
        suspend operator fun invoke(
            fromIndex: Int,
            toIndex: Int,
            tasks: List<Task>,
        ) {
            if (fromIndex !in tasks.indices || toIndex !in tasks.indices || fromIndex == toIndex) return
            val role = categorySharingRepository.getRoleForCategoryId(tasks[fromIndex].categoryId)
            if (role != null && !role.canWriteChildren) return
            reorderAllowedTasks(fromIndex, toIndex, tasks)
        }

        private suspend fun reorderAllowedTasks(
            fromIndex: Int,
            toIndex: Int,
            tasks: List<Task>,
        ) {
            val reorderedTasks = tasks.toMutableList()
            val movedTask = reorderedTasks.removeAt(fromIndex)
            reorderedTasks.add(toIndex, movedTask)

            val prevRank = reorderedTasks.getOrNull(toIndex - 1)?.rank
            val nextRank = reorderedTasks.getOrNull(toIndex + 1)?.rank
            val midpoint = FractionalRank.tryBetweenOrNull(prevRank, nextRank)

            if (midpoint != null) {
                if (movedTask.rank != midpoint) {
                    taskRepository.updateTaskRank(movedTask.id, midpoint)
                }
                return
            }

            // Rebalance only within the existing bounds of this slice so tasks outside a subset
            // (e.g. a tied run under BY_DATE or a section slice) keep their relative ordering
            // while bloated (>64-char) or colliding keys are shortened.
            val ranks = FractionalRank.rebalanceSlice(tasks.map { it.rank }, reorderedTasks.size)
            val tasksToUpdate =
                reorderedTasks.mapIndexedNotNull { index, task ->
                    val newRank = ranks[index]
                    task.copy(rank = newRank).takeIf { task.rank != newRank }
                }
            if (tasksToUpdate.isNotEmpty()) {
                taskRepository.updateTasks(tasksToUpdate)
            }
        }
    }
