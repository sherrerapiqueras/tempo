package com.mandrecode.tempo.infrastructure.cloud

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.features.cloud.domain.model.CloudCredential
import com.mandrecode.tempo.features.cloud.domain.model.TransferProtectionStatus
import com.mandrecode.tempo.features.cloud.domain.repository.CloudSecretTransferStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Instant

class BlockStoreCloudSecretTransferStoreTest {
    private val sampleCredential =
        CloudCredential(
            accountId = "acc-1",
            deviceId = "dev-1",
            accessToken = "access-secret",
            refreshToken = "refresh-secret",
            expiresAt = Instant.parse("2026-12-22T21:00:00Z"),
        )

    private data class StoreCall(
        val key: String,
        val bytes: ByteArray,
        val shouldBackupToCloud: Boolean,
    )

    private class FakeBlockStoreGateway(
        var e2eeAvailable: Boolean = true,
    ) : BlockStoreGateway {
        val data = mutableMapOf<String, ByteArray>()
        val storeCalls = mutableListOf<StoreCall>()
        val deleteCalls = mutableListOf<String>()
        var failE2eeWith: Exception? = null
        var failStoreWith: Exception? = null
        var failRetrieveWith: Exception? = null
        var failDeleteWith: Exception? = null

        override suspend fun isEndToEndEncryptionAvailable(): Boolean {
            failE2eeWith?.let { throw it }
            return e2eeAvailable
        }

        override suspend fun storeBytes(
            key: String,
            bytes: ByteArray,
            shouldBackupToCloud: Boolean,
        ) {
            failStoreWith?.let { throw it }
            val copy = bytes.copyOf()
            storeCalls += StoreCall(key = key, bytes = copy, shouldBackupToCloud = shouldBackupToCloud)
            data[key] = copy
        }

        override suspend fun retrieveBytes(key: String): ByteArray? {
            failRetrieveWith?.let { throw it }
            return data[key]?.copyOf()
        }

        override suspend fun deleteBytes(key: String) {
            failDeleteWith?.let { throw it }
            deleteCalls += key
            data.remove(key)
        }
    }

    @Test
    fun givenE2eeAvailable_whenSavingAndReadingCloudCredential_thenRoundTripsWithCloudBackupEnabled() =
        runTest {
            val gateway = FakeBlockStoreGateway(e2eeAvailable = true)
            val store = BlockStoreCloudSecretTransferStore(gateway)

            val status = store.saveCloudCredential(sampleCredential)
            val restored = store.readCloudCredential()

            assertThat(status).isEqualTo(TransferProtectionStatus.E2EE_CLOUD_AVAILABLE)
            assertThat(gateway.storeCalls).hasSize(1)
            assertThat(gateway.storeCalls.single().key)
                .isEqualTo(CloudSecretTransferStore.CLOUD_ACCOUNT_CREDENTIAL_KEY)
            assertThat(gateway.storeCalls.single().shouldBackupToCloud).isTrue()
            assertThat(restored).isEqualTo(sampleCredential)
        }

    @Test
    fun givenE2eeAvailable_whenSavingAndReadingDrivePassphrase_thenRoundTripsUnderSeparateKey() =
        runTest {
            val gateway = FakeBlockStoreGateway(e2eeAvailable = true)
            val store = BlockStoreCloudSecretTransferStore(gateway)

            val status = store.saveDriveBackupPassphrase("correct-horse-battery".toCharArray())
            val restored = store.readDriveBackupPassphrase()

            assertThat(status).isEqualTo(TransferProtectionStatus.E2EE_CLOUD_AVAILABLE)
            assertThat(gateway.storeCalls).hasSize(1)
            assertThat(gateway.storeCalls.single().key)
                .isEqualTo(CloudSecretTransferStore.DRIVE_BACKUP_PASSPHRASE_KEY)
            assertThat(gateway.storeCalls.single().shouldBackupToCloud).isTrue()
            assertThat(restored?.concatToString()).isEqualTo("correct-horse-battery")
        }

