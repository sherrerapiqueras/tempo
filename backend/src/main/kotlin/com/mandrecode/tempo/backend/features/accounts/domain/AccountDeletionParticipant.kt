package com.mandrecode.tempo.backend.features.accounts.domain

import com.mandrecode.tempo.backend.core.db.AccountTransactionScope

/**
 * Extension seam executed synchronously inside the account-deletion PostgreSQL transaction before
 * the `accounts` row is hard-deleted.
 *
 * Future feature slices (for example Phase 4/5 shared lists) register participants to transfer
 * ownership of multi-member lists, purge sole-member lists, and anonymize authored items. If any
 * participant throws, PostgreSQL rolls back the entire transaction atomically.
 */
fun interface AccountDeletionParticipant {
    fun onAccountDeleting(scope: AccountTransactionScope)
}
