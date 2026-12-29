package com.mandrecode.tempo.backend.features.sync.application

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.config.SecretValue
import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.core.db.DatabaseClient
import com.mandrecode.tempo.backend.core.db.SystemTransactionScope
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.InvalidRequestException
import com.mandrecode.tempo.backend.core.http.SyncCursorExpiredException
import com.mandrecode.tempo.backend.core.http.UnauthorizedException
import com.mandrecode.tempo.backend.core.http.ValidationException
import com.mandrecode.tempo.backend.core.observability.BackendMetrics
import com.mandrecode.tempo.backend.features.accounts.auth.DevicePrincipal
import com.mandrecode.tempo.backend.features.accounts.domain.model.Device
import com.mandrecode.tempo.backend.features.accounts.domain.repository.DeviceRepository
import com.mandrecode.tempo.backend.features.sync.domain.model.CategoryRole
import com.mandrecode.tempo.backend.features.sync.domain.model.ChangeStamp
import com.mandrecode.tempo.backend.features.sync.domain.model.RowSyncState
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncCategory
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncCursorPayload
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncEntityType
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPurgeWatermark
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPushOutcome
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTask
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTaskSection
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTombstone
import com.mandrecode.tempo.backend.features.sync.domain.model.TaskCompletion
import com.mandrecode.tempo.backend.features.sync.domain.model.TaskPlacement
import com.mandrecode.tempo.backend.features.sync.domain.model.TaskRecurrence
import com.mandrecode.tempo.backend.features.sync.domain.model.TaskScheduling
import com.mandrecode.tempo.backend.features.sync.domain.repository.CategoryMembershipRepository
import com.mandrecode.tempo.backend.features.sync.domain.repository.SyncIdempotencyRepository
import com.mandrecode.tempo.backend.features.sync.domain.repository.SyncQueryRepository
import com.mandrecode.tempo.backend.features.sync.domain.repository.SyncWriteRepository
import com.mandrecode.tempo.backend.features.sync.domain.service.SyncCursorCodec
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

class SyncServiceTest {
    private val now = Instant.parse("2026-07-21T10:00:00Z")
    private val nowMs = now.toEpochMilliseconds()
    private val accountId = UUID.randomUUID()
    private val deviceId = UUID.randomUUID()
    private val principal = DevicePrincipal(accountId = accountId, deviceId = deviceId)
    private val json = AppDependencies.defaultJson()
    private val codec = SyncCursorCodec(SecretValue("0123456789abcdef0123456789abcdef"))

    private val fakeDb =
        object : DatabaseClient {
            override suspend fun <T> inAccountTransaction(
                accountId: UUID,
                block: AccountTransactionScope.() -> T,
            ): T {
                val scope = mockk<AccountTransactionScope>(relaxed = true)
                every { scope.accountId } returns accountId
                return scope.block()
            }

            override suspend fun <T> inSystemTransaction(block: SystemTransactionScope.() -> T): T {
                error("unused in unit test")
            }

            override suspend fun isHealthy(): Boolean = true

            override fun close() = Unit
        }

    private fun buildFixture(deviceActive: Boolean = true): TestFixture {
        val devices = mockk<DeviceRepository>(relaxed = true)
        val memberships = mockk<CategoryMembershipRepository>(relaxed = true)
        val queryRepo = mockk<SyncQueryRepository>(relaxed = true)
        val writeRepo = mockk<SyncWriteRepository>(relaxed = true)
        val idemRepo = mockk<SyncIdempotencyRepository>(relaxed = true)
        val metrics = mockk<BackendMetrics>(relaxed = true)

        every { devices.findById(any<AccountTransactionScope>(), deviceId) } returns
            if (deviceActive) Device(deviceId, accountId, "hash", now, now, now) else null
        every { queryRepo.readPurgeWatermark(any()) } returns SyncPurgeWatermark("0", now - 365.days, 180)
        every { queryRepo.findTombstone(any(), any(), any()) } returns null
        every { queryRepo.findCategory(any(), any()) } returns null
        every { queryRepo.findSection(any(), any()) } returns null
        every { queryRepo.findTask(any(), any()) } returns null
        every { queryRepo.hasTaskCycle(any(), any(), any()) } returns false
        every { idemRepo.findActive(any(), any(), any()) } returns null
        every { writeRepo.allocateChangeStamp(any()) } returns ChangeStamp("10", 1L)

        val service =
            SyncService(
                stores = SyncStores(fakeDb, devices, memberships, queryRepo, writeRepo, idemRepo),
                cursorCodec = codec,
                metrics = metrics,
                json = json,
                clock = { now },
            )
        return TestFixture(service, memberships, queryRepo, writeRepo, metrics)
    }

