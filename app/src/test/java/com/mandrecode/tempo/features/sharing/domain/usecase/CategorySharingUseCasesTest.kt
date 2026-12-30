package com.mandrecode.tempo.features.sharing.domain.usecase

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.domain.model.DEFAULT_INBOX_UID
import com.mandrecode.tempo.features.sharing.domain.model.CategoryRole
import com.mandrecode.tempo.features.sharing.domain.model.ShareableRole
import com.mandrecode.tempo.features.sharing.domain.model.SharingError
import com.mandrecode.tempo.features.sharing.domain.model.SharingResult
import com.mandrecode.tempo.features.sharing.domain.repository.CategorySharingRepository
import com.mandrecode.tempo.features.tasks.domain.model.Category
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Test

class CategorySharingUseCasesTest {
    private val repository = mockk<CategorySharingRepository>(relaxed = true)

    @Test
    fun shareCategory_rejectsInboxLocally() =
        runTest {
            val useCase = ShareCategoryUseCase(repository)
            val result = useCase(Category(id = -1L, name = "Inbox", uid = DEFAULT_INBOX_UID))
            assertThat(result).isEqualTo(SharingResult.Failure(SharingError.InboxNotShareable))
            coVerify(exactly = 0) { repository.shareCategory(any()) }
        }

    @Test
    fun roleCapabilities_matchPermissionMatrix() {
        assertThat(CategoryRole.OWNER.canEditCategory).isTrue()
        assertThat(CategoryRole.OWNER.canDeleteCategory).isTrue()
        assertThat(CategoryRole.OWNER.canManageMembers).isTrue()
        assertThat(CategoryRole.OWNER.canWriteChildren).isTrue()
        assertThat(CategoryRole.OWNER.canSetAsDefault).isTrue()

        assertThat(CategoryRole.EDITOR.canEditCategory).isFalse()
        assertThat(CategoryRole.EDITOR.canDeleteCategory).isFalse()
        assertThat(CategoryRole.EDITOR.canManageMembers).isFalse()
        assertThat(CategoryRole.EDITOR.canWriteChildren).isTrue()
        assertThat(CategoryRole.EDITOR.canSetAsDefault).isTrue()

        assertThat(CategoryRole.VIEWER.canEditCategory).isFalse()
        assertThat(CategoryRole.VIEWER.canDeleteCategory).isFalse()
        assertThat(CategoryRole.VIEWER.canManageMembers).isFalse()
        assertThat(CategoryRole.VIEWER.canWriteChildren).isFalse()
        assertThat(CategoryRole.VIEWER.canSetAsDefault).isFalse()
    }

    @Test
    fun delegates_passArgumentsToRepository() =
        runTest {
            coEvery { repository.unshareCategory("cat-1") } returns SharingResult.Success(Unit)
            coEvery { repository.removeMember("cat-1", "acc-2") } returns SharingResult.Success(Unit)
            coEvery { repository.leaveCategory("cat-1") } returns SharingResult.Success(Unit)

            assertThat(UnshareCategoryUseCase(repository)("cat-1")).isEqualTo(SharingResult.Success(Unit))
            assertThat(RemoveCategoryMemberUseCase(repository)("cat-1", "acc-2"))
                .isEqualTo(SharingResult.Success(Unit))
            assertThat(LeaveSharedCategoryUseCase(repository)("cat-1")).isEqualTo(SharingResult.Success(Unit))
            UpdateCategoryMemberRoleUseCase(repository)("cat-1", "acc-2", ShareableRole.VIEWER)
            ListCategoryMembersUseCase(repository)("cat-1")
            GetCategoryRoleUseCase(repository).byUid("cat-1")
            GetCategoryRoleUseCase(repository).byId(1L)
            ObserveCategoryRolesUseCase(repository)()

            coVerify { repository.updateMemberRole("cat-1", "acc-2", ShareableRole.VIEWER) }
            coVerify { repository.listMembers("cat-1") }
            coVerify { repository.getRoleForCategoryUid("cat-1") }
            coVerify { repository.getRoleForCategoryId(1L) }
            coVerify { repository.observeCategoryRoles() }
        }
}
