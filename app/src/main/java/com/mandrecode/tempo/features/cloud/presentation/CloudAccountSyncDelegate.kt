package com.mandrecode.tempo.features.cloud.presentation

import com.mandrecode.tempo.features.cloud.domain.usecase.IsCloudServerConfiguredUseCase
import com.mandrecode.tempo.features.sync.domain.model.SyncFailureKind
import com.mandrecode.tempo.features.sync.domain.model.SyncRunResult
import com.mandrecode.tempo.features.sync.domain.model.SyncStatus
import com.mandrecode.tempo.features.sync.domain.usecase.ObserveSyncStatusUseCase
import com.mandrecode.tempo.features.sync.domain.usecase.RequestManualSyncUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Coordinates sync status observation and manual sync execution on behalf of [CloudAccountViewModel].
 */
class CloudAccountSyncDelegate
    @Inject
    constructor(
        private val observeSyncStatus: ObserveSyncStatusUseCase,
        private val requestManualSync: RequestManualSyncUseCase,
        private val isCloudServerConfigured: IsCloudServerConfiguredUseCase,
    ) {
        private var manualSyncJob: Job? = null

        val isServerConfigured: Boolean
            get() = isCloudServerConfigured()

        val initialStatus
            get() = observeSyncStatus().value

        fun start(
            scope: CoroutineScope,
            updateState: ((CloudAccountContract.UiState) -> CloudAccountContract.UiState) -> Unit,
        ) {
            scope.launch {
                observeSyncStatus().collect { snapshot ->
                    updateState { it.copy(syncStatus = snapshot) }
                }
            }
        }

        fun onSyncNowClicked(
            scope: CoroutineScope,
            state: StateFlow<CloudAccountContract.UiState>,
            onSessionRevoked: () -> Unit,
        ) {
            val current = state.value
            val canSync =
                manualSyncJob?.isActive != true &&
                    current.account != null &&
                    current.isServerConfigured &&
                    !current.isBusy &&
                    current.syncStatus.status != SyncStatus.SYNCING
            if (!canSync) return
            manualSyncJob =
                scope.launch {
                    try {
                        val result = requestManualSync()
                        if (
                            result is SyncRunResult.PermanentFailure &&
                            result.failure.kind == SyncFailureKind.AUTH &&
                            result.failure.errorCode == CODE_UNAUTHORIZED
                        ) {
                            onSessionRevoked()
                        }
                    } finally {
                        if (manualSyncJob === coroutineContext[Job]) {
                            manualSyncJob = null
                        }
                    }
                }
        }

        private companion object {
            const val CODE_UNAUTHORIZED = "UNAUTHORIZED"
        }
    }
