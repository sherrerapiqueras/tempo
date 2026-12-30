package com.mandrecode.tempo.features.sharing.data.repository

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.data.entity.CategoryEntity
import com.mandrecode.tempo.core.data.entity.SyncedCategoryMembershipEntity
import com.mandrecode.tempo.core.data.entity.TaskEntity
import com.mandrecode.tempo.core.data.entity.TaskSectionEntity
import com.mandrecode.tempo.core.domain.model.DEFAULT_INBOX_UID
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.repository.AuthenticatedRequest
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAuthenticatedExecutor
import com.mandrecode.tempo.features.sharing.data.remote.CategoryMemberDto
import com.mandrecode.tempo.features.sharing.data.remote.CategoryMemberListResponseDto
import com.mandrecode.tempo.features.sharing.data.remote.SharedCategorySummaryDto
import com.mandrecode.tempo.features.sharing.data.remote.SharingApiClient
import com.mandrecode.tempo.features.sharing.domain.model.CategoryRole
import com.mandrecode.tempo.features.sharing.domain.model.ShareableRole
import com.mandrecode.tempo.features.sharing.domain.model.SharingError
import com.mandrecode.tempo.features.sharing.domain.model.SharingResult
import com.mandrecode.tempo.features.sync.data.engine.SyncEntityDaos
import com.mandrecode.tempo.features.sync.data.engine.SyncMetaDaos
import com.mandrecode.tempo.features.sync.data.engine.SyncPostCommitEffects
import com.mandrecode.tempo.features.sync.data.engine.SyncSideEffectNotifier
import com.mandrecode.tempo.features.sync.data.engine.SyncTransactionRunner
import com.mandrecode.tempo.features.sync.domain.repository.SyncScheduler
import com.mandrecode.tempo.features.tasks.domain.model.Category
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import kotlin.time.Clock
import kotlin.time.Instant

class CategorySharingRepositoryImplTest {
    private val apiClient = mockk<SharingApiClient>()
    private val authExecutor = mockk<CloudAuthenticatedExecutor>()
    private val entityDaos = mockk<SyncEntityDaos>(relaxed = true)
    private val metaDaos = mockk<SyncMetaDaos>(relaxed = true)
    private val sideEffectNotifier = mockk<SyncSideEffectNotifier>(relaxed = true)
    private val syncScheduler = mockk<SyncScheduler>(relaxed = true)
    private val txRunner =
        object : SyncTransactionRunner {
            override suspend fun <R> runInTransaction(block: suspend () -> R): R = block()
        }
    private val clock =
        object : Clock {
            override fun now(): Instant = Instant.parse("2026-07-21T10:00:00Z")
        }
    private lateinit var repository: CategorySharingRepositoryImpl

    private val catUid = "550e8400-e29b-41d4-a716-446655440000"
    private val catEntity = CategoryEntity(id = 7L, name = "Groceries", uid = catUid, rank = "a0")
    private val taskEntity =
        TaskEntity(id = 10L, title = "Milk", description = "", categoryId = 7L, uid = "task-1", rank = "a0")
    private val sectionEntity = TaskSectionEntity(id = 3L, categoryId = 7L, name = "Dairy", uid = "sec-1", rank = "a0")

    @Before
    fun setUp() {
        coEvery { authExecutor.executeAuthenticated<Any?>(any()) } coAnswers {
            val block = firstArg<AuthenticatedRequest<Any?>>()
            block("access-token")
        }
        coEvery { metaDaos.syncedRecordDao.get(any(), any()) } returns null
        repository =
            CategorySharingRepositoryImpl(
                apiClient = apiClient,
                authenticatedExecutor = authExecutor,
                entityDaos = entityDaos,
                metaDaos = metaDaos,
                txRunner = txRunner,
                sideEffectNotifier = sideEffectNotifier,
                syncScheduler = syncScheduler,
                clock = clock,
            )
    }

    @Test
    fun shareCategory_rejectsInboxWithoutNetwork() =
        runTest {
            val result = repository.shareCategory(Category(id = -1L, name = "Inbox", uid = DEFAULT_INBOX_UID))
            assertThat(result).isEqualTo(SharingResult.Failure(SharingError.InboxNotShareable))
            coVerify(exactly = 0) { apiClient.shareCategory(any(), any(), any()) }
        }

