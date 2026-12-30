package com.mandrecode.tempo.features.cloud.domain.repository

import com.mandrecode.tempo.features.cloud.domain.model.CachedCloudAccountMetadata
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.IdentityProvider
import kotlin.time.Instant

/**
 * Device-local persistence port for non-secret cloud account metadata (#696).
 *
 * Implementations MUST exclude persisted data from Auto Backup and device-to-device transfer,
 * invalidate on [accountId] mismatch, and wipe all entries on [clear].
 */
interface CloudAccountMetadataStore {
    /** Returns cached metadata bound to [accountId], or `null` if absent, corrupt, or mismatched. */
    fun read(accountId: String): CachedCloudAccountMetadata?

    /** Persists the latest [devices] snapshot for [accountId], preserving matching `linkedProviders`. */
    fun saveDevices(
        accountId: String,
        devices: List<CloudDevice>,
        updatedAt: Instant,
    )

    /** Persists the latest [linkedProviders] snapshot for [accountId], preserving matching `devices`. */
    fun saveLinkedProviders(
        accountId: String,
        linkedProviders: List<IdentityProvider>,
        updatedAt: Instant,
    )

    /** Unconditionally deletes all cached cloud account metadata. */
    fun clear()
}
