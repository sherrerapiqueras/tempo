package com.mandrecode.tempo.features.backup.domain.usecase

import com.mandrecode.tempo.features.backup.domain.repository.BackupRepository
import javax.inject.Inject

/**
 * Whether this device already holds the user's own data: any task, habit or chain, or a
 * category beyond the seeded default.
 */
class HasLocalDataUseCase
    @Inject
    constructor(
        private val backupRepository: BackupRepository,
    ) {
        suspend operator fun invoke(): Boolean = backupRepository.hasUserData()
    }
