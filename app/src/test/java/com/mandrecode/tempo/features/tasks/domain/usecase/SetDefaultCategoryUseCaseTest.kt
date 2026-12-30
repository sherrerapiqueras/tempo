package com.mandrecode.tempo.features.tasks.domain.usecase

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.features.sharing.domain.model.CategoryRole
import com.mandrecode.tempo.features.sharing.domain.repository.CategorySharingRepository
import com.mandrecode.tempo.features.tasks.domain.repository.CategoryRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test

class SetDefaultCategoryUseCaseTest {
    private lateinit var useCase: SetDefaultCategoryUseCase
    private lateinit var categoryRepository: CategoryRepository
    private lateinit var categorySharingRepository: CategorySharingRepository

    @Before
    fun setup() {
        categoryRepository = mockk(relaxed = true)
        categorySharingRepository = mockk(relaxed = true)
        coEvery { categorySharingRepository.getRoleForCategoryId(any()) } returns null
        useCase = SetDefaultCategoryUseCase(categoryRepository, categorySharingRepository)
    }

    @Test
    fun `delegates to repository setDefaultCategory`() =
        runTest {
            assertThat(useCase(5L)).isTrue()

            coVerifyOrder {
                categoryRepository.setDefaultCategory(5L)
            }
        }

    @Test
    fun `viewer cannot set shared category as default`() =
        runTest {
            coEvery { categorySharingRepository.getRoleForCategoryId(5L) } returns CategoryRole.VIEWER

            assertThat(useCase(5L)).isFalse()

            coVerify(exactly = 0) { categoryRepository.setDefaultCategory(any()) }
        }

    @Test
    fun `editor can set shared category as default`() =
        runTest {
            coEvery { categorySharingRepository.getRoleForCategoryId(5L) } returns CategoryRole.EDITOR

            assertThat(useCase(5L)).isTrue()

            coVerify(exactly = 1) { categoryRepository.setDefaultCategory(5L) }
        }
}
