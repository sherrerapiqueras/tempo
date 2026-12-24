package com.mandrecode.tempo.features.cloud.domain.usecase

import com.mandrecode.tempo.core.di.IoDispatcher
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** Recovers an existing Google-linked cloud account onto a fresh device (#292). */
class SignInWithGoogleUseCase
    @Inject
    constructor(
        private val repository: CloudAccountRepository,
        @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) {
        suspend operator fun invoke(
            idToken: String,
            displayLabel: String? = null,
            nonce: String? = null,
        ): CloudResult<CloudAccount> =
            withContext(ioDispatcher) {
                if (idToken.isBlank()) {
                    CloudResult.Failure(CloudError.InvalidRequest)
                } else {
                    repository.signInWithGoogle(
                        idToken = idToken.trim(),
                        displayLabel = displayLabel?.trim()?.takeIf { it.isNotEmpty() },
                        nonce = nonce?.trim()?.takeIf { it.isNotEmpty() },
                    )
                }
            }
    }
