package com.mandrecode.tempo.core.data.local.security

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.security.KeyStore

/** Keystore is unavailable off-device, so this provider is only covered here, not in JVM tests. */
@RunWith(AndroidJUnit4::class)
class KeystoreDbPassphraseProviderTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @After
    fun tearDown() {
        context
            .getSharedPreferences(SECURE_PREFS_FILE_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        if (keyStore.containsAlias(KEY_ALIAS)) {
            keyStore.deleteEntry(KEY_ALIAS)
        }
    }

    @Test
    fun getOrCreatePassphrase_returnsSameValueAcrossCalls() =
        runTest {
            val provider = KeystoreDbPassphraseProvider(context)

            val first = provider.getOrCreatePassphrase()
            val second = provider.getOrCreatePassphrase()

            assertThat(second).isEqualTo(first)
        }

    @Test
    fun getOrCreatePassphrase_persistsAcrossNewProviderInstances() =
        runTest {
            val passphrase = KeystoreDbPassphraseProvider(context).getOrCreatePassphrase()

            val reloaded = KeystoreDbPassphraseProvider(context).getOrCreatePassphrase()

            assertThat(reloaded).isEqualTo(passphrase)
        }

    @Test
    fun getOrCreatePassphrase_generatesA32ByteKey() =
        runTest {
            val passphrase = KeystoreDbPassphraseProvider(context).getOrCreatePassphrase()

            assertThat(passphrase).hasLength(32)
        }

    @Test
    fun getOrCreatePassphrase_malformedStoredBlobThrowsUnrecoverableException() =
        runTest {
            // A corrupted blob's base64 decode failing must surface as the domain-specific
            // exception, not a raw IllegalArgumentException, so callers have one exception
            // type to handle for "this database's key can never be recovered".
            context
                .getSharedPreferences(SECURE_PREFS_FILE_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_PASSPHRASE_BLOB, "not-valid-base64!!!.also-not-valid!!!")
                .commit()

            val thrown =
                runCatching { KeystoreDbPassphraseProvider(context).getOrCreatePassphrase() }
                    .exceptionOrNull()

            assertThat(thrown).isInstanceOf(UnrecoverableDatabaseKeyException::class.java)
        }

    @Test
    fun getExistingPassphrase_whenBlobMissing_throwsUnrecoverableAndDoesNotCreateBlob() =
        runTest {
            val thrown =
                runCatching { KeystoreDbPassphraseProvider(context).getExistingPassphrase() }
                    .exceptionOrNull()

            assertThat(thrown).isInstanceOf(UnrecoverableDatabaseKeyException::class.java)
            val blob =
                context
                    .getSharedPreferences(SECURE_PREFS_FILE_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_PASSPHRASE_BLOB, null)
            assertThat(blob).isNull()
        }

    @Test
    fun clearPassphrase_removesStoredBlobAndKeystoreAlias() =
        runTest {
            val provider = KeystoreDbPassphraseProvider(context)
            provider.getOrCreatePassphrase()

            provider.clearPassphrase()

            val blob =
                context
                    .getSharedPreferences(SECURE_PREFS_FILE_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_PASSPHRASE_BLOB, null)
            val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
            assertThat(blob).isNull()
            assertThat(keyStore.containsAlias(KEY_ALIAS)).isFalse()
        }

    @Test
    fun clearPassphrase_whenAlreadyAbsent_isSafeNoOp() =
        runTest {
            KeystoreDbPassphraseProvider(context).clearPassphrase()
        }

    private companion object {
        const val ANDROID_KEY_STORE = "AndroidKeyStore"
        const val KEY_ALIAS = "tempo_db_passphrase_key"
        const val SECURE_PREFS_FILE_NAME = "tempo_secure_prefs"
        const val KEY_PASSPHRASE_BLOB = "db_passphrase_blob"
    }
}
