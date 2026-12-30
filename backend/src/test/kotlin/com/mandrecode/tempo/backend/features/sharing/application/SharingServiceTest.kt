package com.mandrecode.tempo.backend.features.sharing.application

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.core.db.DatabaseClient
import com.mandrecode.tempo.backend.core.http.ApiException
import com.mandrecode.tempo.backend.core.http.ConflictException
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.ForbiddenException
import com.mandrecode.tempo.backend.core.http.NotFoundException
import com.mandrecode.tempo.backend.core.http.UnauthorizedException
import com.mandrecode.tempo.backend.core.http.ValidationException
import com.mandrecode.tempo.backend.features.accounts.auth.DevicePrincipal
import com.mandrecode.tempo.backend.features.accounts.domain.model.Device
import com.mandrecode.tempo.backend.features.accounts.domain.repository.DeviceRepository
import com.mandrecode.tempo.backend.features.sharing.domain.model.CategoryMember
import com.mandrecode.tempo.backend.features.sharing.domain.model.ClaimOwnerOutcome
import com.mandrecode.tempo.backend.features.sharing.domain.model.LeaveOutcome
import com.mandrecode.tempo.backend.features.sharing.domain.model.MemberUpdateResult
import com.mandrecode.tempo.backend.features.sharing.domain.model.RemoveMemberOutcome
import com.mandrecode.tempo.backend.features.sharing.domain.model.ShareableRole
import com.mandrecode.tempo.backend.features.sharing.domain.model.UnshareOutcome
import com.mandrecode.tempo.backend.features.sharing.domain.repository.SharingRepository
import com.mandrecode.tempo.backend.features.sharing.dto.ShareCategoryRequestDto
import com.mandrecode.tempo.backend.features.sharing.dto.UpdateMemberRoleRequestDto
import com.mandrecode.tempo.backend.features.sync.domain.model.CategoryRole
import com.mandrecode.tempo.backend.features.sync.domain.model.ChangeStamp
import com.mandrecode.tempo.backend.features.sync.domain.model.RowSyncState
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncCategory
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
import com.mandrecode.tempo.backend.features.sync.domain.repository.SyncWriteRepository
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID
import kotlin.time.Instant

class SharingServiceTest {
    private val accountId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val otherAccountId = UUID.fromString("33333333-3333-4333-8333-333333333333")
    private val deviceId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val categoryUid = UUID.fromString("550e8400-e29b-41d4-a716-446655440000")
    private val principal = DevicePrincipal(accountId = accountId, deviceId = deviceId)
    private val fixedNow = Instant.parse("2026-07-21T10:00:00Z")

    private val databaseClient = mockk<DatabaseClient>()
    private val scope = mockk<AccountTransactionScope>(relaxed = true)
    private val devices = mockk<DeviceRepository>()
    private val sharingRepository = mockk<SharingRepository>(relaxed = true)
    private val syncWriteRepository = mockk<SyncWriteRepository>()
    private lateinit var service: SharingService

    @BeforeEach
    fun setUp() {
        coEvery { databaseClient.inAccountTransaction<Any?>(any(), any()) } coAnswers {
            val block = secondArg<AccountTransactionScope.() -> Any?>()
            scope.block()
        }
        coEvery { databaseClient.inAccountTransaction<Any?>(any(), any(), any()) } coAnswers {
            val block = thirdArg<AccountTransactionScope.() -> Any?>()
            scope.block()
        }
        every { devices.findById(scope, deviceId) } returns
            Device(
                id = deviceId,
                accountId = accountId,
                refreshTokenHash = "hash",
                lastSeenAt = fixedNow,
                createdAt = fixedNow,
                updatedAt = fixedNow,
            )
        every { syncWriteRepository.allocateChangeStamp(scope) } returns ChangeStamp("100", 1L)
        service =
            SharingService(
                stores = SharingStores(databaseClient, devices, sharingRepository, syncWriteRepository),
                clock = { fixedNow },
            )
    }

    @Test
    fun `shareCategory rejects default Inbox with INBOX_NOT_SHAREABLE`() =
        runTest {
            val ex =
                assertThrows<ApiException> {
                    service.shareCategory(
                        principal = principal,
                        categoryUid = SyncConstants.INBOX_CATEGORY_UID,
                        request = ShareCategoryRequestDto(name = "Inbox"),
                    )
                }
            assertThat(ex.errorCode).isEqualTo(ErrorCode.INBOX_NOT_SHAREABLE)
            verify(exactly = 0) { sharingRepository.claimOwnerIfUnowned(any(), any(), any()) }
        }