    private fun sampleCategory(uid: UUID): SyncCategory =
        SyncCategory(
            uid = uid,
            name = "Work",
            color = "#000000",
            icon = null,
            sectionsEnabled = false,
            rank = "a0",
            sync = RowSyncState(1L, nowMs, nowMs, emptyMap(), ChangeStamp("1", 1L)),
        )

    private fun sampleSection(
        uid: UUID,
        catUid: UUID,
    ): SyncTaskSection =
        SyncTaskSection(
            uid = uid,
            categoryUid = catUid,
            name = "Sec",
            rank = "a0",
            sync = RowSyncState(1L, nowMs, nowMs, emptyMap(), ChangeStamp("1", 1L)),
        )

    private fun sampleTask(
        uid: UUID,
        catUid: UUID,
    ): SyncTask =
        SyncTask(
            uid = uid,
            title = "Task",
            description = "",
            completion = TaskCompletion(false, null),
            placement = TaskPlacement(catUid, null),
            parentTaskUid = null,
            scheduling = TaskScheduling(null, null, TaskRecurrence(null, 1, null, null, null), null, 0),
            rank = "a0",
            sync = RowSyncState(1L, nowMs, nowMs, emptyMap(), ChangeStamp("1", 1L)),
        )

    private fun pushJson(mutations: String): ByteArray =
        """{"idempotencyKey":"${UUID.randomUUID()}","mutations":[$mutations]}""".toByteArray(Charsets.UTF_8)

    @Test
    fun `pull rejects out-of-range limit, invalid cursor, and revoked device`() =
        runTest {
            val f = buildFixture()
            assertThrows<InvalidRequestException> { f.service.pull(principal, null, 0, false) }
            assertThrows<InvalidRequestException> { f.service.pull(principal, null, 501, false) }
            assertThrows<InvalidRequestException> { f.service.pull(principal, "bad.cursor", 10, false) }

            val revoked = buildFixture(deviceActive = false)
            assertThrows<UnauthorizedException> { revoked.service.pull(principal, null, 10, false) }
        }

    @Test
    fun `push rejects malformed json, invalid counts, bad key, and bad cursor with metrics`() =
        runTest {
            val f = buildFixture()
            assertThrows<InvalidRequestException> { f.service.push(principal, "{bad".toByteArray()) }
            assertThrows<ValidationException> { f.service.push(principal, pushJson("")) }

            val tooMany =
                (1..101).joinToString(",") {
                    """{"uid":"${UUID.randomUUID()}","entityType":"TASK",""" +
                        """"operation":"DELETE","clientUpdatedAt":$nowMs}"""
                }
            assertThrows<ValidationException> { f.service.push(principal, pushJson(tooMany)) }

            val badKey = """{"idempotencyKey":"not-a-uuid","mutations":[]}"""
            assertThrows<ValidationException> { f.service.push(principal, badKey.toByteArray()) }

            val validMutation =
                """{"uid":"${UUID.randomUUID()}","entityType":"TASK","operation":"DELETE","clientUpdatedAt":$nowMs}"""
            val badKeyValidMut = """{"idempotencyKey":"not-a-uuid","mutations":[$validMutation]}"""
            assertThrows<InvalidRequestException> { f.service.push(principal, badKeyValidMut.toByteArray()) }

            val badCursor = """{"idempotencyKey":"${UUID.randomUUID()}","cursor":"bad","mutations":[$validMutation]}"""
            assertThrows<InvalidRequestException> { f.service.push(principal, badCursor.toByteArray()) }

            val invalidUtf8 = byteArrayOf(0x7B, 0xFF.toByte(), 0x7D)
            assertThrows<InvalidRequestException> { f.service.push(principal, invalidUtf8) }

            val pagingCursor =
                codec.encode(
                    SyncCursorPayload(
                        baseTxid = "1",
                        baseSeq = 1L,
                        ceilingTxid = "10",
                        pageTxid = "5",
                        pageSeq = 2L,
                        pageEntityOrder = 3,
                        pageUid = UUID.randomUUID().toString(),
                        issuedAtMs = nowMs,
                    ),
                )
            val midPagePush =
                """{"idempotencyKey":"${UUID.randomUUID()}","cursor":"$pagingCursor","mutations":[$validMutation]}"""
            assertThrows<InvalidRequestException> { f.service.push(principal, midPagePush.toByteArray()) }

            verify { f.metrics.recordSyncBatchRejected(ErrorCode.INVALID_REQUEST) }
            verify { f.metrics.recordSyncBatchRejected(ErrorCode.VALIDATION_FAILED) }
        }

