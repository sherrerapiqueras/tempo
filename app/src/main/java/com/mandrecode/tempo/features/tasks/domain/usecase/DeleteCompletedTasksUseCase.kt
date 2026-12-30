package com.mandrecode.tempo.features.tasks.domain.usecase

import com.mandrecode.tempo.features.sharing.domain.repository.CategorySharingRepository
import com.mandrecode.tempo.features.tasks.domain.model.TaskDeletionSnapshot
import com.mandrecode.tempo.features.tasks.domain.repository.TaskRepository
import com.mandrecode.tempo.features.tasks.domain.scheduler.TaskReminderScheduler
import jakarta.inject.Inject

class DeleteCompletedTasksUseCase
    @Inject
    constructor(
        private val taskRepository: TaskRepository,
        private val taskReminderScheduler: TaskReminderScheduler,
        private val categorySharingRepository: CategorySharingRepository,
    ) {
        suspend operator fun invoke(categoryId: Long): TaskDeletionSnapshot.CompletedTasks {
            val role = categorySharingRepository.getRoleForCategoryId(categoryId)
            if (role != null && !role.canWriteChildren) {
                return TaskDeletionSnapshot.CompletedTasks(categoryId = categoryId, tasks = emptyList())
            }
            return taskRepository.deleteCompletedTasksWithSnapshot(categoryId).also { snapshot ->
                snapshot.tasks.forEach { taskReminderScheduler.cancel(it) }
            }
        }
    }
