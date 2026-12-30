package com.mandrecode.tempo.features.tasks.domain.usecase

import com.mandrecode.tempo.core.domain.util.FractionalRank
import com.mandrecode.tempo.features.sharing.domain.repository.CategorySharingRepository
import com.mandrecode.tempo.features.tasks.domain.model.TaskSection
import com.mandrecode.tempo.features.tasks.domain.repository.TaskSectionRepository
import jakarta.inject.Inject

/**
 * Moves the section at [fromIndex] to [toIndex] within one category's [sections] (#61, #659),
 * updating only the moved section's fractional `rank` unless a collision or length guard triggers
 * a scoped rebalance.
 */
class ReorderTaskSectionsUseCase
    @Inject
    constructor(
        private val sectionRepository: TaskSectionRepository,
        private val categorySharingRepository: CategorySharingRepository,
    ) {
        suspend operator fun invoke(
            fromIndex: Int,
            toIndex: Int,
            sections: List<TaskSection>,
        ) {
            if (fromIndex !in sections.indices || toIndex !in sections.indices || fromIndex == toIndex) return
            val role = categorySharingRepository.getRoleForCategoryId(sections[fromIndex].categoryId)
            if (role != null && !role.canWriteChildren) return
            reorderAllowedSections(fromIndex, toIndex, sections)
        }

        private suspend fun reorderAllowedSections(
            fromIndex: Int,
            toIndex: Int,
            sections: List<TaskSection>,
        ) {
            val reordered = sections.toMutableList()
            val moved = reordered.removeAt(fromIndex)
            reordered.add(toIndex, moved)

            val prevRank = reordered.getOrNull(toIndex - 1)?.rank
            val nextRank = reordered.getOrNull(toIndex + 1)?.rank
            val midpoint = FractionalRank.tryBetweenOrNull(prevRank, nextRank)

            if (midpoint != null) {
                if (moved.rank != midpoint) {
                    sectionRepository.updateRank(moved.id, midpoint)
                }
                return
            }

            val rebalanced = FractionalRank.generateNKeys(reordered.size)
            val updates =
                buildMap {
                    reordered.forEachIndexed { index, section ->
                        val newRank = rebalanced[index]
                        if (section.rank != newRank) put(section.id, newRank)
                    }
                }
            if (updates.isNotEmpty()) {
                sectionRepository.updateRanks(updates)
            }
        }
    }
