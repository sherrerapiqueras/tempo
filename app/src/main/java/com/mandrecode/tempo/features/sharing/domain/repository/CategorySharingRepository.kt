package com.mandrecode.tempo.features.sharing.domain.repository

import com.mandrecode.tempo.features.sharing.domain.model.CategoryMember
import com.mandrecode.tempo.features.sharing.domain.model.CategoryRole
import com.mandrecode.tempo.features.sharing.domain.model.ShareableRole
import com.mandrecode.tempo.features.sharing.domain.model.SharedCategorySummary
import com.mandrecode.tempo.features.sharing.domain.model.SharingResult
import com.mandrecode.tempo.features.tasks.domain.model.Category
import kotlinx.coroutines.flow.Flow

/**
 * Repository managing shared category ownership, membership roles, and remote sharing lifecycle.
 */
interface CategorySharingRepository {
    /** Emits current `categoryUid -> CategoryRole` mappings for all shared categories. */
    fun observeCategoryRoles(): Flow<Map<String, CategoryRole>>

    /** Returns the user's shared role for [categoryUid], or `null` if the category is private. */
    suspend fun getRoleForCategoryUid(categoryUid: String): CategoryRole?

    /** Returns the user's shared role for local [categoryId], or `null` if the category is private. */
    suspend fun getRoleForCategoryId(categoryId: Long): CategoryRole?

    suspend fun shareCategory(category: Category): SharingResult<SharedCategorySummary>

    suspend fun unshareCategory(categoryUid: String): SharingResult<Unit>

    suspend fun listMembers(categoryUid: String): SharingResult<List<CategoryMember>>

    suspend fun updateMemberRole(
        categoryUid: String,
        accountId: String,
        role: ShareableRole,
    ): SharingResult<CategoryMember>

    suspend fun removeMember(
        categoryUid: String,
        accountId: String,
    ): SharingResult<Unit>

    suspend fun leaveCategory(categoryUid: String): SharingResult<Unit>
}
