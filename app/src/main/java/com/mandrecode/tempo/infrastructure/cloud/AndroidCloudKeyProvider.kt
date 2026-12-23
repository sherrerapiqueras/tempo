package com.mandrecode.tempo.infrastructure.cloud

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Abstraction over AES-256-GCM key lifecycle so [KeystoreCloudCredentialStore] can be unit-tested
 * on the JVM with real JCE keys while production uses non-exportable Android Keystore keys.
 */
interface CloudKeyProvider {
    fun getKey(alias: String): SecretKey?

    fun createFreshKey(alias: String): SecretKey

    fun deleteKey(alias: String)
}

/**
 * Production [CloudKeyProvider] backed by `AndroidKeyStore`.
 */
class AndroidCloudKeyProvider : CloudKeyProvider {
    override fun getKey(alias: String): SecretKey? = keyStore().getKey(alias, null) as? SecretKey

    override fun createFreshKey(alias: String): SecretKey {
        val store = keyStore()
        if (store.containsAlias(alias)) {
            store.deleteEntry(alias)
        }
        val spec =
            KeyGenParameterSpec
                .Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_SIZE_BITS)
                .build()
        return KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
            .apply { init(spec) }
            .generateKey()
    }

    override fun deleteKey(alias: String) {
        runCatching { keyStore().deleteEntry(alias) }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }

    companion object {
        private const val ANDROID_KEY_STORE = "AndroidKeyStore"
        private const val KEY_SIZE_BITS = 256
    }
}