    @Test
    fun givenNoDeviceLock_whenSavingSecrets_thenNeverCallsStoreBytesAndReportsLocalOnly() =
        runTest {
            val gateway = FakeBlockStoreGateway(e2eeAvailable = false)
            val store = BlockStoreCloudSecretTransferStore(gateway)

            assertThat(store.checkProtectionStatus()).isEqualTo(TransferProtectionStatus.LOCAL_ONLY_NO_DEVICE_LOCK)
            assertThat(store.saveCloudCredential(sampleCredential))
                .isEqualTo(TransferProtectionStatus.LOCAL_ONLY_NO_DEVICE_LOCK)
            assertThat(store.saveDriveBackupPassphrase("secret-passphrase".toCharArray()))
                .isEqualTo(TransferProtectionStatus.LOCAL_ONLY_NO_DEVICE_LOCK)
            assertThat(gateway.storeCalls).isEmpty()
            assertThat(gateway.data).isEmpty()
        }

    @Test
    fun givenPlayServicesUnavailable_whenCallingStore_thenDegradesGracefullyWithoutThrowing() =
        runTest {
            val gateway =
                FakeBlockStoreGateway().apply {
                    failE2eeWith = IllegalStateException("Play Services unavailable")
                    failRetrieveWith = IllegalStateException("Play Services unavailable")
                    failDeleteWith = IllegalStateException("Play Services unavailable")
                }
            val store = BlockStoreCloudSecretTransferStore(gateway)

            assertThat(store.checkProtectionStatus()).isEqualTo(TransferProtectionStatus.UNAVAILABLE)
            assertThat(store.saveCloudCredential(sampleCredential)).isEqualTo(TransferProtectionStatus.UNAVAILABLE)
            assertThat(store.saveDriveBackupPassphrase("pw".toCharArray()))
                .isEqualTo(TransferProtectionStatus.UNAVAILABLE)
            assertThat(store.readCloudCredential()).isNull()
            assertThat(store.readDriveBackupPassphrase()).isNull()
            assertThat(store.deleteCloudCredential()).isFalse()
            store.deleteDriveBackupPassphrase()
            assertThat(gateway.storeCalls).isEmpty()
        }

    @Test
    fun givenStoreBytesFails_whenSaving_thenReportsUnavailable() =
        runTest {
            val gateway =
                FakeBlockStoreGateway(e2eeAvailable = true).apply {
                    failStoreWith = IllegalStateException("IPC failed")
                }
            val store = BlockStoreCloudSecretTransferStore(gateway)

            assertThat(store.saveCloudCredential(sampleCredential)).isEqualTo(TransferProtectionStatus.UNAVAILABLE)
            assertThat(store.saveDriveBackupPassphrase("pw".toCharArray()))
                .isEqualTo(TransferProtectionStatus.UNAVAILABLE)
        }

    @Test
    fun givenBothSecretsStored_whenDeletingOne_thenLeavesOtherUntouched() =
        runTest {
            val gateway = FakeBlockStoreGateway(e2eeAvailable = true)
            val store = BlockStoreCloudSecretTransferStore(gateway)
            store.saveCloudCredential(sampleCredential)
            store.saveDriveBackupPassphrase("my-passphrase".toCharArray())

            store.deleteDriveBackupPassphrase()

            assertThat(store.readDriveBackupPassphrase()).isNull()
            assertThat(store.readCloudCredential()).isEqualTo(sampleCredential)

            assertThat(store.deleteCloudCredential()).isTrue()

            assertThat(store.readCloudCredential()).isNull()
        }

    @Test
    fun givenCorruptedPayload_whenReadingCloudCredential_thenReturnsNull() =
        runTest {
            val gateway = FakeBlockStoreGateway(e2eeAvailable = true)
            gateway.data[CloudSecretTransferStore.CLOUD_ACCOUNT_CREDENTIAL_KEY] = "not-json".encodeToByteArray()
            val store = BlockStoreCloudSecretTransferStore(gateway)

            assertThat(store.readCloudCredential()).isNull()
        }