    @Test
    fun shareCategory_persistsMembershipSeedsRecordTouchesChildrenAndRequestsSync() =
        runTest {
            coEvery { apiClient.shareCategory("access-token", catUid, any()) } returns
                SharingResult.Success(
                    SharedCategorySummaryDto(
                        categoryUid = catUid,
                        name = "Groceries",
                        color = null,
                        icon = null,
                        role = "OWNER",
                        version = 1L,
                        rank = "a0",
                        sharedAt = "2026-07-21T10:00:00Z",
                        memberCount = 1,
                    ),
                )
            coEvery { entityDaos.categoryDao.getCategoryByUid(catUid) } returns catEntity
            coEvery { entityDaos.taskSectionDao.getSectionsByCategorySync(7L) } returns listOf(sectionEntity)
            coEvery { entityDaos.taskDao.getTasksByCategoryId(7L) } returns listOf(taskEntity)

            val result = repository.shareCategory(Category(id = 7L, name = "Groceries", uid = catUid))
            assertThat(result).isInstanceOf(SharingResult.Success::class.java)
            coVerify {
                metaDaos.membershipDao.upsertAll(
                    match { it.single().categoryUid == catUid && it.single().role == "OWNER" },
                )
            }
            coVerify { metaDaos.syncedRecordDao.upsert(match { it.uid == catUid && it.serverVersion == 1L }) }
            coVerify { entityDaos.taskSectionDao.updateSection(sectionEntity) }
            coVerify { entityDaos.taskDao.updateTask(taskEntity) }
            coVerify { metaDaos.pendingChangeDao.deleteByKeys("categories", listOf(catUid)) }
            verify { syncScheduler.schedulePeriodicIfActive() }
            verify { syncScheduler.requestImmediateSync() }
        }

    @Test
    fun shareCategory_idempotentReshareSkipsAlreadySyncedChildren() =
        runTest {
            coEvery { apiClient.shareCategory("access-token", catUid, any()) } returns
                SharingResult.Success(
                    SharedCategorySummaryDto(
                        categoryUid = catUid,
                        name = "Groceries",
                        color = null,
                        icon = null,
                        role = "OWNER",
                        version = 2L,
                        rank = "a0",
                        sharedAt = "2026-07-21T10:00:00Z",
                        memberCount = 2,
                    ),
                )
            coEvery { entityDaos.categoryDao.getCategoryByUid(catUid) } returns catEntity
            coEvery { entityDaos.taskSectionDao.getSectionsByCategorySync(7L) } returns listOf(sectionEntity)
            coEvery { entityDaos.taskDao.getTasksByCategoryId(7L) } returns listOf(taskEntity)
            coEvery { metaDaos.syncedRecordDao.get("sec-1", "task_sections") } returns mockk(relaxed = true)
            coEvery { metaDaos.syncedRecordDao.get("task-1", "tasks") } returns mockk(relaxed = true)

            val sectionDao = entityDaos.taskSectionDao
            val taskDao = entityDaos.taskDao
            val result = repository.shareCategory(Category(id = 7L, name = "Groceries", uid = catUid))
            assertThat(result).isInstanceOf(SharingResult.Success::class.java)
            coVerify(exactly = 0) { sectionDao.updateSection(any()) }
            coVerify(exactly = 0) { taskDao.updateTask(any()) }
            coVerify { metaDaos.pendingChangeDao.deleteByKeys("categories", listOf(catUid)) }
        }

    @Test
    fun unshareCategory_clearsMetadataAndKeepsLocalRows() =
        runTest {
            coEvery { apiClient.unshareCategory("access-token", catUid) } returns SharingResult.Success(Unit)
            coEvery { entityDaos.categoryDao.getCategoryByUid(catUid) } returns catEntity
            coEvery { entityDaos.taskDao.getTasksByCategoryId(7L) } returns listOf(taskEntity)
            coEvery { entityDaos.taskSectionDao.getSectionsByCategorySync(7L) } returns listOf(sectionEntity)
            coEvery { metaDaos.membershipDao.getAll() } returns
                listOf(SyncedCategoryMembershipEntity(catUid, "OWNER", "2026-07-21T10:00:00Z"))

            val categoryDao = entityDaos.categoryDao
            val result = repository.unshareCategory(catUid)
            assertThat(result).isEqualTo(SharingResult.Success(Unit))
            coVerify(exactly = 0) { categoryDao.deleteCategoryByUid(any()) }
            coVerify { metaDaos.syncedRecordDao.delete(catUid, "categories") }
            coVerify { metaDaos.syncedRecordDao.delete("task-1", "tasks") }
            coVerify { metaDaos.syncedRecordDao.delete("sec-1", "task_sections") }
            coVerify { metaDaos.pendingChangeDao.deleteByKeys("tasks", listOf("task-1")) }
            coVerify { metaDaos.pendingChangeDao.deleteByKeys("task_sections", listOf("sec-1")) }
            coVerify { metaDaos.pendingChangeDao.deleteByKeys("categories", listOf(catUid)) }
            coVerify { metaDaos.membershipDao.replaceAll(emptyList()) }
        }

