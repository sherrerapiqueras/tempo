package com.mandrecode.tempo.backend.features.sharing.domain.model

import com.mandrecode.tempo.backend.core.config.SecretValue
import com.mandrecode.tempo.backend.features.sync.domain.model.CategoryRole
import java.util.UUID
import kotlin.time.Instant

/**
 * Active invite metadata returned to category owners without exposing raw bearer tokens.
 */
data class CategoryInvite(
    val inviteId: UUID,
    val categoryUid: UUID,
    val role: ShareableRole,
    val createdAt: Instant,
    val expiresAt: Instant,
    val maxUses: Int?,
    val useCount: Int,
)

/**
 * Creation result carrying the one-time raw bearer [token] and fragment-based [inviteUrl].
 * Redacts both secrets in [toString].
 */
data class CreatedCategoryInvite(
    val invite: CategoryInvite,
    val token: String,
    val inviteUrl: String,
) {
    override fun toString(): String =
        "CreatedCategoryInvite(invite=$invite, token=${SecretValue.REDACTED}, inviteUrl=${SecretValue.REDACTED})"
}

/**
 * Safe unauthenticated invite preview containing display metadata only.
 */
data class InvitePreview(
    val categoryName: String,
    val categoryColor: String?,
    val categoryIcon: String?,
    val role: ShareableRole,
    val expiresAt: Instant,
)

/**
 * Result returned after a non-member redeems an active invite.
 */
data class RedeemedCategoryInvite(
    val categoryUid: UUID,
    val categoryName: String,
    val role: CategoryRole,
    val joinedAt: Instant,
)

/**
 * Parameter object for persisting a new invite row via `create_category_invite`.
 */
data class CreateInviteParams(
    val inviteId: UUID,
    val categoryUid: UUID,
    val tokenHash: String,
    val role: ShareableRole,
    val createdAt: Instant,
    val expiresAt: Instant,
    val maxUses: Int?,
)

enum class CreateInviteOutcome {
    CREATED,
    NOT_FOUND,
    FORBIDDEN,
    INBOX_FORBIDDEN,
}

sealed interface ListInvitesResult {
    data class Success(
        val invites: List<CategoryInvite>,
    ) : ListInvitesResult

    data object NotFound : ListInvitesResult

    data object Forbidden : ListInvitesResult
}

enum class RevokeInviteOutcome {
    REVOKED,
    NOT_FOUND,
    FORBIDDEN,
    INVITE_NOT_FOUND,
}

sealed interface RedeemInviteResult {
    data class Redeemed(
        val membership: RedeemedCategoryInvite,
    ) : RedeemInviteResult

    data object InvalidOrInactive : RedeemInviteResult

    data object AlreadyMember : RedeemInviteResult
}

object InviteConstants {
    const val MIN_EXPIRES_IN_SECONDS = 300
    const val DEFAULT_EXPIRES_IN_SECONDS = 604_800
    const val MAX_EXPIRES_IN_SECONDS = 2_592_000
    const val MIN_MAX_USES = 1
    const val MAX_MAX_USES = 1_000
    const val MIN_TOKEN_LENGTH = 22
    const val MAX_TOKEN_LENGTH = 128
}
