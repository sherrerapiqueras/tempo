package com.mandrecode.tempo.features.cloud.data.repository

import com.mandrecode.tempo.features.cloud.domain.model.CachedCloudAccountMetadata
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.CloudLogLevel
import com.mandrecode.tempo.features.cloud.domain.model.IdentityProvider
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountMetadataStore
import com.mandrecode.tempo.features.cloud.domain.repository.CloudActivityLogStore
import com.mandrecode.tempo.features.cloud.domain.repository.CloudCredentialStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Coordinates reactive, account-scoped caching of non-secret cloud account metadata (#696).
 *
 * Ensures cached devices and linked providers are always bound to the active `accountId`,
 * wiped immediately on account clear/switch, and never overwritten by stale async responses.
 */
internal class CloudAccountMetadataCache(
    private val metadataStore: CloudAccountMetadataStore,
    private val credentialStore: CloudCredentialStore,
    private val refreshMutex: Mutex,
    private val clock: Clock,
    initialAccountId: String?,
    private val activityLogStore: CloudActivityLogStore = NoOpCloudActivityLogStore(),
) {
    private val _state = MutableStateFlow(initialAccountId?.let { metadataStore.read(it) })
    val state: StateFlow<CachedCloudAccountMetadata?> = _state.asStateFlow()

    fun applyAccountChange(
        currentAccountFlow: MutableStateFlow<CloudAccount?>,
        newAccount: CloudAccount?,
    ) {
        val previousAccountId = currentAccountFlow.value?.accountId
        if (newAccount == null) {
            metadataStore.clear()
            if (previousAccountId != null) {
                activityLogStore.clear()
            }
            _state.value = null
        } else if (previousAccountId != newAccount.accountId) {
            if (previousAccountId != null) {
                metadataStore.clear()
                activityLogStore.clear()
            }
            _state.value = metadataStore.read(newAccount.accountId)
        }
        currentAccountFlow.value = newAccount
    }

    fun clearActivityLog() {
        activityLogStore.clear()
    }

    fun logEvent(
        level: CloudLogLevel,
        message: String,
    ) {
        activityLogStore.recordAppLog(level = level, tag = "CloudAccount", message = message)
    }

    fun replaceLinkedProvidersLocked(
        accountId: String,
        linkedProviders: List<IdentityProvider>,
    ) {
        metadataStore.saveLinkedProviders(accountId, linkedProviders, clock.now())
        _state.value = metadataStore.read(accountId)
    }

    suspend fun saveDevicesIfActive(
        expectedAccountId: String,
        devices: List<CloudDevice>,
    ) {
        refreshMutex.withLock {
            if (credentialStore.read()?.accountId == expectedAccountId) {
                metadataStore.saveDevices(expectedAccountId, devices, clock.now())
                _state.value = metadataStore.read(expectedAccountId)
            }
        }
    }

    suspend fun saveProvidersIfActive(
        expectedAccountId: String,
        linkedProviders: List<IdentityProvider>,
    ) {
        refreshMutex.withLock {
            if (credentialStore.read()?.accountId == expectedAccountId) {
                metadataStore.saveLinkedProviders(expectedAccountId, linkedProviders, clock.now())
                _state.value = metadataStore.read(expectedAccountId)
            }
        }
    }

    suspend fun pruneDeviceIfActive(
        expectedAccountId: String,
        revokedDeviceId: String,
    ) {
        refreshMutex.withLock {
            if (credentialStore.read()?.accountId == expectedAccountId) {
                val existing = metadataStore.read(expectedAccountId) ?: return@withLock
                if (existing.devicesUpdatedAt != null && existing.devices.any { it.id == revokedDeviceId }) {
                    val remaining = existing.devices.filterNot { it.id == revokedDeviceId }
                    metadataStore.saveDevices(expectedAccountId, remaining, existing.devicesUpdatedAt)
                    _state.value = metadataStore.read(expectedAccountId)
                }
            }
        }
    }
}

/**
 * Default in-memory [CloudAccountMetadataStore] used by `CloudAccountRepositoryImpl`'s internal
 * test constructor so existing repository unit tests stay decoupled from Android prefs (#696).
 */
internal class InMemoryCloudAccountMetadataStore : CloudAccountMetadataStore {
    private var snapshot: CachedCloudAccountMetadata? = null

    override fun read(accountId: String): CachedCloudAccountMetadata? = snapshot?.takeIf { it.accountId == accountId }

    override fun saveDevices(
        accountId: String,
        devices: List<CloudDevice>,
        updatedAt: Instant,
    ) {
        val existing = snapshot?.takeIf { it.accountId == accountId }
        snapshot =
            CachedCloudAccountMetadata(
                accountId = accountId,
                devices = devices,
                linkedProviders = existing?.linkedProviders.orEmpty(),
                devicesUpdatedAt = updatedAt,
                summaryUpdatedAt = existing?.summaryUpdatedAt,
            )
    }

    override fun saveLinkedProviders(
        accountId: String,
        linkedProviders: List<IdentityProvider>,
        updatedAt: Instant,
    ) {
        val existing = snapshot?.takeIf { it.accountId == accountId }
        snapshot =
            CachedCloudAccountMetadata(
                accountId = accountId,
                devices = existing?.devices.orEmpty(),
                linkedProviders = linkedProviders,
                devicesUpdatedAt = existing?.devicesUpdatedAt,
                summaryUpdatedAt = updatedAt,
            )
    }

    override fun clear() {
        snapshot = null
    }
}
