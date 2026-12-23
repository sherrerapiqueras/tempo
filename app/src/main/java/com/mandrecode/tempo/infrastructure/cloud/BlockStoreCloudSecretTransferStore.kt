package com.mandrecode.tempo.infrastructure.cloud

import com.mandrecode.tempo.features.cloud.data.mapper.toCredential
import com.mandrecode.tempo.features.cloud.data.mapper.toDto
import com.mandrecode.tempo.features.cloud.data.remote.AuthTokenResponseDto
import com.mandrecode.tempo.features.cloud.domain.model.CloudCredential
import com.mandrecode.tempo.features.cloud.domain.model.TransferProtectionStatus
import com.mandrecode.tempo.features.cloud.domain.repository.CloudSecretTransferStore
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [CloudSecretTransferStore] backed by Google Play Services Block Store (#291).
 *
 * Security invariants:
 * - Always checks [BlockStoreGateway.isEndToEndEncryptionAvailable] immediately before calling
 *   `storeBytes(..., shouldBackupToCloud = true)`.
 * - When E2EE is unavailable (`false`) or Block Store throws (e.g., missing Play Services or
 *   `ApiException`), **never** writes non-E2EE secrets to cloud Block Store and never crashes.
 * - Never logs credentials, passphrases, or raw payload bytes.
 * - Zeroes temporary plaintext byte/char buffers in `finally` blocks.
 */
@Singleton
class BlockStoreCloudSecretTransferStore internal constructor(
    private val gateway: BlockStoreGateway,
    private val json: Json,
) : CloudSecretTransferStore {
    @Inject
    constructor(
        gateway: BlockStoreGateway,
    ) : this(
        gateway = gateway,
        json = Json { ignoreUnknownKeys = true },
    )

    override suspend fun checkProtectionStatus(): TransferProtectionStatus =
        try {
            if (gateway.isEndToEndEncryptionAvailable()) {
                TransferProtectionStatus.E2EE_CLOUD_AVAILABLE
            } else {
                TransferProtectionStatus.LOCAL_ONLY_NO_DEVICE_LOCK
            }
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught") _: Exception,
        ) {
            TransferProtectionStatus.UNAVAILABLE
        }

    override suspend fun saveCloudCredential(credential: CloudCredential): TransferProtectionStatus {
        val plain = json.encodeToString(credential.toDto()).encodeToByteArray()
        return try {
            storeWithStrictE2ee(
                key = CloudSecretTransferStore.CLOUD_ACCOUNT_CREDENTIAL_KEY,
                bytes = plain,
            )
        } finally {
            plain.fill(0)
        }
    }

    override suspend fun readCloudCredential(): CloudCredential? {
        val bytes = retrieveSafely(CloudSecretTransferStore.CLOUD_ACCOUNT_CREDENTIAL_KEY) ?: return null
        return try {
            json.decodeFromString<AuthTokenResponseDto>(bytes.decodeToString()).toCredential()
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } finally {
            bytes.fill(0)
        }
    }

    override suspend fun deleteCloudCredential(): Boolean =
        deleteSafely(
            key = CloudSecretTransferStore.CLOUD_ACCOUNT_CREDENTIAL_KEY,
        )

    override suspend fun saveDriveBackupPassphrase(passphrase: CharArray): TransferProtectionStatus {
        if (passphrase.isEmpty()) return TransferProtectionStatus.UNAVAILABLE
        val plain = encodeChars(passphrase)
        return try {
            storeWithStrictE2ee(
                key = CloudSecretTransferStore.DRIVE_BACKUP_PASSPHRASE_KEY,
                bytes = plain,
            )
        } finally {
            plain.fill(0)
        }
    }

    override suspend fun readDriveBackupPassphrase(): CharArray? {
        val bytes = retrieveSafely(CloudSecretTransferStore.DRIVE_BACKUP_PASSPHRASE_KEY) ?: return null
        return try {
            decodeChars(bytes).takeIf { it.isNotEmpty() }
        } catch (_: CharacterCodingException) {
            null
        } finally {
            bytes.fill(0)
        }
    }

    override suspend fun deleteDriveBackupPassphrase() {
        deleteSafely(CloudSecretTransferStore.DRIVE_BACKUP_PASSPHRASE_KEY)
    }

    private suspend fun storeWithStrictE2ee(
        key: String,
        bytes: ByteArray,
    ): TransferProtectionStatus =
        if (bytes.size > MAX_BLOCK_SIZE_BYTES) {
            TransferProtectionStatus.UNAVAILABLE
        } else {
            when (val status = checkProtectionStatus()) {
                TransferProtectionStatus.E2EE_CLOUD_AVAILABLE -> storeEncryptedBytes(key, bytes)
                else -> status
            }
        }

    private suspend fun storeEncryptedBytes(
        key: String,
        bytes: ByteArray,
    ): TransferProtectionStatus =
        try {
            gateway.storeBytes(
                key = key,
                bytes = bytes,
                shouldBackupToCloud = true,
            )
            TransferProtectionStatus.E2EE_CLOUD_AVAILABLE
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught") _: Exception,
        ) {
            TransferProtectionStatus.UNAVAILABLE
        }

    private suspend fun retrieveSafely(key: String): ByteArray? =
        try {
            gateway.retrieveBytes(key)
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught") _: Exception,
        ) {
            null
        }

    private suspend fun deleteSafely(key: String): Boolean =
        try {
            gateway.deleteBytes(key)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught") _: Exception,
        ) {
            // Best-effort cleanup: missing Play Services must not break local sign-out or disable.
            false
        }

    companion object {
        /** Google Play Services Block Store limit per stored key (4 KB). */
        const val MAX_BLOCK_SIZE_BYTES = 4_096
    }
}

private fun encodeChars(chars: CharArray): ByteArray {
    val buffer = Charsets.UTF_8.encode(CharBuffer.wrap(chars))
    return ByteArray(buffer.remaining()).also { buffer.get(it) }.also { buffer.array().fill(0) }
}

private fun decodeChars(bytes: ByteArray): CharArray {
    val decoder =
        Charsets.UTF_8
            .newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
    val buffer = decoder.decode(ByteBuffer.wrap(bytes))
    return CharArray(buffer.remaining())
        .also { buffer.get(it) }
        .also {
            if (buffer.hasArray()) {
                buffer.array().fill('\u0000')
            }
        }
}
