package com.mandrecode.tempo.core.data.preferences

import com.mandrecode.tempo.features.tasks.presentation.model.SortOption

/**
 * Persists per-screen UI state for the Tasks screen.
 *
 * High-value view-state such as sorting and completed-section
 * expansion survives navigation, process death, and cold start.
 * Per-category sort options are stored so each category remembers
 * its own preference independently.
 */
interface TasksScreenPreferencesRepository {
    /** Returns the persisted [SortOption] for the given category, or the default. */
    fun getSortOption(categoryId: Long): SortOption

    /** Persists the [SortOption] for the given category. */
    fun setSortOption(
        categoryId: Long,
        sortOption: SortOption,
    )

    /** Returns the persisted completed-section expansion state. */
    fun getShowCompletedTasks(): Boolean

    /** Persists the completed-section expansion state. */
    fun setShowCompletedTasks(show: Boolean)

    /** Returns the persisted selected category ID, or the default (Inbox). */
    fun getSelectedCategoryId(): Long

    /** Persists the selected category ID. */
    fun setSelectedCategoryId(categoryId: Long)

    /** Ids of the task sections (#61) the user collapsed. Device-local; never backed up. */
    fun getCollapsedSectionIds(): Set<Long>

    /** Remembers whether [sectionId] is collapsed; expanding (or deleting) it drops the id. */
    fun setSectionCollapsed(
        sectionId: Long,
        collapsed: Boolean,
    )

    /** Forgets collapsed ids that are not in [existingIds]: sections gone with a category or an import. */
    fun pruneCollapsedSections(existingIds: Set<Long>)

    /** Returns whether the top-level task editor metadata block opens expanded (default true). */
    fun isTaskSheetMetadataExpanded(): Boolean

    /** Persists the user's expanded/collapsed preference for the task editor metadata block. */
    fun setTaskSheetMetadataExpanded(expanded: Boolean)
}
