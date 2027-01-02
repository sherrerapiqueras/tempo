package com.mandrecode.tempo.features.sharing.data.repository

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.domain.model.DEFAULT_INBOX_UID
import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.repository.CloudAuthenticatedExecutor
import com.mandrecode.tempo.features.sharing.data.remote.CategoryInviteCreatedResponseDto
import com.mandrecode.tempo.features.sharing.data.remote.CategoryInviteDto
import com.mandrecode.tempo.features.sharing.data.remote.CategoryInviteListResponseDto
import com.mandrecode.tempo.features.sharing.data.remote.InviteApiClient
import com.mandrecode.tempo.features.sharing.data.remote.InvitePreviewResponseDto
import com.mandrecode.tempo.features.sharing.data.remote.InviteRedeemResponseDto
import com.mandrecode.tempo.features.sharing.domain.model.ShareableRole
import com.mandrecode.tempo.features.sharing.domain.model.SharingError
import com.mandrecode.tempo.features.sharing.domain.model.SharingResult
import com.mandrecode.tempo.features.sync.domain.repository.SyncScheduler
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Test

class CategoryInviteRepositoryImplTest {
    private val apiClient = mockk<InviteApiClient>()
    private val authenticatedExecutor = mockk<CloudAuthenticatedExecutor>()
    private val syncScheduler = mockk<SyncScheduler>(relaxed = true)
    private val categoryUid = "550e8400-e29b-41d4-a716-446655440000"
    private val inviteId = "77777777-7777-4777-8777-777777777777"
    private val token = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789_-abcde"

    private fun repo(enabled: Boolean = true): CategoryInviteRepositoryImpl =
        CategoryInviteRepositoryImpl(
            apiClient = apiClient,
            authenticatedExecutor = authenticatedExecutor,
            featureFlags = FeatureFlags.of(FeatureFlag.CLOUD_ACCOUNT to enabled),
            syncScheduler = syncScheduler,
        )

    @Test
    fun givenFeatureFlagDisabled_whenAnyMethodCalled_thenReturnsDisabledWithoutNetwork() =
        runTest {
            val disabled = repo(enabled = false)
            assertThat(disabled.createInvite(categoryUid, ShareableRole.EDITOR, 604_800, 1))
                .isEqualTo(SharingResult.Failure(SharingError.Disabled))
            assertThat(disabled.listInvites(categoryUid))
                .isEqualTo(SharingResult.Failure(SharingError.Disabled))
            assertThat(disabled.revokeInvite(categoryUid, inviteId))
                .isEqualTo(SharingResult.Failure(SharingError.Disabled))
            assertThat(disabled.previewInvite(token))
                .isEqualTo(SharingResult.Failure(SharingError.Disabled))
            assertThat(disabled.redeemInvite(token))
                .isEqualTo(SharingResult.Failure(SharingError.Disabled))
            coVerify(exactly = 0) { apiClient.previewInvite(any()) }
            coVerify(exactly = 0) { authenticatedExecutor.executeAuthenticated<Any>(any()) }
        }

    @Test
    fun givenFeatureFlagEnabled_whenPreviewCalled_thenRunsUnauthenticated() =
        runTest {
            val dto =
                InvitePreviewResponseDto("Groceries", "#4CAF50", "cart", "EDITOR", "2026-07-28T10:00:00Z")
            coEvery { apiClient.previewInvite(any()) } returns SharingResult.Success(dto)

            val result = repo().previewInvite(token)
            assertThat(result).isInstanceOf(SharingResult.Success::class.java)
            coVerify(exactly = 0) { authenticatedExecutor.executeAuthenticated<Any>(any()) }
        }

    @Test
    fun givenRedeemSucceeds_whenCalled_thenTriggersForegroundSyncAndPeriodicSchedule() =
        runTest {
            coEvery { authenticatedExecutor.executeAuthenticated<Any>(any()) } coAnswers {
                val block = firstArg<suspend (String) -> CloudResult<Any>>()
                block("access-token")
            }
            coEvery { apiClient.redeemInvite("access-token", any()) } returns
                SharingResult.Success(
                    InviteRedeemResponseDto(categoryUid, "Groceries", "EDITOR", "2026-07-21T10:05:00Z"),
                )

            val result = repo().redeemInvite(token)
            assertThat(result).isInstanceOf(SharingResult.Success::class.java)
            verify(exactly = 1) { syncScheduler.schedulePeriodicIfActive() }
            verify(exactly = 1) { syncScheduler.requestImmediateSync() }
        }

