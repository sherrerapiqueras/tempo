package com.mandrecode.tempo.infrastructure.sync

import androidx.room.InvalidationTracker
import com.mandrecode.tempo.core.data.local.TempoDatabase
import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountRepository
import com.mandrecode.tempo.features.sync.domain.repository.SyncEngine
import com.mandrecode.tempo.features.sync.domain.repository.SyncScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Watches `cloudAccountRepository.currentAccount` and Room's `pending_changes` invalidations (#294).
 *
 * - Local-only users (or builds with `CLOUD_ACCOUNT` off) attach no observer and run no sync.
 * - While signed in, local writes to `pending_changes` trigger debounced on-demand sync.
 * - On sign-out / account deletion / device revocation, detaches observer, cancels sync work, and
 *   clears sync metadata while keeping live local data intact.
 */
@Singleton
class SyncChangeObserver
    @Inject
    constructor(
        private val database: TempoDatabase,
        private val cloudAccountRepository: CloudAccountRepository,
        private val syncScheduler: SyncScheduler,
        private val syncEngine: SyncEngine,
        private val featureFlags: FeatureFlags,
    ) {
        private val observerLock = Any()
        private var watchJob: Job? = null
        private var isObservingTable = false
        private var hadAccount = false

        private val tableObserver =
            object : InvalidationTracker.Observer(arrayOf(PENDING_CHANGES_TABLE)) {
                override fun onInvalidated(tables: Set<String>) {
                    syncScheduler.scheduleDebounced()
                }
            }

        fun start(scope: CoroutineScope) {
            if (!featureFlags.isEnabled(FeatureFlag.CLOUD_ACCOUNT)) return
            synchronized(observerLock) {
                if (watchJob?.isActive == true) return
                watchJob =
                    scope.launch {
                        cloudAccountRepository.currentAccount
                            .map { it?.accountId }
                            .distinctUntilChanged()
                            .collect { accountId ->
                                onAccountIdChanged(accountId)
                            }
                    }
            }
        }

        internal suspend fun onAccountIdChanged(accountId: String?) {
            if (accountId != null) {
                hadAccount = true
                attachTableObserver()
                syncScheduler.schedulePeriodicIfActive()
            } else {
                detachTableObserver()
                if (hadAccount) {
                    hadAccount = false
                    syncScheduler.cancelAll()
                    clearSyncStateSafely()
                }
            }
        }

        private fun attachTableObserver() {
            synchronized(observerLock) {
                if (isObservingTable) return
                database.invalidationTracker.addObserver(tableObserver)
                isObservingTable = true
            }
        }

        private fun detachTableObserver() {
            synchronized(observerLock) {
                if (!isObservingTable) return
                database.invalidationTracker.removeObserver(tableObserver)
                isObservingTable = false
            }
        }

        private suspend fun clearSyncStateSafely() {
            try {
                syncEngine.clearSyncState()
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught") _: Exception,
            ) {
                // Best-effort cleanup on account transition; account-binding check also guards next sync.
            }
        }

        companion object {
            const val PENDING_CHANGES_TABLE = "pending_changes"
        }
    }
