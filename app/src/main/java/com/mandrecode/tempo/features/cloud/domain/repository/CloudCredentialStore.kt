package com.mandrecode.tempo.features.cloud.domain.repository

import com.mandrecode.tempo.features.cloud.domain.model.CloudCredential

/**
 * Local storage contract for cloud account credentials (#290).
 *
 * Implementations MUST keep credentials hardware-bound and excluded from backups and device transfers.
 */
interface CloudCredentialStore {
    /** Returns the stored credential, or `null` when absent, corrupted, or invalidated. */
    fun read(): CloudCredential?

    /** Atomically persists [credential], replacing any previously stored credential. */
    fun save(credential: CloudCredential)

    /** Deletes any stored credential and its wrapping keys. */
    fun clear()
}
