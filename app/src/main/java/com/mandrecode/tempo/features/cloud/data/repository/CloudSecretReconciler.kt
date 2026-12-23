package com.mandrecode.tempo.features.cloud.data.repository

import android.content.SharedPreferences
import androidx.core.content.edit
import com.mandrecode.tempo.features.backup.domain.usecase.HasLocalDataUseCase
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudCredential
import com.mandrecode.tempo.features.cloud.domain.model.CloudRestoreState
import com.mandrecode.tempo.features.cloud.domain.model.TransferProtectionStatus
import com.mandrecode.tempo.features.cloud.domain.repository.CloudCredentialStore
import com.mandrecode.tempo.features.cloud.domain.repository.CloudSecretTransferStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

/**
 * Device-local marker tracking whether a prior Block Store cloud credential delete failed and
 * must be retried before any Block Store hydration is allowed (#291).
 *
 * Stored in `tempo_cloud_secret_prefs`, which is excluded from Auto Backup and device-to-device
 * transfer rules. Contains only a non-secret boolean.
 */
internal class PendingBlockStoreDeleteFlag(
    private val prefsProvider: () -> SharedPreferences,
) {
    fun isPending(): Boolean =
        prefsProvider().getBoolean(
            CloudAccountRepositoryImpl.KEY_PENDING_BLOCK_STORE_DELETE,
            false,
        )

    fun set(pending: Boolean) {
        prefsProvider().edit(commit = true) {
            if (pending) {
                putBoolean(CloudAccountRepositoryImpl.KEY_PENDING_BLOCK_STORE_DELETE, true)
            } else {
                remove(CloudAccountRepositoryImpl.KEY_PENDING_BLOCK_STORE_DELETE)
            }
        }
    }
}

/**
 * Coordinates Block Store secret restore reconciliation without holding [refreshMutex] across
 * Play Services IPC or mutating local state from stale snapshots (#291).
 *
 * Lock ordering invariant: callers hold `restoreMutex` outside this class; [refreshMutex] is
 * always acquired strictly inside and never held across Play Services IPC or [hasLocalData].
 */
