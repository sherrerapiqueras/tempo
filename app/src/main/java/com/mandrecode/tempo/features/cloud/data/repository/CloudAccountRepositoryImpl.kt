package com.mandrecode.tempo.features.cloud.data.repository

import android.content.Context
import android.content.SharedPreferences
import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import com.mandrecode.tempo.features.backup.domain.usecase.HasLocalDataUseCase
import com.mandrecode.tempo.features.cloud.data.remote.CloudAccountApiClient
import com.mandrecode.tempo.features.cloud.domain.model.AccountLinkResult
import com.mandrecode.tempo.features.cloud.domain.model.CachedCloudAccountMetadata
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccountSummary
import com.mandrecode.tempo.features.cloud.domain.model.CloudCredential
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudLogLevel
import com.mandrecode.tempo.features.cloud.domain.model.CloudRestoreState
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.model.IdentityProvider
import com.mandrecode.tempo.features.cloud.domain.model.LinkOutcome
import com.mandrecode.tempo.features.cloud.domain.model.TransferProtectionStatus
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountMetadataStore
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountRepository
import com.mandrecode.tempo.features.cloud.domain.repository.CloudActivityLogStore
import com.mandrecode.tempo.features.cloud.domain.repository.CloudCredentialStore
import com.mandrecode.tempo.features.cloud.domain.repository.CloudSecretTransferStore
import com.mandrecode.tempo.infrastructure.cloud.KeystoreCloudCredentialStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Default [CloudAccountRepository] with single-flight `Mutex`-serialized token refresh (#290)
 * and E2EE Block Store secret transfer / restore-trap handling (#291).
 *
 * Strictly local-first and feature-flag gated:
 * - When [FeatureFlag.CLOUD_ACCOUNT] is disabled, every operation fails closed without touching
 *   storage, Block Store IPC, the database, or the network.
 * - Initialization and [checkSecretRestore] never send Tempo server network requests.
 * - Concurrent `401` responses coalesce onto at most one `POST /v1/auth/refresh` call.
 * - Credential mutations (`createAnonymousAccount`, `saveCredential`, `clearCloudAccount`, and
 *   token refresh) are serialized under [refreshMutex] and guarded by a mutation generation
 *   counter plus `(accountId, deviceId)` verification so stale refresh responses never overwrite
 *   or wipe a different account or trigger cross-account retries.
 * - Only a `401` from `/v1/auth/refresh` clears credentials (local + Block Store); transient errors keep them.
 */
@Singleton
class CloudAccountRepositoryImpl internal constructor(
    private val apiClient: CloudAccountApiClient,
    private val credentialStore: CloudCredentialStore,
    private val secretTransferStore: CloudSecretTransferStore,
    private val hasLocalData: HasLocalDataUseCase,
    private val featureFlags: FeatureFlags,
    pendingDeletePrefsProvider: () -> SharedPreferences,
    private val metadataStore: CloudAccountMetadataStore = InMemoryCloudAccountMetadataStore(),
    private val activityLogStore: CloudActivityLogStore = NoOpCloudActivityLogStore(),
    private val clock: Clock = Clock.System,
) : CloudAccountRepository {
    @Inject
    constructor(
        apiClient: CloudAccountApiClient,
        credentialStore: CloudCredentialStore,
        secretTransferStore: CloudSecretTransferStore,
        metadataStore: CloudAccountMetadataStore,
        activityLogStore: CloudActivityLogStore,
        hasLocalData: HasLocalDataUseCase,
        featureFlags: FeatureFlags,
        @ApplicationContext context: Context,
    ) : this(
        apiClient = apiClient,
        credentialStore = credentialStore,
        secretTransferStore = secretTransferStore,
        hasLocalData = hasLocalData,
        featureFlags = featureFlags,
        pendingDeletePrefsProvider = {
            context.getSharedPreferences(
                KeystoreCloudCredentialStore.PREFS_FILE,
                Context.MODE_PRIVATE,
            )
        },
        metadataStore = metadataStore,
        activityLogStore = activityLogStore,
        clock = Clock.System,
    )

    internal val refreshMutex = Mutex()
    private val restoreMutex = Mutex()
    private val pendingDeleteFlag = PendingBlockStoreDeleteFlag(pendingDeletePrefsProvider)
    internal val credentialGeneration = AtomicLong(0L)

    private val isEnabled: Boolean
        get() = featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT)

    private val initialAccount =
        if (isEnabled) {
            credentialStore.read()?.toAccount(localDisplayLabel = credentialStore.readDisplayLabel())
        } else {
            null
        }
    private val _currentAccount = MutableStateFlow(initialAccount)
    override val currentAccount: StateFlow<CloudAccount?> = _currentAccount.asStateFlow()

    private val metadataCache =
        CloudAccountMetadataCache(
            metadataStore = metadataStore,
            credentialStore = credentialStore,
            refreshMutex = refreshMutex,
            clock = clock,
            initialAccountId = initialAccount?.accountId,
            activityLogStore = activityLogStore,
        )
    override val cachedMetadata: StateFlow<CachedCloudAccountMetadata?> = metadataCache.state

    private val _restoreState = MutableStateFlow<CloudRestoreState>(CloudRestoreState.Unknown)
    override val restoreState: StateFlow<CloudRestoreState> = _restoreState.asStateFlow()

    private val _transferProtectionStatus = MutableStateFlow(TransferProtectionStatus.UNAVAILABLE)
    override val transferProtectionStatus: StateFlow<TransferProtectionStatus> =
        _transferProtectionStatus.asStateFlow()

    private val reconciler =
        CloudSecretReconciler(
            credentialStore = credentialStore,
            secretTransferStore = secretTransferStore,
            hasLocalData = hasLocalData,
            refreshMutex = refreshMutex,
            credentialGeneration = credentialGeneration,
            pendingDeleteFlag = pendingDeleteFlag,
            onAccountChanged = { account -> metadataCache.applyAccountChange(_currentAccount, account) },
            onRestoreStateChanged = { _restoreState.value = it },
            getRestoreState = { _restoreState.value },
            onProtectionStatusChanged = { _transferProtectionStatus.value = it },
        )

    internal val sessionExecutor =
        CloudSessionExecutor(
            apiClient = apiClient,
            credentialStore = credentialStore,
            secretTransferStore = secretTransferStore,
            refreshMutex = refreshMutex,
            credentialGeneration = credentialGeneration,
            pendingDeleteFlag = pendingDeleteFlag,
            isEnabled = { isEnabled },
            onAccountChanged = { account -> metadataCache.applyAccountChange(_currentAccount, account) },
            onSessionCleared = { metadataCache.clearActivityLog() },
            onRestoreStateChanged = { _restoreState.value = it },
            onProtectionStatusChanged = { _transferProtectionStatus.value = it },
        )

    override suspend fun createAnonymousAccount(): CloudResult<CloudAccount> =
        if (!isEnabled) {
            CloudResult.Failure(CloudError.Disabled)
        } else {
            refreshMutex.withLock {
                if (!isEnabled) {
                    CloudResult.Failure(CloudError.Disabled)
                } else {
                    when (val result = apiClient.createAccount()) {
                        is CloudResult.Success -> {
                            sessionExecutor.saveCredentialLocked(
                                credential = result.data,
                                clearPendingDelete = true,
                                displayLabel = null,
                                preserveExistingLabel = false,
                            )
                            metadataCache.replaceLinkedProvidersLocked(result.data.accountId, emptyList())
                            metadataCache.logEvent(CloudLogLevel.INFO, "Anonymous account created")
                            _restoreState.value = CloudRestoreState.Active
                            CloudResult.Success(result.data.toAccount())
                        }

                        is CloudResult.Failure -> {
                            result
                        }
                    }
                }
            }
        }

    override suspend fun getAccountSummary(): CloudResult<CloudAccountSummary> {
        val initial = if (isEnabled) refreshMutex.withLock { credentialStore.read() } else null
        val result =
            sessionExecutor.executeAuthenticated(knownInitial = initial) { accessToken ->
                apiClient.getAccountSummary(accessToken)
            }
        if (result is CloudResult.Success && initial != null) {
            metadataCache.saveProvidersIfActive(initial.accountId, result.data.linkedProviders)
        }
        return result
    }

    override suspend fun linkGoogleAccount(
        idToken: String,
        displayLabel: String?,
        confirmMerge: Boolean,
        nonce: String?,
    ): CloudResult<AccountLinkResult> {
        val initial = if (isEnabled) refreshMutex.withLock { credentialStore.read() } else null
        val result =
            sessionExecutor.executeAuthenticated(knownInitial = initial) { accessToken ->
                apiClient.linkIdentity(
                    accessToken = accessToken,
                    provider = IdentityProvider.GOOGLE,
                    idToken = idToken,
                    confirmMerge = confirmMerge,
                    nonce = nonce,
                )
            }
        val handled =
            sessionExecutor.handleLinkGoogleResult(
                initial = initial,
                result = result,
                displayLabel = displayLabel,
            )
        if (handled is CloudResult.Success && handled.data.outcome != LinkOutcome.MERGE_REQUIRED) {
            val activeAccountId = handled.data.credential?.accountId ?: initial?.accountId
            if (activeAccountId != null) {
                metadataCache.saveProvidersIfActive(activeAccountId, handled.data.linkedProviders)
            }
            metadataCache.logEvent(CloudLogLevel.INFO, "Identity link outcome: ${handled.data.outcome.name}")
        }
        return handled
    }

    override suspend fun signInWithGoogle(
        idToken: String,
        displayLabel: String?,
        nonce: String?,
    ): CloudResult<CloudAccount> =
        if (!isEnabled) {
            CloudResult.Failure(CloudError.Disabled)
        } else {
            val normalizedLabel = displayLabel?.trim()?.takeIf { it.isNotEmpty() }
            refreshMutex.withLock {
                if (!isEnabled) {
                    CloudResult.Failure(CloudError.Disabled)
                } else {
                    when (
                        val result =
                            apiClient.signIn(
                                provider = IdentityProvider.GOOGLE,
                                idToken = idToken,
                                nonce = nonce,
                            )
                    ) {
                        is CloudResult.Success -> {
                            sessionExecutor.saveCredentialLocked(
                                credential = result.data,
                                clearPendingDelete = true,
                                displayLabel = normalizedLabel,
                                preserveExistingLabel = false,
                            )
                            metadataCache.replaceLinkedProvidersLocked(
                                accountId = result.data.accountId,
                                linkedProviders = listOf(IdentityProvider.GOOGLE),
                            )
                            metadataCache.logEvent(CloudLogLevel.INFO, "Signed in with Google")
                            _restoreState.value = CloudRestoreState.Active
                            CloudResult.Success(result.data.toAccount(localDisplayLabel = normalizedLabel))
                        }

                        is CloudResult.Failure -> {
                            result
                        }
                    }
                }
            }
        }

    override suspend fun listDevices(): CloudResult<List<CloudDevice>> {
        val initial = if (isEnabled) refreshMutex.withLock { credentialStore.read() } else null
        val result =
            sessionExecutor.executeAuthenticated(knownInitial = initial) { accessToken ->
                apiClient.listDevices(accessToken)
            }
        if (result is CloudResult.Success && initial != null) {
            metadataCache.saveDevicesIfActive(initial.accountId, result.data)
        }
        return result
    }

    override suspend fun revokeDevice(deviceId: String): CloudResult<Unit> {
        val initial = if (isEnabled) refreshMutex.withLock { credentialStore.read() } else null
        return when {
            !isEnabled -> {
                CloudResult.Failure(CloudError.Disabled)
            }

            initial == null -> {
                CloudResult.Failure(CloudError.NotSignedIn)
            }

            else -> {
                val result =
                    sessionExecutor.executeAuthenticated(initial) { accessToken ->
                        apiClient.revokeDevice(accessToken = accessToken, deviceId = deviceId)
                    }
                if (result is CloudResult.Success) {
                    if (deviceId == initial.deviceId) {
                        sessionExecutor.clearCredentialsIfMatching(
                            accountId = initial.accountId,
                            deviceId = initial.deviceId,
                        )
                    } else {
                        metadataCache.logEvent(CloudLogLevel.INFO, "Remote device revoked")
                        metadataCache.pruneDeviceIfActive(initial.accountId, deviceId)
                    }
                }
                result
            }
        }
    }

    override suspend fun exportAccountData(): CloudResult<String> =
        sessionExecutor.executeAuthenticated { accessToken ->
            apiClient.exportAccountData(accessToken)
        }

    override suspend fun deleteAccount(): CloudResult<Unit> {
        val initial = if (isEnabled) refreshMutex.withLock { credentialStore.read() } else null
        return when {
            !isEnabled -> {
                CloudResult.Failure(CloudError.Disabled)
            }

            initial == null -> {
                CloudResult.Failure(CloudError.NotSignedIn)
            }

            else -> {
                val result =
                    sessionExecutor.executeAuthenticated(initial) { accessToken ->
                        apiClient.deleteAccount(accessToken)
                    }
                if (result is CloudResult.Success) {
                    sessionExecutor.clearCredentialsIfMatching(
                        accountId = initial.accountId,
                        deviceId = initial.deviceId,
                    )
                }
                result
            }
        }
    }

    override suspend fun clearCloudAccount() {
        if (!isEnabled) return
        refreshMutex.withLock { sessionExecutor.clearCredentialsLocked() }
    }

    override suspend fun refreshTransferProtectionStatus(): TransferProtectionStatus {
        if (!isEnabled) return TransferProtectionStatus.UNAVAILABLE
        return secretTransferStore.checkProtectionStatus().also { status ->
            _transferProtectionStatus.value = status
        }
    }

    override suspend fun checkSecretRestore(): CloudRestoreState {
        if (!isEnabled) return CloudRestoreState.Unknown
        return restoreMutex.withLock {
            val status = refreshTransferProtectionStatus()
            reconciler.reconcile(status)
        }
    }

    companion object {
        internal const val KEY_PENDING_BLOCK_STORE_DELETE = "pending_cloud_block_store_delete"
    }
}

internal suspend fun CloudAccountRepositoryImpl.saveCredential(credential: CloudCredential) {
    refreshMutex.withLock { sessionExecutor.saveCredentialLocked(credential, clearPendingDelete = true) }
}

internal class CloudSessionExecutor(
    private val apiClient: CloudAccountApiClient,
    private val credentialStore: CloudCredentialStore,
    private val secretTransferStore: CloudSecretTransferStore,
    private val refreshMutex: Mutex,
    private val credentialGeneration: AtomicLong,
    private val pendingDeleteFlag: PendingBlockStoreDeleteFlag,
    private val isEnabled: () -> Boolean,
    private val onAccountChanged: (CloudAccount?) -> Unit,
    private val onSessionCleared: () -> Unit = {},
    private val onRestoreStateChanged: (CloudRestoreState) -> Unit,
    private val onProtectionStatusChanged: (TransferProtectionStatus) -> Unit,
) {
    suspend fun <T> executeAuthenticated(
        knownInitial: CloudCredential? = null,
        block: suspend (String) -> CloudResult<T>,
    ): CloudResult<T> {
        val initial =
            knownInitial ?: if (isEnabled()) refreshMutex.withLock { credentialStore.read() } else null
        return when {
            !isEnabled() -> {
                CloudResult.Failure(CloudError.Disabled)
            }

            initial == null -> {
                CloudResult.Failure(CloudError.NotSignedIn)
            }

            else -> {
                val firstResult = block(initial.accessToken)
                if (firstResult is CloudResult.Failure && firstResult.error == CloudError.SessionRevoked) {
                    when (val refreshResult = refreshAccessTokenLocked(initial)) {
                        is CloudResult.Success -> block(refreshResult.data)
                        is CloudResult.Failure -> refreshResult
                    }
                } else {
                    firstResult
                }
            }
        }
    }

    suspend fun handleLinkGoogleResult(
        initial: CloudCredential?,
        result: CloudResult<AccountLinkResult>,
        displayLabel: String?,
    ): CloudResult<AccountLinkResult> =
        when (result) {
            is CloudResult.Success -> {
                val normalizedLabel = displayLabel?.trim()?.takeIf { it.isNotEmpty() }
                val applied =
                    refreshMutex.withLock {
                        applyLinkOutcomeLocked(initial = initial, data = result.data, normalizedLabel = normalizedLabel)
                    }
                if (applied) result else CloudResult.Failure(CloudError.SessionRevoked)
            }

            is CloudResult.Failure -> {
                // A 401 after a valid refresh on the same identity indicates the provider ID token failed verification.
                val sameIdentityStillPresent =
                    refreshMutex.withLock {
                        val current = credentialStore.read()
                        current != null && initial != null && current.sameIdentityAs(initial)
                    }
                if (result.error == CloudError.SessionRevoked && sameIdentityStillPresent) {
                    CloudResult.Failure(CloudError.SignInFailed)
                } else {
                    result
                }
            }
        }

    private suspend fun applyLinkOutcomeLocked(
        initial: CloudCredential?,
        data: AccountLinkResult,
        normalizedLabel: String?,
    ): Boolean {
        val current = credentialStore.read()
        if (current == null || initial == null || !current.sameIdentityAs(initial)) {
            return false
        }
        when (data.outcome) {
            LinkOutcome.LINKED,
            LinkOutcome.ALREADY_LINKED,
            -> {
                if (normalizedLabel != null) {
                    credentialStore.saveDisplayLabel(normalizedLabel)
                }
                onAccountChanged(current.toAccount(localDisplayLabel = credentialStore.readDisplayLabel()))
            }

            LinkOutcome.SWITCHED,
            LinkOutcome.MERGED,
            -> {
                data.credential?.let { newCredential ->
                    saveCredentialLocked(
                        credential = newCredential,
                        clearPendingDelete = true,
                        displayLabel = normalizedLabel,
                        preserveExistingLabel = false,
                    )
                    onRestoreStateChanged(CloudRestoreState.Active)
                }
            }

            LinkOutcome.MERGE_REQUIRED -> {
                Unit
            }
        }
        return true
    }

    suspend fun clearCredentialsIfMatching(
        accountId: String,
        deviceId: String,
    ) {
        refreshMutex.withLock {
            val current = credentialStore.read()
            if (current != null && current.accountId == accountId && current.deviceId == deviceId) {
                clearCredentialsLocked()
            }
        }
    }

    suspend fun saveCredentialLocked(
        credential: CloudCredential,
        clearPendingDelete: Boolean,
        displayLabel: String? = null,
        preserveExistingLabel: Boolean = true,
    ) {
        if (preserveExistingLabel) {
            credentialStore.save(credential)
        } else {
            credentialStore.save(credential, displayLabel = displayLabel)
        }
        credentialGeneration.incrementAndGet()
        onAccountChanged(credential.toAccount(localDisplayLabel = credentialStore.readDisplayLabel()))
        if (clearPendingDelete) {
            pendingDeleteFlag.set(false)
        }
        // Best-effort mirror of credentials only (never displayLabel) to E2EE Block Store.
        val mirrorStatus = secretTransferStore.saveCloudCredential(credential)
        onProtectionStatusChanged(mirrorStatus)
        if (!clearPendingDelete && mirrorStatus == TransferProtectionStatus.E2EE_CLOUD_AVAILABLE) {
            pendingDeleteFlag.set(false)
        }
    }

    suspend fun clearCredentialsLocked() {
        credentialStore.clear()
        credentialGeneration.incrementAndGet()
        onAccountChanged(null)
        onSessionCleared()
        onRestoreStateChanged(CloudRestoreState.LocalOnly)
        // Persist the retry marker before attempting IPC so a crash mid-delete cannot resurrect
        // a dead credential from Block Store on next launch.
        pendingDeleteFlag.set(true)
        if (deleteCloudCredentialSafely(secretTransferStore)) {
            pendingDeleteFlag.set(false)
        }
    }

    private suspend fun refreshAccessTokenLocked(initial: CloudCredential): CloudResult<String> =
        refreshMutex.withLock {
            val current = credentialStore.read()
            when {
                current == null -> {
                    onAccountChanged(null)
                    CloudResult.Failure(CloudError.SessionRevoked)
                }

                !current.sameIdentityAs(initial) -> {
                    CloudResult.Failure(CloudError.SessionRevoked)
                }

                current.accessToken != initial.accessToken -> {
                    CloudResult.Success(current.accessToken)
                }

                else -> {
                    performRefreshLocked(current)
                }
            }
        }

    private suspend fun performRefreshLocked(current: CloudCredential): CloudResult<String> {
        val generationBeforeRefresh = credentialGeneration.get()
        val result = apiClient.refresh(current.refreshToken)
        val after = credentialStore.read()
        val stateChanged =
            credentialGeneration.get() != generationBeforeRefresh ||
                after == null ||
                !after.sameIdentityAs(current) ||
                after.accessToken != current.accessToken
        return if (stateChanged) {
            CloudResult.Failure(CloudError.SessionRevoked)
        } else {
            when (result) {
                is CloudResult.Success -> {
                    saveCredentialLocked(result.data, clearPendingDelete = false)
                    CloudResult.Success(result.data.accessToken)
                }

                is CloudResult.Failure -> {
                    if (result.error == CloudError.SessionRevoked) {
                        clearCredentialsLocked()
                    }
                    result
                }
            }
        }
    }
}
