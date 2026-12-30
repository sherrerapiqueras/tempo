package com.mandrecode.tempo.features.sync.domain.usecase

import com.mandrecode.tempo.features.sync.domain.model.SyncStatusSnapshot
import com.mandrecode.tempo.features.sync.domain.repository.SyncStatusRepository
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/** Exposes non-blocking observable sync health and pending queue count (#295). */
class ObserveSyncStatusUseCase
    @Inject
    constructor(
        private val syncStatusRepository: SyncStatusRepository,
    ) {
        operator fun invoke(): StateFlow<SyncStatusSnapshot> = syncStatusRepository.status
    }
