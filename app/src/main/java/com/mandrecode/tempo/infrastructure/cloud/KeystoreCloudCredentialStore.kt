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
import java.security.ProviderException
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
    override fun toString(): String =
        "StoredCloudCredentialEnvelope(accountId=[REDACTED], deviceId=[REDACTED], " +
            "accessToken=[REDACTED], refreshToken=[REDACTED], tokenType=$tokenType, " +
            "expiresAt=$expiresAt, localDisplayLabel=[REDACTED])"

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
    override fun read(): CloudCredential? =
        try {
            readEnvelope()?.toCredential()
        } catch (_: IllegalArgumentException) {
            null
        }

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
        deleteKeySafely(KEY_ALIAS)
        deleteKeySafely(KEY_ALIAS_ALTERNATE)
    }

    private fun saveEnvelope(envelope: StoredCloudCredentialEnvelope) {
        val current = aliasInUse()
        val next = if (current == KEY_ALIAS) KEY_ALIAS_ALTERNATE else KEY_ALIAS
        val plain = json.encodeToString(envelope).encodeToByteArray()
        var committed = false
        try {
            val key = keyProvider.createFreshKey(next)
            val cipher =
                Cipher.getInstance(TRANSFORMATION).apply {
                    init(Cipher.ENCRYPT_MODE, key)
                    updateAAD(next.encodeToByteArray())
                }
            val blob =
                Base64.Default.encode(cipher.iv) + SEPARATOR + Base64.Default.encode(cipher.doFinal(plain))
            val saved =
                prefs
                    .edit()
                    .putString(KEY_BLOB, blob)
                    .putString(KEY_ALIAS_IN_USE, next)
                    .commit()
            check(saved) { "Failed to persist cloud credentials" }
            committed = true
        } finally {
            plain.fill(0)
            if (!committed) {
                deleteKeySafely(next)
            }
        }
        deleteKeySafely(current)
    }

    private fun readEnvelope(): StoredCloudCredentialEnvelope? {
        val blob = prefs.getString(KEY_BLOB, null)
        val alias = aliasInUse()
        val key =
            try {
                if (blob != null) keyProvider.getKey(alias) else null
            } catch (_: GeneralSecurityException) {
                null
            } catch (_: ProviderException) {
                null
            }
        return if (blob == null || key == null) null else unwrapEnvelope(blob, key, alias, json)
    }

    private fun deleteKeySafely(alias: String) {
        try {
            keyProvider.deleteKey(alias)
        } catch (_: GeneralSecurityException) {
            // Cleanup must not mask the original error or fail after commit.
        } catch (_: ProviderException) {
            // Cleanup must not mask the original error or fail after commit.
        }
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

private const val GCM_IV_LENGTH_BYTES = 12
private const val GCM_TAG_LENGTH_BITS = 128

private fun unwrapEnvelope(
    blob: String,
    key: SecretKey,
    alias: String,
    json: Json,
): StoredCloudCredentialEnvelope? =
    try {
        val parts = blob.split(".", limit = 2)
        val iv = Base64.Default.decode(parts[0])
        require(iv.size == GCM_IV_LENGTH_BYTES) { "Invalid GCM IV length" }
        val cipher =
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
                updateAAD(alias.encodeToByteArray())
            }
        val plain = cipher.doFinal(Base64.Default.decode(parts[1]))
        try {
            json.decodeFromString<StoredCloudCredentialEnvelope>(plain.decodeToString())
        } finally {
            plain.fill(0)
        }
    } catch (_: GeneralSecurityException) {
        null
    } catch (_: ProviderException) {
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
