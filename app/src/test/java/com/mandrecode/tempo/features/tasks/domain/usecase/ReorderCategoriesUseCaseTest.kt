package com.mandrecode.tempo.features.tasks.domain.usecase

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.features.tasks.domain.model.Category
import com.mandrecode.tempo.features.tasks.domain.repository.CategoryRepository
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test

class ReorderCategoriesUseCaseTest {
    private lateinit var useCase: ReorderCategoriesUseCase
    private lateinit var categoryRepository: CategoryRepository

    @Before
    fun setup() {
        categoryRepository = mockk(relaxed = true)
        useCase = ReorderCategoriesUseCase(categoryRepository)
    }

    @Test
    fun `reorder updates only the moved category with a midpoint rank`() =
        runTest {
            val categories =
                listOf(
                    Category(id = 1L, name = "A", rank = "a0"),
                    Category(id = 2L, name = "B", rank = "a1"),
                    Category(id = 3L, name = "C", rank = "a2"),
                )

            useCase(fromIndex = 0, toIndex = 2, categories = categories)

            val slot = slot<Category>()
            coVerify(exactly = 1) { categoryRepository.updateCategory(capture(slot)) }
            coVerify(exactly = 0) { categoryRepository.updateCategories(any()) }
            assertThat(slot.captured.id).isEqualTo(1L)
            assertThat(slot.captured.rank).isGreaterThan("a2")
        }

    @Test
    fun `reorder rebalances on colliding ranks`() =
        runTest {
            val categories =
                listOf(
                    Category(id = 1L, name = "A", rank = "a0"),
                    Category(id = 2L, name = "B", rank = "a0"),
                    Category(id = 3L, name = "C", rank = "a0"),
                )

            useCase(fromIndex = 2, toIndex = 1, categories = categories)

            val slot = slot<List<Category>>()
            coVerify(exactly = 0) { categoryRepository.updateCategory(any()) }
            coVerify(exactly = 1) { categoryRepository.updateCategories(capture(slot)) }
            assertThat(slot.captured.map { it.rank }).hasSize(2)
        }

    @Test
    fun `no update when same position`() =
        runTest {
            val categories =
                listOf(
                    Category(id = 1L, name = "A", rank = "a0"),
                    Category(id = 2L, name = "B", rank = "a1"),
                )

            useCase(fromIndex = 0, toIndex = 0, categories = categories)

            coVerify(exactly = 0) { categoryRepository.updateCategory(any()) }
            coVerify(exactly = 0) { categoryRepository.updateCategories(any()) }
        }
}
