package com.mandrecode.tempo.features.cloud.domain.usecase

import com.mandrecode.tempo.features.cloud.domain.model.TransferProtectionStatus
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountRepository
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/** Observes Block Store E2EE transfer protection status (#291). */
class ObserveTransferProtectionStatusUseCase
    @Inject
    constructor(
        private val repository: CloudAccountRepository,
    ) {
        operator fun invoke(): StateFlow<TransferProtectionStatus> = repository.transferProtectionStatus
    }
