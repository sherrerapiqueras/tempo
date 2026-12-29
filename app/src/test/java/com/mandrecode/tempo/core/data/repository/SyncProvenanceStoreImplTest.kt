package com.mandrecode.tempo.core.data.repository

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.local.dao.SyncedRecordDao
import com.mandrecode.tempo.core.data.local.dao.TombstoneDao
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SyncProvenanceStoreImplTest {
    private val syncedRecordDao = mockk<SyncedRecordDao>(relaxed = true)
    private val tombstoneDao = mockk<TombstoneDao>(relaxed = true)
    private val store = SyncProvenanceStoreImpl(syncedRecordDao, tombstoneDao)

    @Test
    fun givenRecordPresentInSyncedRecords_whenHasRecordSyncedCalled_thenReturnsTrue() =
        runTest {
            coEvery { syncedRecordDao.exists("u1", "tasks") } returns true
            coEvery { syncedRecordDao.exists("u2", "tasks") } returns false

            assertThat(store.hasRecordSynced("u1", "tasks")).isTrue()
            assertThat(store.hasRecordSynced("u2", "tasks")).isFalse()
        }

    @Test
    fun givenTombstoneSynced_whenHasTombstoneSyncedCalled_thenReturnsTrue() =
        runTest {
            coEvery { tombstoneDao.isSynced("u1", "tasks") } returns true
            coEvery { tombstoneDao.isSynced("u2", "tasks") } returns false

            assertThat(store.hasTombstoneSynced("u1", "tasks")).isTrue()
            assertThat(store.hasTombstoneSynced("u2", "tasks")).isFalse()
        }
}
