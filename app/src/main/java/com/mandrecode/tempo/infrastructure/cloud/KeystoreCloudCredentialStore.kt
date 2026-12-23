package com.mandrecode.tempo.infrastructure.cloud

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.mandrecode.tempo.features.cloud.domain.model.CloudCredential
import com.mandrecode.tempo.features.cloud.domain.repository.CloudCredentialStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.io.encoding.Base64
import kotlin.time.Instant

/**
 * Local-only Keystore-encrypted envelope inside [KeystoreCloudCredentialStore.PREFS_FILE].
 *
 * Strictly separate from wire/Block Store DTOs so [localDisplayLabel] can never be transmitted
 * over the network or mirrored into Block Store (#292).
 */
@Serializable
private data class StoredCloudCredentialEnvelope(
    val accountId: String,
    val deviceId: String,
    val accessToken: String,
    val refreshToken: String,
    val tokenType: String,
    val expiresAt: String,
    val localDisplayLabel: String? = null,
) {
    fun toCredential(): CloudCredential =
        CloudCredential(
            accountId = accountId,
            deviceId = deviceId,
            accessToken = accessToken,
            refreshToken = refreshToken,
            tokenType = tokenType,
            expiresAt = Instant.parse(expiresAt),
        )
}

/**
 * Hardware-bound [CloudCredentialStore] encrypted with AES-256-GCM under alternating Android
 * Keystore aliases (#290, #292), mirroring [com.mandrecode.tempo.infrastructure.backup.drive.KeystoreBackupPassphraseStore].
 *
 * [PREFS_FILE] is excluded from Auto Backup and device-to-device transfer in both
 * `backup_rules.xml` and `data_extraction_rules.xml`.
 *
 * Reading never throws: missing, corrupted, or invalidated credentials fail closed as `null`.
 */
@Singleton
class KeystoreCloudCredentialStore internal constructor(
    private val prefsProvider: () -> SharedPreferences,
    private val keyProvider: CloudKeyProvider,
    private val json: Json = Json { ignoreUnknownKeys = true },
) : CloudCredentialStore {
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(
        prefsProvider = { context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE) },
        keyProvider = AndroidCloudKeyProvider(),
    )

    private val prefs: SharedPreferences get() = prefsProvider()

    /**
     * Encrypts and commits [credential] under the alternate Keystore alias, preserving the
     * existing local display label only when updating the same account.
     */
    @Synchronized
    override fun save(credential: CloudCredential) {
        val existing = readEnvelope()
        val preservedLabel =
            existing
                ?.takeIf { it.accountId == credential.accountId }
                ?.localDisplayLabel
                ?.normalizedLabel()
        saveEnvelope(credential.toEnvelope(localDisplayLabel = preservedLabel))
    }

    /**
     * Atomically encrypts and commits [credential] together with an optional device-local
     * [displayLabel] under the alternate Keystore alias (#292).
     */
    @Synchronized
    override fun save(
        credential: CloudCredential,
        displayLabel: String?,
    ) {
        saveEnvelope(credential.toEnvelope(localDisplayLabel = displayLabel?.normalizedLabel()))
    }

    @Synchronized
    override fun read(): CloudCredential? = readEnvelope()?.toCredential()

    @Synchronized
    override fun readDisplayLabel(): String? = readEnvelope()?.localDisplayLabel?.normalizedLabel()

    @Synchronized
    override fun saveDisplayLabel(displayLabel: String?) {
        val existing = readEnvelope() ?: return
        saveEnvelope(existing.copy(localDisplayLabel = displayLabel?.normalizedLabel()))
    }

    @Synchronized
    override fun clear() {
        prefs.edit(commit = true) {
            remove(KEY_BLOB)
            remove(KEY_ALIAS_IN_USE)
        }
        keyProvider.deleteKey(KEY_ALIAS)
        keyProvider.deleteKey(KEY_ALIAS_ALTERNATE)
    }

    private fun saveEnvelope(envelope: StoredCloudCredentialEnvelope) {
        val current = aliasInUse()
        val next = if (current == KEY_ALIAS) KEY_ALIAS_ALTERNATE else KEY_ALIAS
        val plain = json.encodeToString(envelope).encodeToByteArray()
        try {
            val key = keyProvider.createFreshKey(next)
            val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key) }
            val blob =
                Base64.Default.encode(cipher.iv) + SEPARATOR + Base64.Default.encode(cipher.doFinal(plain))
            val saved =
                prefs
                    .edit()
                    .putString(KEY_BLOB, blob)
                    .putString(KEY_ALIAS_IN_USE, next)
                    .commit()
            check(saved) { "Failed to persist cloud credentials" }
        } catch (e: GeneralSecurityException) {
            keyProvider.deleteKey(next)
            throw e
        } catch (e: IllegalStateException) {
            keyProvider.deleteKey(next)
            throw e
        } finally {
            plain.fill(0)
        }
        keyProvider.deleteKey(current)
    }

    private fun readEnvelope(): StoredCloudCredentialEnvelope? {
        val blob = prefs.getString(KEY_BLOB, null)
        val key =
            try {
                if (blob != null) keyProvider.getKey(aliasInUse()) else null
            } catch (_: GeneralSecurityException) {
                null
            }
        return if (blob == null || key == null) null else unwrapEnvelope(blob, key, json)
    }

    private fun aliasInUse(): String = prefs.getString(KEY_ALIAS_IN_USE, null) ?: KEY_ALIAS

    companion object {
        const val PREFS_FILE = "tempo_cloud_secret_prefs"
        internal const val KEY_BLOB = "cloud_credential_blob"
        internal const val KEY_ALIAS_IN_USE = "cloud_credential_key_alias"
        internal const val KEY_ALIAS = "tempo_cloud_credential_key"
        internal const val KEY_ALIAS_ALTERNATE = "tempo_cloud_credential_key_b"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val SEPARATOR = "."
    }
}

private const val GCM_TAG_LENGTH_BITS = 128

private fun unwrapEnvelope(
    blob: String,
    key: SecretKey,
    json: Json,
): StoredCloudCredentialEnvelope? =
    try {
        val parts = blob.split(".", limit = 2)
        val iv = Base64.Default.decode(parts[0])
        val cipher =
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            }
        val plain = cipher.doFinal(Base64.Default.decode(parts[1]))
        try {
            json.decodeFromString<StoredCloudCredentialEnvelope>(plain.decodeToString())
        } finally {
            plain.fill(0)
        }
    } catch (_: GeneralSecurityException) {
        null
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: IndexOutOfBoundsException) {
        null
    }

private fun CloudCredential.toEnvelope(localDisplayLabel: String?): StoredCloudCredentialEnvelope =
    StoredCloudCredentialEnvelope(
        accountId = accountId,
        deviceId = deviceId,
        accessToken = accessToken,
        refreshToken = refreshToken,
        tokenType = tokenType,
        expiresAt = expiresAt.toString(),
        localDisplayLabel = localDisplayLabel,
    )

private fun String.normalizedLabel(): String? = trim().takeIf { it.isNotEmpty() }
