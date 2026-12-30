package com.mandrecode.tempo.features.tasks.domain.usecase

import com.mandrecode.tempo.features.sharing.domain.repository.CategorySharingRepository
import com.mandrecode.tempo.features.tasks.domain.model.Category
import com.mandrecode.tempo.features.tasks.domain.model.CategoryDeletionSnapshot
import com.mandrecode.tempo.features.tasks.domain.repository.CategoryRepository
import com.mandrecode.tempo.features.tasks.domain.scheduler.TaskReminderScheduler
import jakarta.inject.Inject

class DeleteCategoryUseCase
    @Inject
    constructor(
        private val categoryRepository: CategoryRepository,
        private val taskReminderScheduler: TaskReminderScheduler,
        private val categorySharingRepository: CategorySharingRepository,
    ) {
        sealed class Result {
            data class Success(
                val snapshot: CategoryDeletionSnapshot,
                val isShared: Boolean = false,
            ) : Result()

            data object LastCategory : Result()

            data object CannotDeleteDefault : Result()

            data object Forbidden : Result()
        }

        suspend operator fun invoke(category: Category): Result {
            if (category.isDefault) {
                return Result.CannotDeleteDefault
            }
            val role = categorySharingRepository.getRoleForCategoryUid(category.uid)
            if (role != null && !role.canDeleteCategory) {
                return Result.Forbidden
            }
            if (categoryRepository.getCategoryCount() <= 1) {
                return Result.LastCategory
            }
            val snapshot = categoryRepository.deleteCategoryWithSnapshot(category)
            snapshot.tasks.forEach(taskReminderScheduler::cancel)
            return Result.Success(snapshot = snapshot, isShared = role != null)
        }
    }
