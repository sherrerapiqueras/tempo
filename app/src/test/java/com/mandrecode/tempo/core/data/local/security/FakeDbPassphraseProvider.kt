package com.mandrecode.tempo.core.data.local.security

/** Fixed passphrase for JVM tests, since the real Keystore-backed provider needs a device. */
class FakeDbPassphraseProvider(
    private val passphrase: ByteArray? = ByteArray(32) { it.toByte() },
    private val clearFailure: Throwable? = null,
) : DbPassphraseProvider {
    var getOrCreateCalls: Int = 0
        private set
    var getExistingCalls: Int = 0
        private set
    var clearCalls: Int = 0
        private set

    override suspend fun getOrCreatePassphrase(): ByteArray {
        getOrCreateCalls++
        return passphrase ?: throw UnrecoverableDatabaseKeyException("Fake passphrase missing")
    }

    override suspend fun getExistingPassphrase(): ByteArray {
        getExistingCalls++
        return passphrase ?: throw UnrecoverableDatabaseKeyException("Fake passphrase missing")
    }

    override suspend fun clearPassphrase() {
        clearCalls++
        clearFailure?.let { throw it }
    }
}