    @Test
    fun `owner category upsert, stale baseVersion rejection, and invalid upsert shapes`() =
        runTest {
            val f = buildFixture()
            val catUid = UUID.randomUUID()
            val cat = sampleCategory(catUid)
            every { f.memberships.findRole(any(), catUid) } returns CategoryRole.OWNER
            every { f.queryRepo.findCategory(any(), catUid) } returns cat

            val update =
                """{"uid":"$catUid","entityType":"CATEGORY","operation":"UPSERT",""" +
                    """"baseVersion":1,"clientUpdatedAt":$nowMs,"patch":{"name":"Renamed"}}"""
            val futureBase =
                """{"uid":"$catUid","entityType":"CATEGORY","operation":"UPSERT",""" +
                    """"baseVersion":9,"clientUpdatedAt":$nowMs,"patch":{"name":"Nope"}}"""
            val missingPatch =
                """{"uid":"$catUid","entityType":"CATEGORY","operation":"UPSERT","clientUpdatedAt":$nowMs}"""
            val badUid =
                """{"uid":"invalid","entityType":"CATEGORY","operation":"DELETE","clientUpdatedAt":$nowMs}"""

            val batch = listOf(update, futureBase, missingPatch, badUid).joinToString(",")
            val res = f.service.push(principal, pushJson(batch))
            assertThat(res.results[0].status).isEqualTo(SyncPushOutcome.APPLIED)
            assertThat(res.results[1].error?.code).isEqualTo(ErrorCode.CONFLICT)
            assertThat(res.results[2].error?.code).isEqualTo(ErrorCode.VALIDATION_FAILED)
            assertThat(res.results[3].error?.code).isEqualTo(ErrorCode.VALIDATION_FAILED)
            verify { f.writeRepo.upsertCategory(any(), any()) }
            verify { f.metrics.recordSyncPushAccepted(1) }
        }

