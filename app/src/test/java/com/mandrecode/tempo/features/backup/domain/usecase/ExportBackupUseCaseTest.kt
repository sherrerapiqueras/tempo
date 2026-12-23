package com.mandrecode.tempo.features.backup.domain.usecase

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.features.backup.domain.repository.BackupRepository
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Test

class ExportBackupUseCaseTest {
    private val backupRepository: BackupRepository = mockk(relaxed = true)
    private val useCase = ExportBackupUseCase(backupRepository)

    @Test
    fun `returns repository json`() =
        runTest {
            coEvery { backupRepository.exportJson() } returns """{"schemaVersion":2,"categories":[]}"""

            val export = useCase()

            assertThat(export.json).isEqualTo("""{"schemaVersion":2,"categories":[]}""")
        }

    @Test
    fun `suggested file name follows the documented json pattern`() =
        runTest {
            val export = useCase()

            assertThat(export.suggestedFileName)
                .matches("""tempo-backup-\d{8}-\d{4}\.json""")
        }
}
