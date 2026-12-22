package com.mandrecode.tempo.infrastructure.cloud

import android.content.SharedPreferences
import android.content.SharedPreferences.OnSharedPreferenceChangeListener
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.features.cloud.domain.model.CloudCredential
import org.junit.Test
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlin.io.encoding.Base64
import kotlin.time.Instant

class KeystoreCloudCredentialStoreTest {
    private val sampleCredential =
        CloudCredential(
            accountId = "11111111-2222-3333-4444-555555555555",
            deviceId = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
            accessToken = "super-secret-access",
            refreshToken = "tmp_rt_secret_refresh",
            tokenType = "Bearer",
            expiresAt = Instant.parse("2026-12-22T21:00:00Z"),
        )

    private class InMemoryKeyProvider : CloudKeyProvider {
        val keys = mutableMapOf<String, SecretKey>()
        val deletedAliases = mutableListOf<String>()
        var throwOnGetKey = false

        override fun getKey(alias: String): SecretKey? {
            if (throwOnGetKey) throw GeneralSecurityException("key invalidated")
            return keys[alias]
        }

        override fun createFreshKey(alias: String): SecretKey {
            val key =
                KeyGenerator
                    .getInstance("AES")
                    .apply { init(256) }
                    .generateKey()
            keys[alias] = key
            return key
        }

        override fun deleteKey(alias: String) {
            deletedAliases += alias
            keys.remove(alias)
        }
    }

