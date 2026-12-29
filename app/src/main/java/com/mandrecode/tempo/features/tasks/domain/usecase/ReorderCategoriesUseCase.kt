package com.mandrecode.tempo.features.tasks.domain.usecase

import com.mandrecode.tempo.core.domain.util.FractionalRank
import com.mandrecode.tempo.features.tasks.domain.model.Category
import com.mandrecode.tempo.features.tasks.domain.repository.CategoryRepository
import jakarta.inject.Inject

/**
 * Moves the category at [fromIndex] to [toIndex] using fractional indexing so only the moved
 * category is written (1 `pending_changes` entry) unless a collision or length guard triggers a
 * scoped rebalance (#659).
 */
class ReorderCategoriesUseCase
    @Inject
    constructor(
        private val categoryRepository: CategoryRepository,
    ) {
        suspend operator fun invoke(
            fromIndex: Int,
            toIndex: Int,
            categories: List<Category>,
        ) {
            if (fromIndex !in categories.indices || toIndex !in categories.indices || fromIndex == toIndex) return

            val reordered = categories.toMutableList()
            val moved = reordered.removeAt(fromIndex)
            reordered.add(toIndex, moved)

            val prevRank = reordered.getOrNull(toIndex - 1)?.rank
            val nextRank = reordered.getOrNull(toIndex + 1)?.rank
            val midpoint = FractionalRank.tryBetweenOrNull(prevRank, nextRank)

            if (midpoint != null) {
                if (moved.rank != midpoint) {
                    categoryRepository.updateCategory(moved.copy(rank = midpoint))
                }
                return
            }

            val rebalanced = FractionalRank.generateNKeys(reordered.size)
            val toUpdate =
                reordered.mapIndexedNotNull { index, category ->
                    val newRank = rebalanced[index]
                    category.copy(rank = newRank).takeIf { category.rank != newRank }
                }
            if (toUpdate.isNotEmpty()) {
                categoryRepository.updateCategories(toUpdate)
            }
        }
    }