    @Test
    fun leaveCategory_deletesLocalRowsWithoutTombstonesAndCancelsReminders() =
        runTest {
            coEvery { apiClient.leaveCategory("access-token", catUid) } returns SharingResult.Success(Unit)
            coEvery { entityDaos.categoryDao.getCategoryByUid(catUid) } returns catEntity
            coEvery { entityDaos.taskDao.getTasksByCategoryId(7L) } returns listOf(taskEntity)
            coEvery { entityDaos.taskSectionDao.getSectionsByCategorySync(7L) } returns listOf(sectionEntity)
            coEvery { metaDaos.membershipDao.getAll() } returns
                listOf(SyncedCategoryMembershipEntity(catUid, "EDITOR", "2026-07-21T10:00:00Z"))

            val tombstoneDao = entityDaos.tombstoneDao
            val result = repository.leaveCategory(catUid)
            assertThat(result).isEqualTo(SharingResult.Success(Unit))
            coVerify { entityDaos.categoryDao.deleteCategoryByUid(catUid) }
            coVerify { entityDaos.taskDao.deleteTasksByCategoryId(7L) }
            coVerify { entityDaos.taskSectionDao.deleteSectionsByCategory(7L) }
            coVerify { tombstoneDao.deleteByKeys("tasks", listOf("task-1")) }
            coVerify { tombstoneDao.deleteByKeys("task_sections", listOf("sec-1")) }
            coVerify { tombstoneDao.deleteByKeys("categories", listOf(catUid)) }
            coVerify(exactly = 0) { tombstoneDao.upsert(any()) }
            val effectsSlot = slot<SyncPostCommitEffects>()
            coVerify { sideEffectNotifier.onLocalDataChanged(capture(effectsSlot)) }
            assertThat(effectsSlot.captured.deletedTasks.map { it.uid }).containsExactly("task-1")
        }

    @Test
    fun observeAndMemberOperations_mapCorrectly() =
        runTest {
            coEvery { metaDaos.membershipDao.observeAll() } returns
                flowOf(listOf(SyncedCategoryMembershipEntity(catUid, "VIEWER", "2026-07-21T10:00:00Z")))
            assertThat(repository.observeCategoryRoles().first()).containsEntry(catUid, CategoryRole.VIEWER)

            coEvery { apiClient.listMembers("access-token", catUid) } returns
                SharingResult.Success(
                    CategoryMemberListResponseDto(
                        categoryUid = catUid,
                        members = listOf(CategoryMemberDto("acc-1", "OWNER", "2026-07-21T10:00:00Z", true)),
                    ),
                )
            val members = repository.listMembers(catUid) as SharingResult.Success
            assertThat(members.data.single().role).isEqualTo(CategoryRole.OWNER)

            coEvery { apiClient.updateMemberRole("access-token", catUid, "acc-2", any()) } returns
                SharingResult.Success(CategoryMemberDto("acc-2", "VIEWER", "2026-07-21T10:00:00Z", false))
            val updated = repository.updateMemberRole(catUid, "acc-2", ShareableRole.VIEWER) as SharingResult.Success
            assertThat(updated.data.role).isEqualTo(CategoryRole.VIEWER)

            coEvery { apiClient.removeMember("access-token", catUid, "acc-2") } returns SharingResult.Success(Unit)
            assertThat(repository.removeMember(catUid, "acc-2")).isEqualTo(SharingResult.Success(Unit))
        }

    @Test
    fun getRoleLookupsAndErrorMappings_coverAllBranches() =
        runTest {
            coEvery { metaDaos.membershipDao.getAll() } returns
                listOf(SyncedCategoryMembershipEntity(catUid, "EDITOR", "2026-07-21T10:00:00Z"))
            coEvery { entityDaos.categoryDao.getCategoryById(7L) } returns catEntity
            assertThat(repository.getRoleForCategoryUid(catUid)).isEqualTo(CategoryRole.EDITOR)
            assertThat(repository.getRoleForCategoryId(7L)).isEqualTo(CategoryRole.EDITOR)

            coEvery { entityDaos.categoryDao.getCategoryById(999L) } returns null
            assertThat(repository.getRoleForCategoryId(999L)).isNull()

            coEvery { apiClient.leaveCategory("access-token", catUid) } returns
                SharingResult.Failure(SharingError.Forbidden)
            assertThat(repository.leaveCategory(catUid))
                .isEqualTo(SharingResult.Failure(SharingError.Forbidden))

            coEvery { apiClient.listMembers("access-token", catUid) } returns
                SharingResult.Failure(SharingError.SessionRevoked)
            assertThat(repository.listMembers(catUid))
                .isEqualTo(SharingResult.Failure(SharingError.SessionRevoked))

            listOf(
                CloudError.Disabled to SharingError.Disabled,
                CloudError.NotSignedIn to SharingError.NotSignedIn,
                CloudError.SessionRevoked to SharingError.SessionRevoked,
                CloudError.NetworkError to SharingError.NetworkError,
                CloudError.RateLimited(12L) to SharingError.RateLimited(12L),
                CloudError.ServerError(503, "DOWN") to SharingError.ServerError(503, "DOWN", retryable = true),
                CloudError.ServerError(400, "BAD") to SharingError.ServerError(400, "BAD", retryable = false),
                CloudError.DeviceNotFound to SharingError.NetworkError,
            ).forEach { (cloudError, expected) ->
                coEvery { authExecutor.executeAuthenticated<Any?>(any()) } returns CloudResult.Failure(cloudError)
                assertThat(repository.listMembers(catUid)).isEqualTo(SharingResult.Failure(expected))
            }
        }
}
