package com.mandrecode.tempo.features.tasks.domain.usecase

import com.mandrecode.tempo.features.sharing.domain.repository.CategorySharingRepository
import com.mandrecode.tempo.features.tasks.domain.repository.TaskRepository
import com.mandrecode.tempo.features.tasks.domain.repository.TaskSectionRepository
import jakarta.inject.Inject

/**
 * Moves a top-level task into a section of its own category (#61), or out to unsectioned when
 * [sectionId] is null, at [index] among the section's active tasks.
 */
class MoveTaskToSectionUseCase
    @Inject
    constructor(
        private val sectionRepository: TaskSectionRepository,
        private val taskRepository: TaskRepository,
        private val categorySharingRepository: CategorySharingRepository,
    ) {
        /** Returns false when the move is not allowed (unknown task, viewer role, or another category). */
        suspend operator fun invoke(
            taskId: Long,
            sectionId: Long?,
            index: Int,
        ): Boolean {
            val task = taskRepository.getTaskById(taskId)
            val role = task?.let { categorySharingRepository.getRoleForCategoryId(it.categoryId) }
            val allowed = task != null && (role == null || role.canWriteChildren)
            return if (allowed) {
                sectionRepository.moveTaskToSection(taskId, sectionId, index.coerceAtLeast(0))
            } else {
                false
            }
        }
    }
