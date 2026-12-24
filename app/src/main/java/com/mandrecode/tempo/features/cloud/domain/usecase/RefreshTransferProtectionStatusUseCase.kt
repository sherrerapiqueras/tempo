package com.mandrecode.tempo.features.cloud.domain.usecase

import com.mandrecode.tempo.features.cloud.domain.model.TransferProtectionStatus
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountRepository
import javax.inject.Inject

/** Re-probes Block Store E2EE availability using local Play Services IPC (#291). */
class RefreshTransferProtectionStatusUseCase
    @Inject
    constructor(
        private val repository: CloudAccountRepository,
    ) {
        suspend operator fun invoke(): TransferProtectionStatus = repository.refreshTransferProtectionStatus()
    }