    @Test
    fun givenInvalidSchemaField_whenReadingCloudCredential_thenReturnsNull() =
        runTest {
            val gateway = FakeBlockStoreGateway(e2eeAvailable = true)
            gateway.data[CloudSecretTransferStore.CLOUD_ACCOUNT_CREDENTIAL_KEY] =
                """
                {
                  "accountId": "acc-1",
                  "deviceId": "dev-1",
                  "accessToken": "a",
                  "refreshToken": "r",
                  "tokenType": "Bearer",
                  "expiresAt": "not-an-instant"
                }
                """.trimIndent().encodeToByteArray()
            val store = BlockStoreCloudSecretTransferStore(gateway)

            assertThat(store.readCloudCredential()).isNull()
        }

    @Test
    fun givenEmptyPassphrase_whenSaving_thenRejectsAsUnavailableWithoutStoring() =
        runTest {
            val gateway = FakeBlockStoreGateway(e2eeAvailable = true)
            val store = BlockStoreCloudSecretTransferStore(gateway)

            val status = store.saveDriveBackupPassphrase(CharArray(0))

            assertThat(status).isEqualTo(TransferProtectionStatus.UNAVAILABLE)
            assertThat(gateway.storeCalls).isEmpty()
        }

    @Test
    fun givenMalformedUtf8PassphraseBytes_whenReading_thenFailsClosedWithNull() =
        runTest {
            val gateway = FakeBlockStoreGateway(e2eeAvailable = true)
            // Invalid UTF-8 byte sequence (lone continuation + overlong/truncated start byte).
            gateway.data[CloudSecretTransferStore.DRIVE_BACKUP_PASSPHRASE_KEY] =
                byteArrayOf(0x80.toByte(), 0xC0.toByte(), 0xAF.toByte())
            val store = BlockStoreCloudSecretTransferStore(gateway)

            val restored = store.readDriveBackupPassphrase()

            assertThat(restored).isNull()
        }

    @Test
    fun givenOversizedPassphrase_whenSaving_thenReturnsUnavailableWithoutStoring() =
        runTest {
            val gateway = FakeBlockStoreGateway(e2eeAvailable = true)
            val store = BlockStoreCloudSecretTransferStore(gateway)
            val oversized = CharArray(BlockStoreCloudSecretTransferStore.MAX_BLOCK_SIZE_BYTES + 1) { 'a' }

            val status = store.saveDriveBackupPassphrase(oversized)

            assertThat(status).isEqualTo(TransferProtectionStatus.UNAVAILABLE)
            assertThat(gateway.storeCalls).isEmpty()
        }

    @Test
    fun givenCancellationException_whenGatewayThrows_thenPropagates() =
        runTest {
            val gateway =
                FakeBlockStoreGateway().apply {
                    failE2eeWith = CancellationException("cancelled")
                }
            val store = BlockStoreCloudSecretTransferStore(gateway)

            val caughtStatus = runCatching { store.checkProtectionStatus() }.exceptionOrNull()
            assertThat(caughtStatus).isInstanceOf(CancellationException::class.java)

            gateway.failE2eeWith = null
            gateway.failStoreWith = CancellationException("cancelled")
            val caughtStore = runCatching { store.saveCloudCredential(sampleCredential) }.exceptionOrNull()
            assertThat(caughtStore).isInstanceOf(CancellationException::class.java)

            gateway.failStoreWith = null
            gateway.failRetrieveWith = CancellationException("cancelled")
            val caughtRetrieve = runCatching { store.readCloudCredential() }.exceptionOrNull()
            assertThat(caughtRetrieve).isInstanceOf(CancellationException::class.java)

            gateway.failRetrieveWith = null
            gateway.failDeleteWith = CancellationException("cancelled")
            val caughtDelete = runCatching { store.deleteCloudCredential() }.exceptionOrNull()
            assertThat(caughtDelete).isInstanceOf(CancellationException::class.java)
        }
}
