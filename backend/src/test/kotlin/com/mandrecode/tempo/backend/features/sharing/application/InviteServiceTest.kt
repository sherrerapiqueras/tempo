package com.mandrecode.tempo.backend.features.sharing.application

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.core.db.DatabaseClient
import com.mandrecode.tempo.backend.core.db.SystemTransactionScope
import com.mandrecode.tempo.backend.core.http.ApiException
import com.mandrecode.tempo.backend.core.http.ConflictException
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.ForbiddenException
import com.mandrecode.tempo.backend.core.http.InvalidRequestException
import com.mandrecode.tempo.backend.core.http.NotFoundException
import com.mandrecode.tempo.backend.core.http.UnauthorizedException
import com.mandrecode.tempo.backend.core.http.ValidationException
import com.mandrecode.tempo.backend.features.accounts.auth.DevicePrincipal
import com.mandrecode.tempo.backend.features.accounts.domain.model.Device
import com.mandrecode.tempo.backend.features.accounts.domain.repository.DeviceRepository
import com.mandrecode.tempo.backend.features.sharing.domain.model.CategoryInvite
import com.mandrecode.tempo.backend.features.sharing.domain.model.CreateInviteOutcome
import com.mandrecode.tempo.backend.features.sharing.domain.model.InvitePreview
import com.mandrecode.tempo.backend.features.sharing.domain.model.ListInvitesResult
import com.mandrecode.tempo.backend.features.sharing.domain.model.RedeemInviteResult
import com.mandrecode.tempo.backend.features.sharing.domain.model.RedeemedCategoryInvite
import com.mandrecode.tempo.backend.features.sharing.domain.model.RevokeInviteOutcome
import com.mandrecode.tempo.backend.features.sharing.domain.model.ShareableRole
import com.mandrecode.tempo.backend.features.sharing.domain.repository.InviteRepository
import com.mandrecode.tempo.backend.features.sharing.domain.service.InviteTokenCodec
import com.mandrecode.tempo.backend.features.sharing.dto.CreateCategoryInviteRequestDto
import com.mandrecode.tempo.backend.features.sharing.dto.InviteTokenRequestDto
import com.mandrecode.tempo.backend.features.sync.domain.model.CategoryRole
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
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

class InviteServiceTest {
    private val config = AppConfig.localDefaults()
    private val tokenCodec = InviteTokenCodec(config.authTokenPepper)
    private val fixedNow = Instant.parse("2026-07-21T10:00:00Z")
    private val accountId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val deviceId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val categoryUid = UUID.fromString("550e8400-e29b-41d4-a716-446655440000")
    private val inviteId = UUID.fromString("77777777-7777-4777-8777-777777777777")
    private val principal = DevicePrincipal(accountId = accountId, deviceId = deviceId)

    private lateinit var databaseClient: DatabaseClient
    private lateinit var devices: DeviceRepository
    private lateinit var inviteRepository: InviteRepository
    private lateinit var accountScope: AccountTransactionScope
    private lateinit var systemScope: SystemTransactionScope
    private lateinit var service: InviteService

    @BeforeEach
    fun setUp() {
        databaseClient = mockk()
        devices = mockk()
        inviteRepository = mockk()
        accountScope = mockk(relaxed = true)
        systemScope = mockk(relaxed = true)
        coEvery { databaseClient.inAccountTransaction<Any?>(any(), any()) } coAnswers {
            val block = secondArg<AccountTransactionScope.() -> Any?>()
            accountScope.block()
        }
        coEvery { databaseClient.inAccountTransaction<Any?>(any(), any(), any()) } coAnswers {
            val block = thirdArg<AccountTransactionScope.() -> Any?>()
            accountScope.block()
        }
        coEvery { databaseClient.inSystemTransaction<Any?>(any()) } coAnswers {
            val block = firstArg<SystemTransactionScope.() -> Any?>()
            systemScope.block()
        }
        every { devices.findById(accountScope, deviceId) } returns mockk<Device>()
        service =
            InviteService(
                stores = InviteStores(databaseClient, devices, inviteRepository),
                tokenCodec = tokenCodec,
                inviteBaseUrl = "https://tempo.mandrecode.com",
                clock = { fixedNow },
                uuidGenerator = { inviteId },
            )
    }

