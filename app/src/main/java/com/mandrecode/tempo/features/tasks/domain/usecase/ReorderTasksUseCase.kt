package com.mandrecode.tempo.features.tasks.domain.usecase

import com.mandrecode.tempo.core.domain.util.FractionalRank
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
    ) {
        suspend operator fun invoke(
            fromIndex: Int,
            toIndex: Int,
            tasks: List<Task>,
        ) {
            if (fromIndex !in tasks.indices || toIndex !in tasks.indices || fromIndex == toIndex) return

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
            // (e.g. a tied run under BY_DATE or a section slice) keep their relative ordering.
            val sortedExisting = tasks.map { it.rank }.sorted()
            val allDistinct = sortedExisting.distinct().size == sortedExisting.size
            val ranks =
                if (allDistinct) {
                    sortedExisting
                } else {
                    FractionalRank.generateNKeys(reorderedTasks.size)
                }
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
