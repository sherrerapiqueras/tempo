package com.mandrecode.tempo.features.cloud.domain.usecase

import com.mandrecode.tempo.features.cloud.domain.model.CloudRestoreState
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountRepository
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/** Observes the outcome of the local-only cloud secret restore check (#291). */
class ObserveCloudRestoreStateUseCase
    @Inject
    constructor(
        private val repository: CloudAccountRepository,
    ) {
        operator fun invoke(): StateFlow<CloudRestoreState> = repository.restoreState
    }