    @Test
    fun `createInvite checks active device before Inbox rejection and validates parameters`() =
        runTest {
            every { devices.findById(accountScope, deviceId) } returns null
            assertThrows<UnauthorizedException> {
                service.createInvite(
                    principal,
                    SyncConstants.INBOX_CATEGORY_UID,
                    CreateCategoryInviteRequestDto(role = "EDITOR"),
                )
            }

            every { devices.findById(accountScope, deviceId) } returns mockk<Device>()
            val inboxEx =
                assertThrows<ApiException> {
                    service.createInvite(
                        principal,
                        SyncConstants.INBOX_CATEGORY_UID,
                        CreateCategoryInviteRequestDto(role = "EDITOR"),
                    )
                }
            assertThat(inboxEx.errorCode).isEqualTo(ErrorCode.INBOX_NOT_SHAREABLE)

            val validationEx =
                assertThrows<ValidationException> {
                    service.createInvite(
                        principal,
                        categoryUid,
                        CreateCategoryInviteRequestDto(role = "OWNER", expiresInSeconds = 10, maxUses = 0),
                    )
                }
            assertThat(validationEx.errors?.map { it.field })
                .containsExactly("role", "expiresInSeconds", "maxUses")
        }

    @Test
    fun `createInvite returns created DTO with fragment URL and maps failures`() =
        runTest {
            every { inviteRepository.createInvite(accountScope, any()) } returns CreateInviteOutcome.CREATED
            val created =
                service.createInvite(
                    principal,
                    categoryUid,
                    CreateCategoryInviteRequestDto(role = "VIEWER", expiresInSeconds = 3600, maxUses = 5),
                )
            assertThat(created.invite.inviteId).isEqualTo(inviteId.toString())
            assertThat(created.invite.role).isEqualTo(ShareableRole.VIEWER)
            assertThat(created.invite.maxUses).isEqualTo(5)
            assertThat(created.invite.useCount).isEqualTo(0)
            assertThat(created.inviteUrl).isEqualTo("https://tempo.mandrecode.com/invite#${created.token}")

            every { inviteRepository.createInvite(accountScope, any()) } returns CreateInviteOutcome.FORBIDDEN
            assertThrows<ForbiddenException> {
                service.createInvite(principal, categoryUid, CreateCategoryInviteRequestDto(role = "EDITOR"))
            }

            every { inviteRepository.createInvite(accountScope, any()) } returns CreateInviteOutcome.NOT_FOUND
            assertThrows<NotFoundException> {
                service.createInvite(principal, categoryUid, CreateCategoryInviteRequestDto(role = "EDITOR"))
            }

            every { inviteRepository.createInvite(accountScope, any()) } returns CreateInviteOutcome.INBOX_FORBIDDEN
            val ex =
                assertThrows<ApiException> {
                    service.createInvite(principal, categoryUid, CreateCategoryInviteRequestDto(role = "EDITOR"))
                }
            assertThat(ex.errorCode).isEqualTo(ErrorCode.INBOX_NOT_SHAREABLE)
        }

    @Test
    fun `listInvites and revokeInvite map outcomes accurately`() =
        runTest {
            val domainInvite =
                CategoryInvite(
                    inviteId = inviteId,
                    categoryUid = categoryUid,
                    role = ShareableRole.EDITOR,
                    createdAt = fixedNow,
                    expiresAt = Instant.parse("2026-07-28T10:00:00Z"),
                    maxUses = 1,
                    useCount = 0,
                )
            every { inviteRepository.listActiveInvites(accountScope, categoryUid, fixedNow) } returns
                ListInvitesResult.Success(listOf(domainInvite))
            val listed = service.listInvites(principal, categoryUid)
            assertThat(listed.categoryUid).isEqualTo(categoryUid.toString())
            assertThat(listed.invites).hasSize(1)

            every { inviteRepository.listActiveInvites(accountScope, categoryUid, fixedNow) } returns
                ListInvitesResult.NotFound
            assertThrows<NotFoundException> { service.listInvites(principal, categoryUid) }

            every { inviteRepository.listActiveInvites(accountScope, categoryUid, fixedNow) } returns
                ListInvitesResult.Forbidden
            assertThrows<ForbiddenException> { service.listInvites(principal, categoryUid) }

            every { inviteRepository.revokeInvite(accountScope, categoryUid, inviteId, fixedNow) } returns
                RevokeInviteOutcome.REVOKED
            service.revokeInvite(principal, categoryUid, inviteId)

            every { inviteRepository.revokeInvite(accountScope, categoryUid, inviteId, fixedNow) } returns
                RevokeInviteOutcome.INVITE_NOT_FOUND
            assertThrows<NotFoundException> { service.revokeInvite(principal, categoryUid, inviteId) }

            every { inviteRepository.revokeInvite(accountScope, categoryUid, inviteId, fixedNow) } returns
                RevokeInviteOutcome.FORBIDDEN
            assertThrows<ForbiddenException> { service.revokeInvite(principal, categoryUid, inviteId) }

            every { inviteRepository.revokeInvite(accountScope, categoryUid, inviteId, fixedNow) } returns
                RevokeInviteOutcome.NOT_FOUND
            assertThrows<NotFoundException> { service.revokeInvite(principal, categoryUid, inviteId) }
        }