    @Test
    fun `shareCategory validates blank name, long metadata, and invalid rank`() =
        runTest {
            val ex =
                assertThrows<ValidationException> {
                    service.shareCategory(
                        principal = principal,
                        categoryUid = categoryUid,
                        request =
                            ShareCategoryRequestDto(
                                name = "   ",
                                color = "x".repeat(65),
                                icon = "y".repeat(65),
                                rank = "bad rank",
                            ),
                    )
                }
            assertThat(ex.errors?.map { it.field }).containsExactly("name", "color", "icon", "rank")
        }

    @Test
    fun `shareCategory rejects revoked device with 401`() =
        runTest {
            every { devices.findById(scope, deviceId) } returns null
            assertThrows<UnauthorizedException> {
                service.shareCategory(principal, categoryUid, ShareCategoryRequestDto(name = "Groceries"))
            }
        }

    @Test
    fun `shareCategory creates shared category and returns summary when claimed`() =
        runTest {
            every { sharingRepository.claimOwnerIfUnowned(scope, categoryUid, fixedNow) } returns
                ClaimOwnerOutcome.CLAIMED

            val result =
                service.shareCategory(
                    principal = principal,
                    categoryUid = categoryUid,
                    request =
                        ShareCategoryRequestDto(
                            name = "  Groceries  ",
                            color = "#4CAF50",
                            icon = "cart",
                            sectionsEnabled = true,
                            rank = "a1",
                            createdAt = 1_700_000_000_000L,
                        ),
                )

            assertThat(result.categoryUid).isEqualTo(categoryUid.toString())
            assertThat(result.name).isEqualTo("Groceries")
            assertThat(result.role).isEqualTo(CategoryRole.OWNER)
            assertThat(result.version).isEqualTo(1L)
            assertThat(result.rank).isEqualTo("a1")
            assertThat(result.memberCount).isEqualTo(1)
            verify(exactly = 1) { sharingRepository.insertSharedCategory(scope, any()) }
        }

    @Test
    fun `shareCategory is idempotent when caller already owns category`() =
        runTest {
            val existing =
                SyncCategory(
                    uid = categoryUid,
                    name = "Groceries",
                    color = "#4CAF50",
                    icon = "cart",
                    sectionsEnabled = true,
                    rank = "a2",
                    sync =
                        RowSyncState(
                            version = 4L,
                            createdAtMs = 1_700_000_000_000L,
                            updatedAtMs = 1_700_000_001_000L,
                            fieldMeta = emptyMap(),
                            change = ChangeStamp("10", 5L),
                        ),
                )
            every { sharingRepository.claimOwnerIfUnowned(scope, categoryUid, fixedNow) } returns
                ClaimOwnerOutcome.ALREADY_OWNER
            every { sharingRepository.findSharedCategory(scope, categoryUid) } returns existing
            every { sharingRepository.listMembers(scope, categoryUid) } returns
                listOf(
                    CategoryMember(accountId, CategoryRole.OWNER, Instant.parse("2026-07-20T09:00:00Z")),
                    CategoryMember(otherAccountId, CategoryRole.EDITOR, fixedNow),
                    CategoryMember(UUID.randomUUID(), CategoryRole.VIEWER, fixedNow),
                )

            val result = service.shareCategory(principal, categoryUid, ShareCategoryRequestDto(name = "Ignored"))
            assertThat(result.version).isEqualTo(4L)
            assertThat(result.memberCount).isEqualTo(3)
            assertThat(result.name).isEqualTo("Groceries")
            assertThat(result.sharedAt).isEqualTo("2026-07-20T09:00:00Z")
            verify(exactly = 0) { sharingRepository.insertSharedCategory(any(), any()) }
        }

    @Test
    fun `shareCategory maps OWNED_BY_OTHER to 403 and TOMBSTONED to 422`() =
        runTest {
            every { sharingRepository.claimOwnerIfUnowned(scope, categoryUid, fixedNow) } returns
                ClaimOwnerOutcome.OWNED_BY_OTHER
            assertThrows<ForbiddenException> {
                service.shareCategory(principal, categoryUid, ShareCategoryRequestDto(name = "Shared"))
            }

            every { sharingRepository.claimOwnerIfUnowned(scope, categoryUid, fixedNow) } returns
                ClaimOwnerOutcome.TOMBSTONED
            assertThrows<ValidationException> {
                service.shareCategory(principal, categoryUid, ShareCategoryRequestDto(name = "Shared"))
            }
        }

    @Test
    fun `unshareCategory maps outcomes properly`() =
        runTest {
            every { sharingRepository.unshareCategory(scope, categoryUid) } returns UnshareOutcome.UNSHARED
            service.unshareCategory(principal, categoryUid)

            every { sharingRepository.unshareCategory(scope, categoryUid) } returns UnshareOutcome.NOT_FOUND
            assertThrows<NotFoundException> { service.unshareCategory(principal, categoryUid) }

            every { sharingRepository.unshareCategory(scope, categoryUid) } returns UnshareOutcome.FORBIDDEN
            assertThrows<ForbiddenException> { service.unshareCategory(principal, categoryUid) }
        }

