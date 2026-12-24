package com.mandrecode.tempo.infrastructure.cloud

import android.content.Context
import com.google.android.gms.auth.blockstore.Blockstore
import com.google.android.gms.auth.blockstore.DeleteBytesRequest
import com.google.android.gms.auth.blockstore.RetrieveBytesRequest
import com.google.android.gms.auth.blockstore.StoreBytesData
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Real Google Play Services [BlockStoreGateway] backed by `Blockstore.getClient(context)` (#291).
 */
@Singleton
class PlayServicesBlockStoreGateway
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : BlockStoreGateway {
        private val client = Blockstore.getClient(context)

        override suspend fun isEndToEndEncryptionAvailable(): Boolean = client.isEndToEndEncryptionAvailable.await()

        override suspend fun storeBytes(
            key: String,
            bytes: ByteArray,
            shouldBackupToCloud: Boolean,
        ) {
            val request =
                StoreBytesData
                    .Builder()
                    .setKey(key)
                    .setBytes(bytes)
                    .setShouldBackupToCloud(shouldBackupToCloud)
                    .build()
            client.storeBytes(request).await()
        }

        override suspend fun retrieveBytes(key: String): ByteArray? {
            val request =
                RetrieveBytesRequest
                    .Builder()
                    .setKeys(listOf(key))
                    .build()
            return client
                .retrieveBytes(request)
                .await()
                .blockstoreDataMap[key]
                ?.bytes
        }

        override suspend fun deleteBytes(key: String) {
            val request =
                DeleteBytesRequest
                    .Builder()
                    .setKeys(listOf(key))
                    .build()
            client.deleteBytes(request).await()
        }
    }