    @Test
    fun `section update, task tombstoned section coercion, and bad parent or section links`() =
        runTest {
            val f = buildFixture()
            val catUid = UUID.randomUUID()
            val otherCatUid = UUID.randomUUID()
            val secUid = UUID.randomUUID()
            val tombSecUid = UUID.randomUUID()
            val otherSecUid = UUID.randomUUID()
            val tombParentUid = UUID.randomUUID()
            val taskUid = UUID.randomUUID()

            every { f.memberships.findRole(any(), catUid) } returns CategoryRole.EDITOR
            every { f.queryRepo.findSection(any(), secUid) } returns sampleSection(secUid, catUid)
            every { f.queryRepo.findSection(any(), otherSecUid) } returns sampleSection(otherSecUid, otherCatUid)
            every { f.queryRepo.findTombstone(any(), tombSecUid, SyncEntityType.TASK_SECTION) } returns
                SyncTombstone(tombSecUid, SyncEntityType.TASK_SECTION, catUid, 2L, nowMs, now, ChangeStamp("1", 1L))
            every { f.queryRepo.findTombstone(any(), tombParentUid, SyncEntityType.TASK) } returns
                SyncTombstone(tombParentUid, SyncEntityType.TASK, catUid, 2L, nowMs, now, ChangeStamp("1", 1L))
            every { f.writeRepo.recordOrphanTaskTombstone(any(), any(), catUid, any(), any()) } answers {
                SyncTombstone(
                    uid = secondArg(),
                    entityType = SyncEntityType.TASK,
                    categoryUid = thirdArg(),
                    version = 1L,
                    deletedAtMs = arg(3),
                    purgedAfter = arg(4),
                    change = ChangeStamp("10", 2L),
                )
            }
            every { f.queryRepo.findTask(any(), taskUid) } returns sampleTask(taskUid, catUid)

            val secUpdate =
                """{"uid":"$secUid","entityType":"TASK_SECTION","operation":"UPSERT",""" +
                    """"baseVersion":1,"clientUpdatedAt":$nowMs,"patch":{"name":"Sec 2"}}"""
            val coercedTask =
                """{"uid":"$taskUid","entityType":"TASK","operation":"UPSERT","baseVersion":1,""" +
                    """"clientUpdatedAt":$nowMs,"patch":{"categoryUid":"$catUid","sectionUid":"$tombSecUid"}}"""
            val badSecTask =
                """{"uid":"$taskUid","entityType":"TASK","operation":"UPSERT","baseVersion":1,""" +
                    """"clientUpdatedAt":$nowMs,"patch":{"categoryUid":"$catUid","sectionUid":"$otherSecUid"}}"""
            val orphanSub =
                """{"uid":"${UUID.randomUUID()}","entityType":"TASK","operation":"UPSERT","baseVersion":0,""" +
                    """"clientUpdatedAt":$nowMs,"patch":{"title":"Orph","description":"","isCompleted":false,""" +
                    """"categoryUid":"$catUid","parentTaskUid":"$tombParentUid","periodicityInterval":1,""" +
                    """"rank":"a0","spawnEpoch":0}}"""

            val batch = listOf(secUpdate, coercedTask, badSecTask, orphanSub).joinToString(",")
            val res = f.service.push(principal, pushJson(batch))
            assertThat(res.results[0].status).isEqualTo(SyncPushOutcome.APPLIED)
            assertThat(res.results[1].status).isEqualTo(SyncPushOutcome.APPLIED)
            assertThat(
                res.results[1]
                    .record
                    ?.payload
                    ?.containsKey("sectionUid"),
            ).isFalse()
            assertThat(res.results[2].error?.code).isEqualTo(ErrorCode.VALIDATION_FAILED)
            assertThat(res.results[3].status).isEqualTo(SyncPushOutcome.TOMBSTONED)
            verify { f.writeRepo.recordOrphanTaskTombstone(any(), any(), catUid, any(), any()) }
            verify { f.metrics.recordSyncConflictResolved(SyncConstants.METRIC_STRATEGY_DELETE_WINS) }
        }

    @Test
    fun `delete mutation rejects non-null patch and negative baseVersion`() =
        runTest {
            val f = buildFixture()
            val taskUid = UUID.randomUUID()
            val withPatch =
                """{"uid":"$taskUid","entityType":"TASK","operation":"DELETE",""" +
                    """"clientUpdatedAt":$nowMs,"patch":{"title":"Nope"}}"""
            val negVersion =
                """{"uid":"$taskUid","entityType":"TASK","operation":"DELETE",""" +
                    """"baseVersion":-1,"clientUpdatedAt":$nowMs}"""

            val res = f.service.push(principal, pushJson("$withPatch,$negVersion"))
            assertThat(res.results[0].error?.code).isEqualTo(ErrorCode.VALIDATION_FAILED)
            assertThat(res.results[1].error?.code).isEqualTo(ErrorCode.VALIDATION_FAILED)
        }

