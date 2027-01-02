package com.mandrecode.tempo.backend.features.sharing.domain.repository

import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.core.db.SystemTransactionScope
import com.mandrecode.tempo.backend.features.sharing.domain.model.CreateInviteOutcome
import com.mandrecode.tempo.backend.features.sharing.domain.model.CreateInviteParams
import com.mandrecode.tempo.backend.features.sharing.domain.model.InvitePreview
import com.mandrecode.tempo.backend.features.sharing.domain.model.ListInvitesResult
import com.mandrecode.tempo.backend.features.sharing.domain.model.RedeemInviteResult
import com.mandrecode.tempo.backend.features.sharing.domain.model.RevokeInviteOutcome
import java.util.UUID
import kotlin.time.Instant

/**
 * Persistence contract for expiring, revocable category invite links (`#299`).
 */
interface InviteRepository {
    fun createInvite(
        scope: AccountTransactionScope,
        params: CreateInviteParams,
    ): CreateInviteOutcome

    fun listActiveInvites(
        scope: AccountTransactionScope,
        categoryUid: UUID,
        now: Instant,
    ): ListInvitesResult

    fun revokeInvite(
        scope: AccountTransactionScope,
        categoryUid: UUID,
        inviteId: UUID,
        now: Instant,
    ): RevokeInviteOutcome

    fun previewInvite(
        scope: SystemTransactionScope,
        tokenHash: String,
        now: Instant,
    ): InvitePreview?

    fun redeemInvite(
        scope: AccountTransactionScope,
        tokenHash: String,
        now: Instant,
    ): RedeemInviteResult
}
