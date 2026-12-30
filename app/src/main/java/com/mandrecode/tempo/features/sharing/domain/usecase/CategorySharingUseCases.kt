package com.mandrecode.tempo.features.sharing.domain.usecase

import com.mandrecode.tempo.core.domain.model.DEFAULT_INBOX_UID
import com.mandrecode.tempo.features.sharing.domain.model.CategoryMember
import com.mandrecode.tempo.features.sharing.domain.model.CategoryRole
import com.mandrecode.tempo.features.sharing.domain.model.ShareableRole
import com.mandrecode.tempo.features.sharing.domain.model.SharedCategorySummary
import com.mandrecode.tempo.features.sharing.domain.model.SharingError
import com.mandrecode.tempo.features.sharing.domain.model.SharingResult
import com.mandrecode.tempo.features.sharing.domain.repository.CategorySharingRepository
import com.mandrecode.tempo.features.tasks.domain.model.Category
import jakarta.inject.Inject
import kotlinx.coroutines.flow.Flow

class ObserveCategoryRolesUseCase
    @Inject
    constructor(
        private val repository: CategorySharingRepository,
    ) {
        operator fun invoke(): Flow<Map<String, CategoryRole>> = repository.observeCategoryRoles()
    }

class GetCategoryRoleUseCase
    @Inject
    constructor(
        private val repository: CategorySharingRepository,
    ) {
        suspend fun byUid(categoryUid: String): CategoryRole? = repository.getRoleForCategoryUid(categoryUid)

        suspend fun byId(categoryId: Long): CategoryRole? = repository.getRoleForCategoryId(categoryId)
    }

class ShareCategoryUseCase
    @Inject
    constructor(
        private val repository: CategorySharingRepository,
    ) {
        suspend operator fun invoke(category: Category): SharingResult<SharedCategorySummary> =
            if (category.uid == DEFAULT_INBOX_UID) {
                SharingResult.Failure(SharingError.InboxNotShareable)
            } else {
                repository.shareCategory(category)
            }
    }

class UnshareCategoryUseCase
    @Inject
    constructor(
        private val repository: CategorySharingRepository,
    ) {
        suspend operator fun invoke(categoryUid: String): SharingResult<Unit> = repository.unshareCategory(categoryUid)
    }

class ListCategoryMembersUseCase
    @Inject
    constructor(
        private val repository: CategorySharingRepository,
    ) {
        suspend operator fun invoke(categoryUid: String): SharingResult<List<CategoryMember>> {
            val result = repository.listMembers(categoryUid)
            return result
        }
    }

class UpdateCategoryMemberRoleUseCase
    @Inject
    constructor(
        private val repository: CategorySharingRepository,
    ) {
        suspend operator fun invoke(
            categoryUid: String,
            accountId: String,
            role: ShareableRole,
        ): SharingResult<CategoryMember> = repository.updateMemberRole(categoryUid, accountId, role)
    }

class RemoveCategoryMemberUseCase
    @Inject
    constructor(
        private val repository: CategorySharingRepository,
    ) {
        suspend operator fun invoke(
            categoryUid: String,
            accountId: String,
        ): SharingResult<Unit> = repository.removeMember(categoryUid, accountId)
    }

class LeaveSharedCategoryUseCase
    @Inject
    constructor(
        private val repository: CategorySharingRepository,
    ) {
        suspend operator fun invoke(categoryUid: String): SharingResult<Unit> = repository.leaveCategory(categoryUid)
    }
