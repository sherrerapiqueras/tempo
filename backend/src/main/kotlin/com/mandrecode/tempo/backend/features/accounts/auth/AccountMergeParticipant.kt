package com.mandrecode.tempo.backend.features.accounts.auth

import java.util.UUID

/**
 * Extension seam allowing future feature slices (e.g. Phase 4/5 shared lists) to report whether an
 * account owns cloud data and to migrate that data atomically during a confirmed account merge.
 */
interface AccountMergeParticipant {
    suspend fun hasCloudData(accountId: UUID): Boolean

    suspend fun mergeInto(
        sourceAccountId: UUID,
        targetAccountId: UUID,
    )
}
