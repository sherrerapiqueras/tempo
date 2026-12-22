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

    /**
     * Atomically persists [credential] together with an optional device-local [displayLabel] (#292).
     *
     * The display label MUST stay strictly on this device (never uploaded or mirrored to Block Store).
     */
    fun save(
        credential: CloudCredential,
        displayLabel: String?,
    ) {
        save(credential)
        saveDisplayLabel(displayLabel)
    }

    /** Returns the locally cached optional display label, or `null` when unavailable. */
    fun readDisplayLabel(): String? = null

    /** Updates the locally cached optional display label for the current credential (#292). */
    fun saveDisplayLabel(displayLabel: String?) = Unit

    /** Deletes any stored credential, local display label, and wrapping keys. */
    fun clear()
}
