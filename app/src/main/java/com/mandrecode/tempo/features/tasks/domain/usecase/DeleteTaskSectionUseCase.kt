package com.mandrecode.tempo.features.tasks.domain.usecase

import com.mandrecode.tempo.features.sharing.domain.repository.CategorySharingRepository
import com.mandrecode.tempo.features.tasks.domain.model.SectionDeletionSnapshot
import com.mandrecode.tempo.features.tasks.domain.repository.TaskSectionRepository
import jakarta.inject.Inject

/**
 * Deletes a section (#61), moving its tasks — completed ones too — to unsectioned. Reminders are
 * independent of sections, so there is no scheduler work here.
 */
class DeleteTaskSectionUseCase
    @Inject
    constructor(
        private val repository: TaskSectionRepository,
        private val categorySharingRepository: CategorySharingRepository,
    ) {
        /** The snapshot undo needs, or null when the section was already gone or read-only. */
        suspend operator fun invoke(id: Long): SectionDeletionSnapshot? {
            val section = repository.getSectionById(id)
            val role = section?.let { categorySharingRepository.getRoleForCategoryId(it.categoryId) }
            val canDelete = section != null && (role == null || role.canWriteChildren)
            return if (canDelete) repository.deleteSectionWithSnapshot(id) else null
        }
    }
