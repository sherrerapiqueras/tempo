package com.mandrecode.tempo.infrastructure.cloud

/**
 * Coroutine seam over Google Play Services Block Store IPC (#291).
 *
 * Isolates GMS `Task` and `ApiException` glue in [PlayServicesBlockStoreGateway] so
 * [BlockStoreCloudSecretTransferStore] is fully unit-testable on the JVM.
 */
interface BlockStoreGateway {
    suspend fun isEndToEndEncryptionAvailable(): Boolean

    suspend fun storeBytes(
        key: String,
        bytes: ByteArray,
        shouldBackupToCloud: Boolean,
    )

    suspend fun retrieveBytes(key: String): ByteArray?

    suspend fun deleteBytes(key: String)
}
