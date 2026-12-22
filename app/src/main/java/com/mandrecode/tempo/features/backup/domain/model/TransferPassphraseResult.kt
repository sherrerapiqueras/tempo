package com.mandrecode.tempo.features.backup.domain.model

import com.mandrecode.tempo.features.cloud.domain.model.TransferProtectionStatus

/** Outcome of toggling opt-in Drive backup passphrase transfer in E2EE Block Store (#291). */
sealed interface TransferPassphraseResult {
    data object Enabled : TransferPassphraseResult

    data object Disabled : TransferPassphraseResult

    data object PassphraseMissing : TransferPassphraseResult

    data class Unavailable(
        val status: TransferProtectionStatus,
    ) : TransferPassphraseResult
}