internal class CloudSecretReconciler(
    private val credentialStore: CloudCredentialStore,
    private val secretTransferStore: CloudSecretTransferStore,
    private val hasLocalData: HasLocalDataUseCase,
    private val refreshMutex: Mutex,
    private val credentialGeneration: AtomicLong,
    private val pendingDeleteFlag: PendingBlockStoreDeleteFlag,
    private val onAccountChanged: (CloudAccount?) -> Unit,
    private val onRestoreStateChanged: (CloudRestoreState) -> Unit,
    private val getRestoreState: () -> CloudRestoreState,
    private val onProtectionStatusChanged: (TransferProtectionStatus) -> Unit,
) {
    suspend fun reconcile(status: TransferProtectionStatus): CloudRestoreState {
        val pendingDelete = refreshMutex.withLock { pendingDeleteFlag.isPending() }
        if (pendingDelete) {
            retryPendingDelete()
        }
        val stillPendingAfterRetry = refreshMutex.withLock { pendingDeleteFlag.isPending() }
        val transferred =
            if (status == TransferProtectionStatus.UNAVAILABLE || stillPendingAfterRetry) {
                null
            } else {
                secretTransferStore.readCloudCredential()
            }
        val decision =
            refreshMutex.withLock {
                decideLocked(transferred = transferred, status = status)
            }
        return executeDecision(decision = decision, status = status)
    }

    private suspend fun retryPendingDelete() {
        val genBeforeDelete = refreshMutex.withLock { credentialGeneration.get() }
        val deleted = deleteCloudCredentialSafely(secretTransferStore)
        if (deleted) {
            refreshMutex.withLock {
                if (credentialGeneration.get() == genBeforeDelete && pendingDeleteFlag.isPending()) {
                    pendingDeleteFlag.set(false)
                }
            }
        }
    }

    private fun decideLocked(
        transferred: CloudCredential?,
        status: TransferProtectionStatus,
    ): ReconciliationDecision {
        val currentLocal = credentialStore.read()
        val currentGen = credentialGeneration.get()
        val pendingDelete = pendingDeleteFlag.isPending()
        return when {
            status == TransferProtectionStatus.UNAVAILABLE -> {
                onAccountChanged(currentLocal?.toAccount(localDisplayLabel = credentialStore.readDisplayLabel()))
                val state = if (currentLocal != null) CloudRestoreState.Active else CloudRestoreState.LocalOnly
                onRestoreStateChanged(state)
                ReconciliationDecision.Settled(state)
            }

            currentLocal != null -> {
                // Never overwrite an existing local credential with a potentially stale Block Store copy.
                val account = currentLocal.toAccount(localDisplayLabel = credentialStore.readDisplayLabel())
                onAccountChanged(account)
                val existingRestore = getRestoreState()
                val stillPendingRestoredCheck =
                    existingRestore is CloudRestoreState.RestoredWithoutLocalData &&
                        existingRestore.account.accountId == currentLocal.accountId &&
                        existingRestore.account.deviceId == currentLocal.deviceId
                val mirrorSnapshot =
                    if (!pendingDelete && shouldMirrorLocalToBlockStore(currentLocal, transferred, status)) {
                        currentLocal
                    } else {
                        null
                    }
                if (stillPendingRestoredCheck) {
                    ReconciliationDecision.VerifyRestoredLocalData(
                        account = account,
                        generationSnapshot = currentGen,
                        mirrorSnapshot = mirrorSnapshot,
                    )
                } else {
                    onRestoreStateChanged(CloudRestoreState.Active)
                    if (mirrorSnapshot != null) {
                        ReconciliationDecision.MirrorLocalToBlockStore(mirrorSnapshot, currentGen)
                    } else {
                        ReconciliationDecision.Settled(CloudRestoreState.Active)
                    }
                }
            }

            pendingDelete -> {
                // A prior Block Store deletion has not succeeded yet: never resurrect the dead credential.
                onAccountChanged(null)
                onRestoreStateChanged(CloudRestoreState.LocalOnly)
                ReconciliationDecision.Settled(CloudRestoreState.LocalOnly)
            }

            transferred != null -> {
                hydrateLocked(transferred)
            }

            else -> {
                onAccountChanged(null)
                onRestoreStateChanged(CloudRestoreState.LocalOnly)
                ReconciliationDecision.Settled(CloudRestoreState.LocalOnly)
            }
        }
    }

    private fun hydrateLocked(transferred: CloudCredential): ReconciliationDecision {
        val saved =
            try {
                credentialStore.save(transferred)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught") _: Exception,
            ) {
                false
            }
        return if (!saved) {
            onRestoreStateChanged(CloudRestoreState.LocalOnly)
            ReconciliationDecision.Settled(CloudRestoreState.LocalOnly)
        } else {
            val newGen = credentialGeneration.incrementAndGet()
            val account = transferred.toAccount()
            onAccountChanged(account)
            ReconciliationDecision.HydrateFromBlockStore(account = account, generationSnapshot = newGen)
        }
    }

    private suspend fun executeDecision(
        decision: ReconciliationDecision,
        status: TransferProtectionStatus,
    ): CloudRestoreState =
        when (decision) {
            is ReconciliationDecision.Settled -> {
                decision.state
            }

            is ReconciliationDecision.MirrorLocalToBlockStore -> {
                mirrorWithConsistencyCheck(decision, status)
                refreshMutex.withLock { commitMirrorRestoreStateLocked(decision.generationSnapshot) }
            }

            is ReconciliationDecision.VerifyRestoredLocalData -> {
                if (decision.mirrorSnapshot != null) {
                    mirrorWithConsistencyCheck(
                        ReconciliationDecision.MirrorLocalToBlockStore(
                            localSnapshot = decision.mirrorSnapshot,
                            generationSnapshot = decision.generationSnapshot,
                        ),
                        status,
                    )
                }
                val hasData = hasLocalData()
                refreshMutex.withLock {
                    commitHydrationRestoreStateLocked(
                        account = decision.account,
                        generationSnapshot = decision.generationSnapshot,
                        hasData = hasData,
                    )
                }
            }

            is ReconciliationDecision.HydrateFromBlockStore -> {
                val hasData = hasLocalData()
                refreshMutex.withLock {
                    commitHydrationRestoreStateLocked(
                        account = decision.account,
                        generationSnapshot = decision.generationSnapshot,
                        hasData = hasData,
                    )
                }
            }
        }

    private suspend fun mirrorWithConsistencyCheck(
        decision: ReconciliationDecision.MirrorLocalToBlockStore,
        status: TransferProtectionStatus,
    ) {
        val stillCurrent =
            refreshMutex.withLock {
                credentialGeneration.get() == decision.generationSnapshot &&
                    credentialStore.read() == decision.localSnapshot &&
                    !pendingDeleteFlag.isPending()
            }
        if (!stillCurrent) return
        val mirrorStatus = secretTransferStore.saveCloudCredential(decision.localSnapshot)
        val postCheck =
            refreshMutex.withLock {
                resolveMirrorPostCheckLocked(decision, mirrorStatus, status)
            }
        executeMirrorPostCheck(postCheck)
    }

    private fun resolveMirrorPostCheckLocked(
        decision: ReconciliationDecision.MirrorLocalToBlockStore,
        mirrorStatus: TransferProtectionStatus,
        status: TransferProtectionStatus,
    ): MirrorPostCheck {
        val afterLocal = credentialStore.read()
        val afterGen = credentialGeneration.get()
        return when {
            afterGen == decision.generationSnapshot && afterLocal == decision.localSnapshot -> {
                onProtectionStatusChanged(mirrorStatus)
                MirrorPostCheck.UpToDate
            }

            afterLocal == null -> {
                pendingDeleteFlag.set(true)
                MirrorPostCheck.CompensatingDelete(afterGen)
            }

            !pendingDeleteFlag.isPending() && status == TransferProtectionStatus.E2EE_CLOUD_AVAILABLE -> {
                MirrorPostCheck.CompensatingMirror(afterLocal)
            }

            else -> {
                MirrorPostCheck.UpToDate
            }
        }
    }

    private suspend fun executeMirrorPostCheck(postCheck: MirrorPostCheck) {
        when (postCheck) {
            MirrorPostCheck.UpToDate -> {
                Unit
            }

            is MirrorPostCheck.CompensatingDelete -> {
                if (deleteCloudCredentialSafely(secretTransferStore)) {
                    refreshMutex.withLock {
                        if (credentialGeneration.get() == postCheck.generationAfterClear &&
                            credentialStore.read() == null
                        ) {
                            pendingDeleteFlag.set(false)
                        }
                    }
                }
            }

            is MirrorPostCheck.CompensatingMirror -> {
                secretTransferStore.saveCloudCredential(postCheck.credential)
            }
        }
    }

    private fun commitMirrorRestoreStateLocked(generationSnapshot: Long): CloudRestoreState =
        if (credentialGeneration.get() == generationSnapshot) {
            val state = if (credentialStore.read() != null) CloudRestoreState.Active else CloudRestoreState.LocalOnly
            onRestoreStateChanged(state)
            state
        } else {
            getRestoreState()
        }

    private fun commitHydrationRestoreStateLocked(
        account: CloudAccount,
        generationSnapshot: Long,
        hasData: Boolean,
    ): CloudRestoreState =
        if (credentialGeneration.get() != generationSnapshot || credentialStore.read() == null) {
            getRestoreState()
        } else {
            val state =
                if (hasData) {
                    CloudRestoreState.Active
                } else {
                    CloudRestoreState.RestoredWithoutLocalData(
                        account = account,
                    )
                }
            onRestoreStateChanged(state)
            state
        }
}

