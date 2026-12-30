package com.mandrecode.tempo.features.cloud.domain.usecase

import com.mandrecode.tempo.core.di.CloudApiBaseUrl
import javax.inject.Inject

/** Reports whether this build has a non-blank Tempo cloud API base URL configured (#295). */
class IsCloudServerConfiguredUseCase
    @Inject
    constructor(
        @CloudApiBaseUrl private val baseUrl: String,
    ) {
        operator fun invoke(): Boolean = baseUrl.isNotBlank()
    }
