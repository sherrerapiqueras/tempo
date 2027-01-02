package com.mandrecode.tempo.features.sharing.domain.usecase

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.domain.model.DEFAULT_INBOX_UID
import com.mandrecode.tempo.features.sharing.domain.model.CategoryInvite
import com.mandrecode.tempo.features.sharing.domain.model.CategoryInviteDefaults
import com.mandrecode.tempo.features.sharing.domain.model.CreatedCategoryInvite
import com.mandrecode.tempo.features.sharing.domain.model.InvitePreview
import com.mandrecode.tempo.features.sharing.domain.model.RedeemedCategoryInvite
import com.mandrecode.tempo.features.sharing.domain.model.ShareableRole
import com.mandrecode.tempo.features.sharing.domain.model.SharingError
import com.mandrecode.tempo.features.sharing.domain.model.SharingResult
import com.mandrecode.tempo.features.sharing.domain.repository.CategoryInviteRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Instant

class CategoryInviteUseCasesTest {
    private val repository = mockk<CategoryInviteRepository>()
    private val categoryUid = "550e8400-e29b-41d4-a716-446655440000"
    private val inviteId = "77777777-7777-4777-8777-777777777777"
    private val validToken = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789_-abcde"
    private val now = Instant.parse("2026-07-21T10:00:00Z")

    @Test
    fun givenDefaultCreateParams_whenInvoked_thenUsesSettledDefaultsAndGuardsInbox() =
        runTest {
            val useCase = CreateCategoryInviteUseCase(repository)
            val created =
                CreatedCategoryInvite(
                    invite = CategoryInvite(inviteId, categoryUid, ShareableRole.EDITOR, now, now, 1, 0),
                    token = validToken,
                    inviteUrl = "https://tempo.mandrecode.com/invite#$validToken",
                )
            assertThat(created.toString()).doesNotContain(validToken)
            assertThat(created.toString()).contains("[REDACTED]")

            coEvery {
                repository.createInvite(
                    categoryUid = categoryUid,
                    role = CategoryInviteDefaults.DEFAULT_ROLE,
                    expiresInSeconds = CategoryInviteDefaults.DEFAULT_EXPIRES_IN_SECONDS,
                    maxUses = CategoryInviteDefaults.DEFAULT_MAX_USES,
                )
            } returns SharingResult.Success(created)

            assertThat(useCase(categoryUid)).isEqualTo(SharingResult.Success(created))

            assertThat(useCase(DEFAULT_INBOX_UID))
                .isEqualTo(SharingResult.Failure(SharingError.InboxNotShareable))
            assertThat(useCase(categoryUid, expiresInSeconds = 10))
                .isEqualTo(SharingResult.Failure(SharingError.ValidationFailed("VALIDATION_FAILED")))
            assertThat(useCase(categoryUid, maxUses = 0))
                .isEqualTo(SharingResult.Failure(SharingError.ValidationFailed("VALIDATION_FAILED")))
            assertThat(useCase(categoryUid, maxUses = 1_001))
                .isEqualTo(SharingResult.Failure(SharingError.ValidationFailed("VALIDATION_FAILED")))
            coVerify(exactly = 0) { repository.createInvite(DEFAULT_INBOX_UID, any(), any(), any()) }
        }

    @Test
    fun givenListRevokePreviewRedeemUseCases_whenInvoked_thenGuardLocallyAndDelegate() =
        runTest {
            val list = ListCategoryInvitesUseCase(repository)
            val revoke = RevokeCategoryInviteUseCase(repository)
            val preview = PreviewCategoryInviteUseCase(repository)
            val redeem = RedeemCategoryInviteUseCase(repository)
            val parse = ParseInviteLinkUseCase()

            assertThat(list(DEFAULT_INBOX_UID)).isEqualTo(SharingResult.Failure(SharingError.InboxNotShareable))
            assertThat(revoke(DEFAULT_INBOX_UID, inviteId))
                .isEqualTo(SharingResult.Failure(SharingError.InboxNotShareable))
            assertThat(preview("   "))
                .isEqualTo(SharingResult.Failure(SharingError.ValidationFailed("INVALID_REQUEST")))
            assertThat(redeem("a".repeat(129)))
                .isEqualTo(SharingResult.Failure(SharingError.ValidationFailed("INVALID_REQUEST")))

            val expectedPreview = InvitePreview("Groceries", "#4CAF50", "cart", ShareableRole.EDITOR, now)
            val expectedRedeem = RedeemedCategoryInvite(categoryUid, "Groceries", ShareableRole.EDITOR, now)
            coEvery { repository.listInvites(categoryUid) } returns SharingResult.Success(emptyList())
            coEvery { repository.revokeInvite(categoryUid, inviteId) } returns SharingResult.Success(Unit)
            coEvery { repository.previewInvite(validToken) } returns SharingResult.Success(expectedPreview)
            coEvery { repository.redeemInvite(validToken) } returns SharingResult.Success(expectedRedeem)

            assertThat(list(categoryUid)).isEqualTo(SharingResult.Success(emptyList<CategoryInvite>()))
            assertThat(revoke(categoryUid, inviteId)).isEqualTo(SharingResult.Success(Unit))
            assertThat(preview(validToken)).isEqualTo(SharingResult.Success(expectedPreview))
            assertThat(redeem(validToken)).isEqualTo(SharingResult.Success(expectedRedeem))
            assertThat(parse("tempo://invite#$validToken", "tempo.mandrecode.com")).isEqualTo(validToken)
        }
}