    @Test
    fun givenCreateListRevoke_whenCalled_thenGuardInboxAndDelegate() =
        runTest {
            coEvery { authenticatedExecutor.executeAuthenticated<Any>(any()) } coAnswers {
                val block = firstArg<suspend (String) -> CloudResult<Any>>()
                block("access-token")
            }
            val inviteDto =
                CategoryInviteDto(inviteId, categoryUid, "EDITOR", "2026-07-21T10:00:00Z", "2026-07-28T10:00:00Z", 1, 0)
            coEvery { apiClient.createInvite("access-token", categoryUid, any()) } returns
                SharingResult.Success(
                    CategoryInviteCreatedResponseDto(inviteDto, token, "https://tempo.mandrecode.com/invite#$token"),
                )
            coEvery { apiClient.listInvites("access-token", categoryUid) } returns
                SharingResult.Success(CategoryInviteListResponseDto(categoryUid, listOf(inviteDto)))
            coEvery { apiClient.revokeInvite("access-token", categoryUid, inviteId) } returns
                SharingResult.Success(Unit)

            val r = repo()
            assertThat(r.createInvite(DEFAULT_INBOX_UID, ShareableRole.EDITOR, 604_800, 1))
                .isEqualTo(SharingResult.Failure(SharingError.InboxNotShareable))
            assertThat(r.listInvites(DEFAULT_INBOX_UID))
                .isEqualTo(SharingResult.Failure(SharingError.InboxNotShareable))
            assertThat(r.revokeInvite(DEFAULT_INBOX_UID, inviteId))
                .isEqualTo(SharingResult.Failure(SharingError.InboxNotShareable))
            assertThat(r.createInvite(categoryUid, ShareableRole.EDITOR, 604_800, 1))
                .isInstanceOf(SharingResult.Success::class.java)
            assertThat(r.listInvites(categoryUid)).isInstanceOf(SharingResult.Success::class.java)
            assertThat(r.revokeInvite(categoryUid, inviteId)).isEqualTo(SharingResult.Success(Unit))
        }

    @Test
    fun givenMalformedWireRoleOrTimestamp_whenMapped_thenReturns502WithoutSyncSideEffects() =
        runTest {
            coEvery { apiClient.previewInvite(any()) } returns
                SharingResult.Success(
                    InvitePreviewResponseDto("Groceries", "#4CAF50", "cart", "ADMIN", "2026-07-28T10:00:00Z"),
                )
            assertThat(repo().previewInvite(token))
                .isEqualTo(SharingResult.Failure(SharingError.ServerError(502, retryable = false)))

            coEvery { authenticatedExecutor.executeAuthenticated<Any>(any()) } coAnswers {
                val block = firstArg<suspend (String) -> CloudResult<Any>>()
                block("access-token")
            }
            coEvery { apiClient.redeemInvite("access-token", any()) } returns
                SharingResult.Success(
                    InviteRedeemResponseDto(categoryUid, "Groceries", "EDITOR", "not-an-instant"),
                )
            assertThat(repo().redeemInvite(token))
                .isEqualTo(SharingResult.Failure(SharingError.ServerError(502, retryable = false)))
            verify(exactly = 0) { syncScheduler.schedulePeriodicIfActive() }
            verify(exactly = 0) { syncScheduler.requestImmediateSync() }
        }

    @Test
    fun givenInnerFailuresAndCloudErrors_whenExecuted_thenMapsAllErrorBranches() =
        runTest {
            var innerRevokeResult: CloudResult<Any>? = null
            coEvery { authenticatedExecutor.executeAuthenticated<Any>(any()) } coAnswers {
                val block = firstArg<suspend (String) -> CloudResult<Any>>()
                val result = block("access-token")
                innerRevokeResult = result
                result
            }
            coEvery { apiClient.revokeInvite("access-token", categoryUid, inviteId) } returns
                SharingResult.Failure(SharingError.SessionRevoked)
            assertThat(repo().revokeInvite(categoryUid, inviteId))
                .isEqualTo(SharingResult.Failure(SharingError.SessionRevoked))
            assertThat(innerRevokeResult).isEqualTo(CloudResult.Failure(CloudError.SessionRevoked))

            coEvery { apiClient.listInvites("access-token", categoryUid) } returns
                SharingResult.Failure(SharingError.NotFound)
            assertThat(repo().listInvites(categoryUid))
                .isEqualTo(SharingResult.Failure(SharingError.NotFound))

            val cases =
                listOf(
                    CloudError.Disabled to SharingError.Disabled,
                    CloudError.NotSignedIn to SharingError.NotSignedIn,
                    CloudError.SessionRevoked to SharingError.SessionRevoked,
                    CloudError.NetworkError to SharingError.NetworkError,
                    CloudError.RateLimited(15) to SharingError.RateLimited(15),
                    CloudError.ServerError(503, "UNAVAILABLE") to
                        SharingError.ServerError(503, "UNAVAILABLE", retryable = true),
                    CloudError.ServerError(400, "BAD") to
                        SharingError.ServerError(400, "BAD", retryable = false),
                    CloudError.InvalidRequest to SharingError.NetworkError,
                )
            cases.forEach { (cloudError, expected) ->
                coEvery { authenticatedExecutor.executeAuthenticated<Any>(any()) } returns
                    CloudResult.Failure(cloudError)
                assertThat(repo().listInvites(categoryUid)).isEqualTo(SharingResult.Failure(expected))
            }

            coEvery { apiClient.previewInvite(any()) } returns
                SharingResult.Success(
                    InvitePreviewResponseDto("Groceries", "#4CAF50", "cart", "VIEWER", "2026-07-28T10:00:00Z"),
                )
            val viewerPreview = repo().previewInvite(token) as SharingResult.Success
            assertThat(viewerPreview.data.role).isEqualTo(ShareableRole.VIEWER)
        }
}
