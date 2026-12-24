package com.mandrecode.tempo.core.data.local.security

/**
 * Supplies the raw key material used to decrypt a legacy SQLCipher local database during the
 * one-time reverse migration to standard Android SQLite ([DatabaseDecryptionMigrator]).
 *
 * See [KeystoreDbPassphraseProvider] for the production implementation and
 * [UnrecoverableDatabaseKeyException] for the failure mode that must never be silently papered
 * over.
 */
interface DbPassphraseProvider {
    suspend fun getOrCreatePassphrase(): ByteArray

    /**
     * Returns the existing install passphrase or throws [UnrecoverableDatabaseKeyException] if
     * the stored blob or Android Keystore key is missing, malformed, or invalidated.
     *
     * Never generates a new passphrase.
     */
    suspend fun getExistingPassphrase(): ByteArray

    /**
     * Best-effort deletion of the stored passphrase blob and its Android Keystore key alias.
     * Safe to call when either or both are already absent.
     */
    suspend fun clearPassphrase()
}
