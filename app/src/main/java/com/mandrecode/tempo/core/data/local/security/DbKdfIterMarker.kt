package com.mandrecode.tempo.core.data.local.security

import android.annotation.SuppressLint
import android.content.Context

/**
 * Tracks which [SqlCipherKdfIter] value a legacy SQLCipher-encrypted database was keyed with.
 *
 * Retained transitionally so [DatabaseDecryptionMigrator] tries the recorded `kdf_iter` first
 * (falling back to the alternate value if absent or stale) and clears `tempo_db_kdf_prefs`
 * after the one-time migration to standard Android SQLite completes. Removal is tracked in #642.
 *
 * Not secret, so a plain (unencrypted) `SharedPreferences` file is fine — unlike
 * [KeystoreDbPassphraseProvider]'s blob, kdf_iter isn't sensitive on its own.
 */
internal object DbKdfIterMarker {
    fun readOrNull(context: Context): Int? {
        val stored = prefs(context).getInt(KEY_KDF_ITER, NOT_SET)
        return stored.takeIf { it != NOT_SET }
    }

    // commit(), not the KTX edit {}: its result is checked, and the KTX form returns nothing.
    @SuppressLint("UseKtx")
    fun write(
        context: Context,
        kdfIter: Int,
    ) {
        check(prefs(context).edit().putInt(KEY_KDF_ITER, kdfIter).commit()) {
            "Failed to persist the database kdf_iter marker"
        }
    }

    @SuppressLint("UseKtx")
    fun clear(context: Context) {
        check(prefs(context).edit().clear().commit()) {
            "Failed to clear the database kdf_iter marker"
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_FILE_NAME, Context.MODE_PRIVATE)

    private const val PREFS_FILE_NAME = "tempo_db_kdf_prefs"
    private const val KEY_KDF_ITER = "db_kdf_iter"
    private const val NOT_SET = -1
}
