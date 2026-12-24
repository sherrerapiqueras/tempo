package com.mandrecode.tempo.features.cloud.domain.usecase

import com.mandrecode.tempo.core.di.IoDispatcher
import com.mandrecode.tempo.features.cloud.domain.model.AccountLinkResult
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAccountRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Optionally links a Google account to the current cloud account (#292).
 *
 * Pass [confirmMerge] = `true` only after explicit user confirmation of `LinkOutcome.MERGE_REQUIRED`.
 */
class LinkGoogleAccountUseCase
    @Inject
    constructor(
        private val repository: CloudAccountRepository,
        @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) {
        suspend operator fun invoke(
            idToken: String,
            displayLabel: String? = null,
            confirmMerge: Boolean = false,
            nonce: String? = null,
        ): CloudResult<AccountLinkResult> =
            withContext(ioDispatcher) {
                if (idToken.isBlank()) {
                    CloudResult.Failure(CloudError.InvalidRequest)
                } else {
                    repository.linkGoogleAccount(
                        idToken = idToken.trim(),
                        displayLabel = displayLabel?.trim()?.takeIf { it.isNotEmpty() },
                        confirmMerge = confirmMerge,
                        nonce = nonce?.trim()?.takeIf { it.isNotEmpty() },
                    )
                }
            }
    }
