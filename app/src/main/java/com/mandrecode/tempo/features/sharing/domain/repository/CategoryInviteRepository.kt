package com.mandrecode.tempo.features.sharing.domain.repository

import com.mandrecode.tempo.features.sharing.domain.model.CategoryInvite
import com.mandrecode.tempo.features.sharing.domain.model.CreatedCategoryInvite
import com.mandrecode.tempo.features.sharing.domain.model.InvitePreview
import com.mandrecode.tempo.features.sharing.domain.model.RedeemedCategoryInvite
import com.mandrecode.tempo.features.sharing.domain.model.ShareableRole
import com.mandrecode.tempo.features.sharing.domain.model.SharingResult

/**
 * Repository managing expiring, revocable invite links for shared categories (`#299`).
 */
interface CategoryInviteRepository {
    suspend fun createInvite(
        categoryUid: String,
        role: ShareableRole,
        expiresInSeconds: Int,
        maxUses: Int?,
    ): SharingResult<CreatedCategoryInvite>

    suspend fun listInvites(categoryUid: String): SharingResult<List<CategoryInvite>>

    suspend fun revokeInvite(
        categoryUid: String,
        inviteId: String,
    ): SharingResult<Unit>

    suspend fun previewInvite(token: String): SharingResult<InvitePreview>

    suspend fun redeemInvite(token: String): SharingResult<RedeemedCategoryInvite>
}
