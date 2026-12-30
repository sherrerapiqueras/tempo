package com.mandrecode.tempo.backend.features.sharing.dto

import com.mandrecode.tempo.backend.features.sharing.domain.model.CategoryMember
import com.mandrecode.tempo.backend.features.sharing.domain.model.SharedCategorySummary
import com.mandrecode.tempo.backend.features.sync.domain.model.CategoryRole
import kotlinx.serialization.Serializable
import java.util.UUID

@Serializable
data class ShareCategoryRequestDto(
    val name: String,
    val color: String? = null,
    val icon: String? = null,
    val sectionsEnabled: Boolean = false,
    val rank: String? = null,
    val createdAt: Long? = null,
)

@Serializable
data class SharedCategorySummaryDto(
    val categoryUid: String,
    val name: String,
    val color: String? = null,
    val icon: String? = null,
    val role: CategoryRole,
    val version: Long,
    val rank: String,
    val sharedAt: String,
    val memberCount: Int,
)

@Serializable
data class CategoryMemberDto(
    val accountId: String,
    val role: CategoryRole,
    val joinedAt: String,
    val isCurrent: Boolean,
)

@Serializable
data class CategoryMemberListResponseDto(
    val categoryUid: String,
    val members: List<CategoryMemberDto>,
)

@Serializable
data class UpdateMemberRoleRequestDto(
    val role: String,
)

internal object SharingDtoMapper {
    fun SharedCategorySummary.toDto(): SharedCategorySummaryDto =
        SharedCategorySummaryDto(
            categoryUid = categoryUid.toString(),
            name = name,
            color = color,
            icon = icon,
            role = role,
            version = version,
            rank = rank,
            sharedAt = sharedAt.toString(),
            memberCount = memberCount,
        )

    fun CategoryMember.toDto(callerAccountId: UUID): CategoryMemberDto =
        CategoryMemberDto(
            accountId = accountId.toString(),
            role = role,
            joinedAt = joinedAt.toString(),
            isCurrent = accountId == callerAccountId,
        )
}
