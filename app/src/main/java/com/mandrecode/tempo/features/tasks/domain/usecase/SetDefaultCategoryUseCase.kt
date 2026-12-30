package com.mandrecode.tempo.features.tasks.domain.usecase

import com.mandrecode.tempo.features.sharing.domain.repository.CategorySharingRepository
import com.mandrecode.tempo.features.tasks.domain.repository.CategoryRepository
import jakarta.inject.Inject

class SetDefaultCategoryUseCase
    @Inject
    constructor(
        private val categoryRepository: CategoryRepository,
        private val categorySharingRepository: CategorySharingRepository,
    ) {
        suspend operator fun invoke(categoryId: Long): Boolean {
            val role = categorySharingRepository.getRoleForCategoryId(categoryId)
            if (role != null && !role.canSetAsDefault) {
                return false
            }
            categoryRepository.setDefaultCategory(categoryId)
            return true
        }
    }
