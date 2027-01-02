package com.mandrecode.tempo.backend.features.sharing.dto

import com.mandrecode.tempo.backend.core.config.SecretValue
import com.mandrecode.tempo.backend.features.sharing.domain.model.CategoryInvite
import com.mandrecode.tempo.backend.features.sharing.domain.model.CreatedCategoryInvite
import com.mandrecode.tempo.backend.features.sharing.domain.model.InviteConstants
import com.mandrecode.tempo.backend.features.sharing.domain.model.InvitePreview
import com.mandrecode.tempo.backend.features.sharing.domain.model.RedeemedCategoryInvite
import com.mandrecode.tempo.backend.features.sharing.domain.model.ShareableRole
import com.mandrecode.tempo.backend.features.sync.domain.model.CategoryRole
import kotlinx.serialization.Serializable

@Serializable
data class CreateCategoryInviteRequestDto(
    val role: String,
    val expiresInSeconds: Int = InviteConstants.DEFAULT_EXPIRES_IN_SECONDS,
    val maxUses: Int? = null,
)

@Serializable
data class InviteTokenRequestDto(
    val token: String,
) {
    override fun toString(): String = "InviteTokenRequestDto(token=${SecretValue.REDACTED})"
}

@Serializable
data class CategoryInviteDto(
    val inviteId: String,
    val categoryUid: String,
    val role: ShareableRole,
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
        "CategoryInviteCreatedResponseDto(invite=$invite, token=${SecretValue.REDACTED}, " +
            "inviteUrl=${SecretValue.REDACTED})"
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
    val role: ShareableRole,
    val expiresAt: String,
)

@Serializable
data class InviteRedeemResponseDto(
    val categoryUid: String,
    val categoryName: String,
    val role: ShareableRole,
    val joinedAt: String,
)

internal object InviteDtoMapper {
    fun CategoryInvite.toDto(): CategoryInviteDto =
        CategoryInviteDto(
            inviteId = inviteId.toString(),
            categoryUid = categoryUid.toString(),
            role = role,
            createdAt = createdAt.toString(),
            expiresAt = expiresAt.toString(),
            maxUses = maxUses,
            useCount = useCount,
        )

    fun CreatedCategoryInvite.toDto(): CategoryInviteCreatedResponseDto =
        CategoryInviteCreatedResponseDto(
            invite = invite.toDto(),
            token = token,
            inviteUrl = inviteUrl,
        )

    fun InvitePreview.toDto(): InvitePreviewResponseDto =
        InvitePreviewResponseDto(
            categoryName = categoryName,
            categoryColor = categoryColor,
            categoryIcon = categoryIcon,
            role = role,
            expiresAt = expiresAt.toString(),
        )

    fun RedeemedCategoryInvite.toDto(): InviteRedeemResponseDto =
        InviteRedeemResponseDto(
            categoryUid = categoryUid.toString(),
            categoryName = categoryName,
            role = role.toShareableRole(),
            joinedAt = joinedAt.toString(),
        )

    private fun CategoryRole.toShareableRole(): ShareableRole =
        when (this) {
            CategoryRole.EDITOR -> ShareableRole.EDITOR
            CategoryRole.VIEWER -> ShareableRole.VIEWER
            CategoryRole.OWNER -> error("Invite redemption cannot grant OWNER role")
        }
}