    @Test
    fun `sparse upsert on missing section or task without categoryUid returns FORBIDDEN`() =
        runTest {
            val f = buildFixture()
            val secUpsert =
                """{"uid":"${UUID.randomUUID()}","entityType":"TASK_SECTION","operation":"UPSERT",""" +
                    """"baseVersion":1,"clientUpdatedAt":$nowMs,"patch":{"name":"Renamed"}}"""
            val taskUpsert =
                """{"uid":"${UUID.randomUUID()}","entityType":"TASK","operation":"UPSERT",""" +
                    """"baseVersion":1,"clientUpdatedAt":$nowMs,"patch":{"title":"Renamed"}}"""

            val res = f.service.push(principal, pushJson("$secUpsert,$taskUpsert"))
            assertThat(res.results.map { it.error?.code })
                .containsExactly(ErrorCode.FORBIDDEN, ErrorCode.FORBIDDEN)
                .inOrder()
        }

    @Test
    fun `cursor watermark treats consumed txid as valid and unconsumed txid as expired`() =
        runTest {
            val f = buildFixture()
            every { f.queryRepo.readPurgeWatermark(any()) } returns SyncPurgeWatermark("100", now - 1.days, 180)
            every { f.queryRepo.pullPage(any(), any()) } returns
                com.mandrecode.tempo.backend.features.sync.domain.model.SyncPullPage(
                    items = emptyList(),
                    memberships = emptyList(),
                    hasMore = false,
                    nextCursor = SyncCursorPayload(baseTxid = "100", baseSeq = Long.MAX_VALUE, issuedAtMs = nowMs),
                )

            val consumedPayload = SyncCursorPayload(baseTxid = "100", baseSeq = Long.MAX_VALUE, issuedAtMs = nowMs)
            val consumed = codec.encode(consumedPayload)
            val sameTxUnconsumed = codec.encode(SyncCursorPayload(baseTxid = "100", baseSeq = 0L, issuedAtMs = nowMs))
            val olderTx = codec.encode(SyncCursorPayload(baseTxid = "99", baseSeq = Long.MAX_VALUE, issuedAtMs = nowMs))

            f.service.pull(principal, consumed, 10, false)
            assertThrows<SyncCursorExpiredException> { f.service.pull(principal, sameTxUnconsumed, 10, false) }
            assertThrows<SyncCursorExpiredException> { f.service.pull(principal, olderTx, 10, false) }
        }

    @Test
    fun `delete on existing tombstone enforces role and records delete_wins metric`() =
        runTest {
            val f = buildFixture()
            val catUid = UUID.randomUUID()
            val taskUid = UUID.randomUUID()
            val tombstone = SyncTombstone(taskUid, SyncEntityType.TASK, catUid, 2L, nowMs, now, ChangeStamp("1", 1L))
            every { f.queryRepo.findTombstone(any(), taskUid, SyncEntityType.TASK) } returns tombstone
            every { f.memberships.findRole(any(), catUid) } returns CategoryRole.VIEWER

            val del = """{"uid":"$taskUid","entityType":"TASK","operation":"DELETE","clientUpdatedAt":$nowMs}"""
            val denied = f.service.push(principal, pushJson(del))
            assertThat(
                denied.results
                    .single()
                    .error
                    ?.code,
            ).isEqualTo(ErrorCode.FORBIDDEN)

            every { f.memberships.findRole(any(), catUid) } returns CategoryRole.EDITOR
            val allowed = f.service.push(principal, pushJson(del))
            assertThat(allowed.results.single().status).isEqualTo(SyncPushOutcome.TOMBSTONED)
            verify { f.metrics.recordSyncConflictResolved(SyncConstants.METRIC_STRATEGY_DELETE_WINS) }
        }

    private data class TestFixture(
        val service: SyncService,
        val memberships: CategoryMembershipRepository,
        val queryRepo: SyncQueryRepository,
        val writeRepo: SyncWriteRepository,
        val metrics: BackendMetrics,
    )
}
