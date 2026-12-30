package com.mandrecode.tempo.features.tasks.domain.usecase

import com.mandrecode.tempo.features.sharing.domain.repository.CategorySharingRepository
import com.mandrecode.tempo.features.tasks.domain.model.Task
import com.mandrecode.tempo.features.tasks.domain.model.TaskDeletionSnapshot
import com.mandrecode.tempo.features.tasks.domain.repository.TaskRepository
import com.mandrecode.tempo.features.tasks.domain.scheduler.TaskReminderScheduler
import jakarta.inject.Inject

class DeleteTaskUseCase
    @Inject
    constructor(
        private val taskRepository: TaskRepository,
        private val taskReminderScheduler: TaskReminderScheduler,
        private val categorySharingRepository: CategorySharingRepository,
    ) {
        suspend operator fun invoke(task: Task): TaskDeletionSnapshot.TaskTree {
            val role = categorySharingRepository.getRoleForCategoryId(task.categoryId)
            if (role != null && !role.canWriteChildren) {
                return TaskDeletionSnapshot.TaskTree(rootTaskId = task.id, tasks = emptyList())
            }
            val snapshot = taskRepository.deleteTaskWithSnapshot(task.id)
            snapshot.tasks.forEach(taskReminderScheduler::cancel)
            return snapshot
        }
    }
