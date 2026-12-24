package com.mandrecode.tempo.core.data.local.security

import java.io.File
import java.io.RandomAccessFile

/**
 * Crash-safe swap-in-place and sidecar cleanup mechanics used by [DatabaseDecryptionMigrator]:
 * sync the replacement, rename the original aside, rename the replacement into place (rolling
 * back on failure), then clean up stale WAL/SHM/journal sidecars and the backup last (a rename
 * doesn't carry sidecars along — they stay under the *original* name on disk, so that's the name
 * they must be deleted by).
 */
internal object SqlCipherFileSwap {
    private val SIDECAR_SUFFIXES = listOf("-wal", "-shm", "-journal")

    fun swapInPlace(
        original: File,
        replacement: File,
        backup: File,
    ) {
        if (replacement.isFile) {
            runCatching { RandomAccessFile(replacement, "rw").use { it.fd.sync() } }
        }
        backup.delete()
        check(original.renameTo(backup)) { "Failed to move aside the original database" }
        if (!replacement.renameTo(original)) {
            // Best-effort rollback so the original database stays at its primary path.
            val rolledBack = backup.renameTo(original)
            val detail =
                if (rolledBack) {
                    "Failed to move the new database into place; original restored"
                } else {
                    "Failed to move the new database into place and failed to restore original backup"
                }
            error(detail)
        }
        deleteBackupAndSidecars(original, backup)
    }

    fun deleteBackupAndSidecars(
        original: File,
        backup: File,
    ) {
        // Sidecars first, backup last: if the process dies between these deletes, the backup
        // file still exists on the next launch, so recovery re-runs this same (idempotent)
        // cleanup instead of leaving orphaned sidecars under the live database's name.
        deleteSidecars(original)
        backup.delete()
    }

    fun deleteWithSidecars(file: File) {
        deleteSidecars(file)
        file.delete()
    }

    fun deleteSidecars(file: File) {
        val parent = file.parentFile
        SIDECAR_SUFFIXES.forEach { suffix ->
            File(parent, "${file.name}$suffix").delete()
        }
    }

    fun restoreIfMissing(
        original: File,
        backup: File,
    ): Boolean {
        if (!original.exists() && backup.exists()) {
            check(backup.renameTo(original)) {
                "Failed to restore database backup after an interrupted swap"
            }
            return true
        }
        return false
    }
}