    @Test
    fun `previewInvite validates token syntax without querying DB and returns display metadata`() =
        runTest {
            assertThrows<InvalidRequestException> { service.previewInvite(InviteTokenRequestDto("")) }
            assertThrows<InvalidRequestException> { service.previewInvite(InviteTokenRequestDto("a".repeat(129))) }

            assertThrows<NotFoundException> { service.previewInvite(InviteTokenRequestDto("   ")) }
            assertThrows<NotFoundException> { service.previewInvite(InviteTokenRequestDto("short")) }
            verify(exactly = 0) { inviteRepository.previewInvite(any(), any(), any()) }

            val validToken = tokenCodec.generateToken()
            val hash = tokenCodec.hashToken(validToken)
            every { inviteRepository.previewInvite(systemScope, hash, fixedNow) } returns
                InvitePreview("Groceries", "#4CAF50", "cart", ShareableRole.EDITOR, fixedNow)
            val preview = service.previewInvite(InviteTokenRequestDto(validToken))
            assertThat(preview.categoryName).isEqualTo("Groceries")
            assertThat(preview.role).isEqualTo(ShareableRole.EDITOR)

            every { inviteRepository.previewInvite(systemScope, hash, fixedNow) } returns null
            assertThrows<NotFoundException> { service.previewInvite(InviteTokenRequestDto(validToken)) }
        }

    @Test
    fun `redeemInvite checks active device before token lookup and maps outcomes`() =
        runTest {
            val validToken = tokenCodec.generateToken()
            val hash = tokenCodec.hashToken(validToken)

            every { devices.findById(accountScope, deviceId) } returns null
            assertThrows<UnauthorizedException> {
                service.redeemInvite(principal, InviteTokenRequestDto("bad"))
            }
            verify(exactly = 0) { inviteRepository.redeemInvite(any(), any(), any()) }

            every { devices.findById(accountScope, deviceId) } returns mockk<Device>()
            assertThrows<NotFoundException> {
                service.redeemInvite(principal, InviteTokenRequestDto("bad"))
            }

            every { inviteRepository.redeemInvite(accountScope, hash, fixedNow) } returns
                RedeemInviteResult.Redeemed(
                    RedeemedCategoryInvite(categoryUid, "Groceries", CategoryRole.EDITOR, fixedNow),
                )
            val redeemed = service.redeemInvite(principal, InviteTokenRequestDto(validToken))
            assertThat(redeemed.categoryUid).isEqualTo(categoryUid.toString())
            assertThat(redeemed.role).isEqualTo(ShareableRole.EDITOR)

            every { inviteRepository.redeemInvite(accountScope, hash, fixedNow) } returns
                RedeemInviteResult.AlreadyMember
            assertThrows<ConflictException> { service.redeemInvite(principal, InviteTokenRequestDto(validToken)) }

            every { inviteRepository.redeemInvite(accountScope, hash, fixedNow) } returns
                RedeemInviteResult.InvalidOrInactive
            assertThrows<NotFoundException> { service.redeemInvite(principal, InviteTokenRequestDto(validToken)) }
        }
}
