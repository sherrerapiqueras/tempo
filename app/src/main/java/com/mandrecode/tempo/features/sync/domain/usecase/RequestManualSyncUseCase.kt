package com.mandrecode.tempo.features.sync.domain.usecase

import com.mandrecode.tempo.features.sync.domain.model.SyncRunResult
import com.mandrecode.tempo.features.sync.domain.model.SyncTrigger
import com.mandrecode.tempo.features.sync.domain.repository.SyncEngine
import javax.inject.Inject

/**
 * Runs an immediate manual delta sync directly against [SyncEngine] so the UI receives instant
 * `SYNCING`, success, or offline `NETWORK` feedback (#295).
 */
class RequestManualSyncUseCase
    @Inject
    constructor(
        private val syncEngine: SyncEngine,
    ) {
        suspend operator fun invoke(): SyncRunResult = syncEngine.syncNow(SyncTrigger.MANUAL)
    }