    @Test
    fun `listMembers marks caller isCurrent and throws 404 for non-member`() =
        runTest {
            every { sharingRepository.listMembers(scope, categoryUid) } returns
                listOf(
                    CategoryMember(accountId, CategoryRole.OWNER, fixedNow),
                    CategoryMember(otherAccountId, CategoryRole.EDITOR, fixedNow),
                )
            val result = service.listMembers(principal, categoryUid)
            assertThat(result.members.map { it.isCurrent }).containsExactly(true, false).inOrder()

            every { sharingRepository.listMembers(scope, categoryUid) } returns null
            assertThrows<NotFoundException> { service.listMembers(principal, categoryUid) }
        }

    @Test
    fun `updateMemberRole validates role and maps repository outcomes`() =
        runTest {
            assertThrows<ValidationException> {
                service.updateMemberRole(principal, categoryUid, otherAccountId, UpdateMemberRoleRequestDto("OWNER"))
            }

            every {
                sharingRepository.updateMemberRole(scope, categoryUid, otherAccountId, ShareableRole.VIEWER)
            } returns MemberUpdateResult.Updated(CategoryMember(otherAccountId, CategoryRole.VIEWER, fixedNow))
            val updated =
                service.updateMemberRole(principal, categoryUid, otherAccountId, UpdateMemberRoleRequestDto("VIEWER"))
            assertThat(updated.role).isEqualTo(CategoryRole.VIEWER)
            assertThat(updated.isCurrent).isFalse()

            every {
                sharingRepository.updateMemberRole(scope, categoryUid, otherAccountId, ShareableRole.VIEWER)
            } returns MemberUpdateResult.Forbidden
            assertThrows<ForbiddenException> {
                service.updateMemberRole(principal, categoryUid, otherAccountId, UpdateMemberRoleRequestDto("VIEWER"))
            }

            every {
                sharingRepository.updateMemberRole(scope, categoryUid, otherAccountId, ShareableRole.VIEWER)
            } returns MemberUpdateResult.CannotModifyOwner
            assertThrows<ForbiddenException> {
                service.updateMemberRole(principal, categoryUid, otherAccountId, UpdateMemberRoleRequestDto("VIEWER"))
            }

            every {
                sharingRepository.updateMemberRole(scope, categoryUid, otherAccountId, ShareableRole.VIEWER)
            } returns MemberUpdateResult.NotFound
            assertThrows<NotFoundException> {
                service.updateMemberRole(principal, categoryUid, otherAccountId, UpdateMemberRoleRequestDto("VIEWER"))
            }

            every {
                sharingRepository.updateMemberRole(scope, categoryUid, otherAccountId, ShareableRole.VIEWER)
            } returns MemberUpdateResult.TargetNotFound
            assertThrows<NotFoundException> {
                service.updateMemberRole(principal, categoryUid, otherAccountId, UpdateMemberRoleRequestDto("VIEWER"))
            }
        }

    @Test
    fun `removeMember and leaveCategory map all outcomes`() =
        runTest {
            every { sharingRepository.removeMember(scope, categoryUid, otherAccountId) } returns
                RemoveMemberOutcome.REMOVED
            service.removeMember(principal, categoryUid, otherAccountId)

            every { sharingRepository.removeMember(scope, categoryUid, otherAccountId) } returns
                RemoveMemberOutcome.FORBIDDEN
            assertThrows<ForbiddenException> { service.removeMember(principal, categoryUid, otherAccountId) }

            every { sharingRepository.removeMember(scope, categoryUid, otherAccountId) } returns
                RemoveMemberOutcome.NOT_FOUND
            assertThrows<NotFoundException> { service.removeMember(principal, categoryUid, otherAccountId) }

            every { sharingRepository.removeMember(scope, categoryUid, otherAccountId) } returns
                RemoveMemberOutcome.TARGET_NOT_FOUND
            assertThrows<NotFoundException> { service.removeMember(principal, categoryUid, otherAccountId) }

            every { sharingRepository.removeMember(scope, categoryUid, accountId) } returns
                RemoveMemberOutcome.CANNOT_REMOVE_OWNER
            assertThrows<ConflictException> { service.removeMember(principal, categoryUid, accountId) }

            every { sharingRepository.leaveCategory(scope, categoryUid) } returns LeaveOutcome.LEFT
            service.leaveCategory(principal, categoryUid)

            every { sharingRepository.leaveCategory(scope, categoryUid) } returns LeaveOutcome.NOT_FOUND
            assertThrows<NotFoundException> { service.leaveCategory(principal, categoryUid) }

            every { sharingRepository.leaveCategory(scope, categoryUid) } returns LeaveOutcome.OWNER_CANNOT_LEAVE
            assertThrows<ConflictException> { service.leaveCategory(principal, categoryUid) }
        }
}
