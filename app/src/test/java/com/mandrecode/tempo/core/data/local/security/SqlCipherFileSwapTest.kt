package com.mandrecode.tempo.core.data.local.security

import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SqlCipherFileSwapTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun swapInPlace_replacesOriginalAndRemovesBackupAndSidecars() {
        val original = tempFolder.newFile("tempo_database").apply { writeText("old") }
        val replacement = tempFolder.newFile("tempo_database.plain.tmp").apply { writeText("new") }
        val backup = File(tempFolder.root, "tempo_database.plain.bak").apply { writeText("stale-bak") }
        val wal = tempFolder.newFile("tempo_database-wal").apply { writeText("wal") }
        val shm = tempFolder.newFile("tempo_database-shm").apply { writeText("shm") }
        val journal = tempFolder.newFile("tempo_database-journal").apply { writeText("journal") }

        SqlCipherFileSwap.swapInPlace(original, replacement, backup)

        assertThat(original.readText()).isEqualTo("new")
        assertThat(replacement.exists()).isFalse()
        assertThat(backup.exists()).isFalse()
        assertThat(wal.exists()).isFalse()
        assertThat(shm.exists()).isFalse()
        assertThat(journal.exists()).isFalse()
    }

    @Test
    fun swapInPlace_whenReplacementMissing_rollsBackOriginalAndThrows() {
        val original = tempFolder.newFile("tempo_database").apply { writeText("old") }
        val missingReplacement = File(tempFolder.root, "does_not_exist.tmp")
        val backup = File(tempFolder.root, "tempo_database.plain.bak")

        val thrown =
            runCatching { SqlCipherFileSwap.swapInPlace(original, missingReplacement, backup) }
                .exceptionOrNull()

        assertThat(thrown).isInstanceOf(IllegalStateException::class.java)
        assertThat(original.readText()).isEqualTo("old")
        assertThat(backup.exists()).isFalse()
    }

    @Test
    fun deleteWithSidecars_removesMainFileAndAllSidecars() {
        val target = tempFolder.newFile("db.tmp").apply { writeText("tmp") }
        val wal = tempFolder.newFile("db.tmp-wal").apply { writeText("wal") }
        val shm = tempFolder.newFile("db.tmp-shm").apply { writeText("shm") }
        val journal = tempFolder.newFile("db.tmp-journal").apply { writeText("journal") }

        SqlCipherFileSwap.deleteWithSidecars(target)

        assertThat(target.exists()).isFalse()
        assertThat(wal.exists()).isFalse()
        assertThat(shm.exists()).isFalse()
        assertThat(journal.exists()).isFalse()
    }

    @Test
    fun restoreIfMissing_restoresOnlyWhenPrimaryMissingAndBackupPresent() {
        val original = File(tempFolder.root, "db")
        val backup = tempFolder.newFile("db.bak").apply { writeText("saved") }

        assertThat(SqlCipherFileSwap.restoreIfMissing(original, backup)).isTrue()
        assertThat(original.readText()).isEqualTo("saved")
        assertThat(backup.exists()).isFalse()

        assertThat(SqlCipherFileSwap.restoreIfMissing(original, backup)).isFalse()
    }
}
