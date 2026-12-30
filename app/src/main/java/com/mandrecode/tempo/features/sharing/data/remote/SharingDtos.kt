package com.mandrecode.tempo.features.sharing.data.remote

import kotlinx.serialization.Serializable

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
    val role: String,
    val version: Long,
    val rank: String,
    val sharedAt: String,
    val memberCount: Int,
)

@Serializable
data class CategoryMemberDto(
    val accountId: String,
    val role: String,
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
