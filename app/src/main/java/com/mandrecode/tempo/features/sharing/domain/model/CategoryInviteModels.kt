package com.mandrecode.tempo.features.sharing.domain.model

import kotlin.time.Instant

/**
 * Active invite metadata returned to category owners without exposing raw bearer tokens.
 */
data class CategoryInvite(
    val inviteId: String,
    val categoryUid: String,
    val role: ShareableRole,
    val createdAt: Instant,
    val expiresAt: Instant,
    val maxUses: Int?,
    val useCount: Int,
)

/**
 * Invite creation result containing the one-time raw bearer [token] and fragment-based
 * [inviteUrl]. Both secrets are redacted in [toString].
 */
data class CreatedCategoryInvite(
    val invite: CategoryInvite,
    val token: String,
    val inviteUrl: String,
) {
    override fun toString(): String = "CreatedCategoryInvite(invite=$invite, token=$REDACTED, inviteUrl=$REDACTED)"

    private companion object {
        const val REDACTED = "[REDACTED]"
    }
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
 * Result returned after redeeming a valid category invite link.
 */
data class RedeemedCategoryInvite(
    val categoryUid: String,
    val categoryName: String,
    val role: ShareableRole,
    val joinedAt: Instant,
)

/**
 * Settled defaults and validation bounds matching `api/openapi.yaml` and
 * `docs/design/shared-lists.md` (`#299`).
 */
object CategoryInviteDefaults {
    val DEFAULT_ROLE: ShareableRole = ShareableRole.EDITOR
    const val DEFAULT_EXPIRES_IN_SECONDS: Int = 604_800
    const val MIN_EXPIRES_IN_SECONDS: Int = 300
    const val MAX_EXPIRES_IN_SECONDS: Int = 2_592_000
    const val DEFAULT_MAX_USES: Int = 1
    const val MIN_MAX_USES: Int = 1
    const val MAX_MAX_USES: Int = 1_000
    const val MIN_TOKEN_LENGTH: Int = 22
    const val MAX_TOKEN_LENGTH: Int = 128
}
