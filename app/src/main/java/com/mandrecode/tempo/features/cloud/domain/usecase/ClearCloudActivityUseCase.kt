package com.mandrecode.tempo.features.cloud.domain.usecase

import com.mandrecode.tempo.features.cloud.domain.repository.CloudActivityLogStore
import javax.inject.Inject

/** Clears all persisted cloud network activity and internal app log entries (#697). */
class ClearCloudActivityUseCase
    @Inject
    constructor(
        private val store: CloudActivityLogStore,
    ) {
        operator fun invoke() {
            store.clear()
        }
    }
