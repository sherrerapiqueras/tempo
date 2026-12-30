package com.mandrecode.tempo.features.backup.domain.usecase

import com.mandrecode.tempo.features.backup.domain.model.BackupInspection
import com.mandrecode.tempo.features.backup.domain.repository.BackupRepository
import javax.inject.Inject

/** Validates and inspects a picked backup file payload before prompting for passphrase or import mode. */
class InspectBackupUseCase
    @Inject
    constructor(
        private val backupRepository: BackupRepository,
    ) {
        operator fun invoke(content: String): BackupInspection = backupRepository.inspectBackup(content)
    }