private sealed interface ReconciliationDecision {
    data class Settled(
        val state: CloudRestoreState,
    ) : ReconciliationDecision

    data class MirrorLocalToBlockStore(
        val localSnapshot: CloudCredential,
        val generationSnapshot: Long,
    ) : ReconciliationDecision

    data class VerifyRestoredLocalData(
        val account: CloudAccount,
        val generationSnapshot: Long,
        val mirrorSnapshot: CloudCredential?,
    ) : ReconciliationDecision

    data class HydrateFromBlockStore(
        val account: CloudAccount,
        val generationSnapshot: Long,
    ) : ReconciliationDecision
}

private sealed interface MirrorPostCheck {
    data object UpToDate : MirrorPostCheck

    data class CompensatingDelete(
        val generationAfterClear: Long,
    ) : MirrorPostCheck

    data class CompensatingMirror(
        val credential: CloudCredential,
    ) : MirrorPostCheck
}

internal suspend fun deleteCloudCredentialSafely(secretTransferStore: CloudSecretTransferStore): Boolean =
    try {
        secretTransferStore.deleteCloudCredential()
    } catch (e: CancellationException) {
        throw e
    } catch (
        @Suppress("TooGenericExceptionCaught") _: Exception,
    ) {
        false
    }

private fun shouldMirrorLocalToBlockStore(
    local: CloudCredential,
    transferred: CloudCredential?,
    status: TransferProtectionStatus,
): Boolean =
    status == TransferProtectionStatus.E2EE_CLOUD_AVAILABLE &&
        (
            transferred == null ||
                !local.sameIdentityAs(transferred) ||
                local.expiresAt > transferred.expiresAt
        )

internal fun CloudCredential.sameIdentityAs(other: CloudCredential): Boolean =
    accountId == other.accountId &&
        deviceId == other.deviceId
