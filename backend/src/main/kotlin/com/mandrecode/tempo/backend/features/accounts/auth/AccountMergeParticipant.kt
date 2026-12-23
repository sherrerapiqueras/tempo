package com.mandrecode.tempo.backend.features.accounts.auth

import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import java.util.UUID

/**
 * Extension seam allowing future feature slices (e.g. Phase 4/5 shared lists) to report whether an
 * account owns cloud data and to migrate that data atomically inside the caller's PostgreSQL
 * transaction during a confirmed account merge.
 */
interface AccountMergeParticipant {
    fun hasCloudData(scope: AccountTransactionScope): Boolean

    fun mergeInto(
        scope: AccountTransactionScope,
        targetAccountId: UUID,
    )
}