    private class InMemorySharedPreferences(
        var commitResult: Boolean = true,
    ) : SharedPreferences {
        val values = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = values.toMutableMap()

        override fun getString(
            key: String?,
            defValue: String?,
        ): String? = values[key] as? String ?: defValue

        override fun getStringSet(
            key: String?,
            defValues: MutableSet<String>?,
        ): MutableSet<String>? = null

        override fun getInt(
            key: String?,
            defValue: Int,
        ): Int = values[key] as? Int ?: defValue

        override fun getLong(
            key: String?,
            defValue: Long,
        ): Long = values[key] as? Long ?: defValue

        override fun getFloat(
            key: String?,
            defValue: Float,
        ): Float = values[key] as? Float ?: defValue

        override fun getBoolean(
            key: String?,
            defValue: Boolean,
        ): Boolean = values[key] as? Boolean ?: defValue

        override fun contains(key: String?): Boolean = values.containsKey(key)

        override fun edit(): SharedPreferences.Editor = EditorImpl()

        override fun registerOnSharedPreferenceChangeListener(listener: OnSharedPreferenceChangeListener?) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(listener: OnSharedPreferenceChangeListener?) = Unit

        private inner class EditorImpl : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private val removals = mutableSetOf<String>()
            private var clearAll = false

            override fun putString(
                key: String?,
                value: String?,
            ): SharedPreferences.Editor = apply { if (key != null) pending[key] = value }

            override fun putStringSet(
                key: String?,
                values: MutableSet<String>?,
            ): SharedPreferences.Editor = this

            override fun putInt(
                key: String?,
                value: Int,
            ): SharedPreferences.Editor = this

            override fun putLong(
                key: String?,
                value: Long,
            ): SharedPreferences.Editor = this

            override fun putFloat(
                key: String?,
                value: Float,
            ): SharedPreferences.Editor = this

            override fun putBoolean(
                key: String?,
                value: Boolean,
            ): SharedPreferences.Editor = this

            override fun remove(key: String?): SharedPreferences.Editor = apply { if (key != null) removals += key }

            override fun clear(): SharedPreferences.Editor = apply { clearAll = true }

            override fun commit(): Boolean {
                if (!commitResult) return false
                apply()
                return true
            }

            override fun apply() {
                if (clearAll) values.clear()
                removals.forEach { values.remove(it) }
                values.putAll(pending)
            }
        }
    }

    @Test
    fun givenCredential_whenSavedAndRead_thenRoundTripsExactCredentialAndRotatesAliases() {
        val prefs = InMemorySharedPreferences()
        val keyProvider = InMemoryKeyProvider()
        val store = KeystoreCloudCredentialStore(prefsProvider = { prefs }, keyProvider = keyProvider)

        store.save(sampleCredential)

        assertThat(store.read()).isEqualTo(sampleCredential)
        assertThat(prefs.getString(KeystoreCloudCredentialStore.KEY_ALIAS_IN_USE, null))
            .isEqualTo(KeystoreCloudCredentialStore.KEY_ALIAS_ALTERNATE)
        assertThat(keyProvider.keys.keys).containsExactly(KeystoreCloudCredentialStore.KEY_ALIAS_ALTERNATE)

        val rotated = sampleCredential.copy(accessToken = "new-access", refreshToken = "new-refresh")
        store.save(rotated)

        assertThat(store.read()).isEqualTo(rotated)
        assertThat(prefs.getString(KeystoreCloudCredentialStore.KEY_ALIAS_IN_USE, null))
            .isEqualTo(KeystoreCloudCredentialStore.KEY_ALIAS)
        assertThat(keyProvider.keys.keys).containsExactly(KeystoreCloudCredentialStore.KEY_ALIAS)
    }

    @Test
    fun givenCommitFailure_whenSavingRotation_thenDiscardsNextKeyAndKeepsPreviousCredential() {
        val prefs = InMemorySharedPreferences()
        val keyProvider = InMemoryKeyProvider()
        val store = KeystoreCloudCredentialStore(prefsProvider = { prefs }, keyProvider = keyProvider)

        store.save(sampleCredential)
        prefs.commitResult = false

        val threw =
            runCatching {
                store.save(sampleCredential.copy(accessToken = "should-not-stick"))
            }.isFailure

        assertThat(threw).isTrue()
        prefs.commitResult = true
        assertThat(store.read()).isEqualTo(sampleCredential)
    }

    @Test
    fun givenCorruptedOrInvalidatedState_whenReading_thenFailsClosedWithNull() {
        val prefs = InMemorySharedPreferences()
        val keyProvider = InMemoryKeyProvider()
        val store = KeystoreCloudCredentialStore(prefsProvider = { prefs }, keyProvider = keyProvider)

        assertThat(store.read()).isNull()

        store.save(sampleCredential)
        keyProvider.throwOnGetKey = true
        assertThat(store.read()).isNull()

        keyProvider.throwOnGetKey = false
        prefs.values[KeystoreCloudCredentialStore.KEY_BLOB] = "not-valid-base64"
        assertThat(store.read()).isNull()

        val key = keyProvider.getKey(prefs.getString(KeystoreCloudCredentialStore.KEY_ALIAS_IN_USE, null)!!)!!
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        val badJsonBlob =
            Base64.Default.encode(cipher.iv) + "." + Base64.Default.encode(cipher.doFinal("{bad".encodeToByteArray()))
        prefs.values[KeystoreCloudCredentialStore.KEY_BLOB] = badJsonBlob
        assertThat(store.read()).isNull()
    }

    @Test
    fun givenSavedCredential_whenCleared_thenRemovesPrefsAndBothAliases() {
        val prefs = InMemorySharedPreferences()
        val keyProvider = InMemoryKeyProvider()
        val store = KeystoreCloudCredentialStore(prefsProvider = { prefs }, keyProvider = keyProvider)

        store.save(sampleCredential)
        store.clear()

        assertThat(store.read()).isNull()
        assertThat(prefs.values).isEmpty()
        assertThat(keyProvider.keys).isEmpty()
        assertThat(keyProvider.deletedAliases).containsAtLeast(
            KeystoreCloudCredentialStore.KEY_ALIAS,
            KeystoreCloudCredentialStore.KEY_ALIAS_ALTERNATE,
        )
    }

    @Test
    fun givenCloudCredential_whenFormattedAsString_thenRedactsTokens() {
        val formatted = sampleCredential.toString()

        assertThat(formatted).doesNotContain(sampleCredential.accessToken)
        assertThat(formatted).doesNotContain(sampleCredential.refreshToken)
        assertThat(formatted).contains("[REDACTED]")
    }

    @Test
    fun givenLocalDisplayLabel_whenSavedAndRefreshed_thenPersistsOnlyForSameAccountAndClearsOnClear() {
        val prefs = InMemorySharedPreferences()
        val keyProvider = InMemoryKeyProvider()
        val store = KeystoreCloudCredentialStore(prefsProvider = { prefs }, keyProvider = keyProvider)

        store.save(sampleCredential, displayLabel = "  Sergio  ")
        assertThat(store.read()).isEqualTo(sampleCredential)
        assertThat(store.readDisplayLabel()).isEqualTo("Sergio")

        // Same-account token rotation preserves local display label.
        val refreshed = sampleCredential.copy(accessToken = "rotated-access", refreshToken = "rotated-refresh")
        store.save(refreshed)
        assertThat(store.read()).isEqualTo(refreshed)
        assertThat(store.readDisplayLabel()).isEqualTo("Sergio")

        // Explicit label update overwrites label.
        store.saveDisplayLabel("Updated Label")
        assertThat(store.readDisplayLabel()).isEqualTo("Updated Label")

        // Switching to a different account without a new label drops the old account's label.
        val otherAccount = sampleCredential.copy(accountId = "acc-other", deviceId = "dev-other")
        store.save(otherAccount)
        assertThat(store.readDisplayLabel()).isNull()

        // Explicit clear wipes credential and display label.
        store.save(otherAccount, displayLabel = "Other")
        store.clear()
        assertThat(store.read()).isNull()
        assertThat(store.readDisplayLabel()).isNull()
    }

    @Test
    fun givenLegacyEncryptedBlobWithoutDisplayLabel_whenReading_thenReturnsCredentialWithNullLabel() {
        val prefs = InMemorySharedPreferences()
        val keyProvider = InMemoryKeyProvider()
        val store = KeystoreCloudCredentialStore(prefsProvider = { prefs }, keyProvider = keyProvider)

        val key = keyProvider.createFreshKey(KeystoreCloudCredentialStore.KEY_ALIAS)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key) }
        val legacyJson =
            """
            {
              "accountId": "acc-legacy",
              "deviceId": "dev-legacy",
              "accessToken": "legacy-access",
              "refreshToken": "legacy-refresh",
              "tokenType": "Bearer",
              "expiresAt": "2026-12-22T21:00:00Z"
            }
            """.trimIndent()
        val blob =
            Base64.Default.encode(cipher.iv) + "." +
                Base64.Default.encode(cipher.doFinal(legacyJson.encodeToByteArray()))
        prefs.values[KeystoreCloudCredentialStore.KEY_BLOB] = blob
        prefs.values[KeystoreCloudCredentialStore.KEY_ALIAS_IN_USE] = KeystoreCloudCredentialStore.KEY_ALIAS

        assertThat(store.read()?.accountId).isEqualTo("acc-legacy")
        assertThat(store.readDisplayLabel()).isNull()

        // Updating display label when empty is a safe no-op; blank clears existing label.
        val emptyStore = KeystoreCloudCredentialStore(prefsProvider = { InMemorySharedPreferences() }, keyProvider)
        emptyStore.saveDisplayLabel("ignored")
        assertThat(emptyStore.readDisplayLabel()).isNull()

        store.saveDisplayLabel("Sergio")
        assertThat(store.readDisplayLabel()).isEqualTo("Sergio")
        store.saveDisplayLabel("   ")
        assertThat(store.readDisplayLabel()).isNull()
    }
}
