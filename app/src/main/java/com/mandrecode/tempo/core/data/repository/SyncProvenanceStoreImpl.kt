package com.mandrecode.tempo.core.data.repository

import com.mandrecode.tempo.core.data.local.dao.SyncedRecordDao
import com.mandrecode.tempo.core.data.local.dao.TombstoneDao
import com.mandrecode.tempo.core.domain.repository.SyncProvenanceStore
import javax.inject.Inject

class SyncProvenanceStoreImpl
    @Inject
    constructor(
        private val syncedRecordDao: SyncedRecordDao,
        private val tombstoneDao: TombstoneDao,
    ) : SyncProvenanceStore {
        override suspend fun hasRecordSynced(
            uid: String,
            entityType: String,
        ): Boolean = syncedRecordDao.exists(uid, entityType)

        override suspend fun hasTombstoneSynced(
            uid: String,
            entityType: String,
        ): Boolean = tombstoneDao.isSynced(uid, entityType)
    }
