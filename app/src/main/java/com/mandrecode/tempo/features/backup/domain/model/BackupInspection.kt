package com.mandrecode.tempo.features.backup.domain.model

/**
 * Result of pre-validating a picked backup file before asking the user to choose Merge/Replace
 * or enter a legacy decryption passphrase.
 */
sealed interface BackupInspection {
    data object ValidPlaintext : BackupInspection

    data object Encrypted : BackupInspection

    data class UnsupportedVersion(
        val fileVersion: Int,
        val maxSupported: Int,
    ) : BackupInspection

    data class ValidationFailed(
        val issues: List<ValidationIssue>,
    ) : BackupInspection

    data object CorruptFile : BackupInspection
}
