package com.mandrecode.tempo.features.backup.domain.repository

import com.mandrecode.tempo.features.backup.domain.model.BackupInspection
import com.mandrecode.tempo.features.backup.domain.model.ImportMode
import com.mandrecode.tempo.features.backup.domain.model.ImportOutcome

interface BackupRepository {
    /** Serializes the full local dataset and settings snapshot as plain UTF-8 JSON. */
    suspend fun exportJson(): String

    /**
     * Whether the device holds any of the user's own data: a task, habit or chain, or any category
     * but the seeded Inbox.
     */
    suspend fun hasUserData(): Boolean

    /**
     * Inspects [content] strictly without touching the local database, distinguishing valid plain
     * JSON backups, legacy encrypted `.tempo` envelopes, newer schema versions, referential
     * validation failures, and corrupt or unrelated files.
     */
    fun inspectBackup(content: String): BackupInspection

    /**
     * Applies a backup document to the local database. Accepts plain JSON backups directly and
     * still decrypts legacy encrypted `.tempo` envelopes when [passphrase] is provided.
     * Decoding, optional decryption, version check and payload validation all happen before any
     * write; database mutations run in a single transaction, so any non-[ImportOutcome.Success]
     * result (or thrown error) leaves local data untouched.
     */
    suspend fun importFromJson(
        content: String,
        mode: ImportMode,
        passphrase: CharArray? = null,
    ): ImportOutcome
}
