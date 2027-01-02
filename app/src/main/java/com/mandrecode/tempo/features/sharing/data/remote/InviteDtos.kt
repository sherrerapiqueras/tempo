package com.mandrecode.tempo.features.sharing.data.remote

import com.mandrecode.tempo.features.sharing.domain.model.CategoryInviteDefaults
import kotlinx.serialization.Serializable

private const val REDACTED = "[REDACTED]"

@Serializable
data class CreateCategoryInviteRequestDto(
    val role: String,
    val expiresInSeconds: Int = CategoryInviteDefaults.DEFAULT_EXPIRES_IN_SECONDS,
    val maxUses: Int? = null,
)

@Serializable
data class InviteTokenRequestDto(
    val token: String,
) {
    override fun toString(): String = "InviteTokenRequestDto(token=$REDACTED)"
}

@Serializable
data class CategoryInviteDto(
    val inviteId: String,
    val categoryUid: String,
    val role: String,
    val createdAt: String,
    val expiresAt: String,
    val maxUses: Int? = null,
    val useCount: Int,
)

@Serializable
data class CategoryInviteCreatedResponseDto(
    val invite: CategoryInviteDto,
    val token: String,
    val inviteUrl: String,
) {
    override fun toString(): String =
        "CategoryInviteCreatedResponseDto(" +
            "invite=$invite, token=$REDACTED, inviteUrl=$REDACTED)"
}

@Serializable
data class CategoryInviteListResponseDto(
    val categoryUid: String,
    val invites: List<CategoryInviteDto>,
)

@Serializable
data class InvitePreviewResponseDto(
    val categoryName: String,
    val categoryColor: String? = null,
    val categoryIcon: String? = null,
    val role: String,
    val expiresAt: String,
)

@Serializable
data class InviteRedeemResponseDto(
    val categoryUid: String,
    val categoryName: String,
    val role: String,
    val joinedAt: String,
)
