package com.mandrecode.tempo.features.backup.data.mapper

import com.mandrecode.tempo.core.domain.model.UNSET_TIMESTAMP
import com.mandrecode.tempo.core.domain.util.FractionalRank
import com.mandrecode.tempo.features.backup.data.model.FocusSessionBackupDto
import com.mandrecode.tempo.features.backup.data.model.TaskSectionBackupDto
import com.mandrecode.tempo.features.focus.domain.model.SavedSession
import com.mandrecode.tempo.features.tasks.domain.model.Category
import com.mandrecode.tempo.features.tasks.domain.model.TaskSection

internal fun categoryDenseSortOrders(categories: List<Category>): Map<Long, Int> =
    categories
        .sortedWith(compareBy<Category>({ !it.isDefault }, { it.rank }, { it.uid }, { it.id }))
        .mapIndexed { index, category -> category.id to index }
        .toMap()

internal fun <T> denseSortOrders(
    items: List<T>,
    rankOf: (T) -> String,
    uidOf: (T) -> String,
    idOf: (T) -> Long,
): Map<Long, Int> =
    items
        .sortedWith(compareBy(rankOf, uidOf, idOf))
        .mapIndexed { index, item -> idOf(item) to index }
        .toMap()

internal fun <T> resolveRanks(
    items: List<T>,
    rankOf: (T) -> String?,
    sortOrderOf: (T) -> Int,
    idOf: (T) -> Long,
): Map<Long, String> {
    if (items.isEmpty()) return emptyMap()
    val derived =
        items
            .sortedWith(compareBy(sortOrderOf, idOf))
            .zip(FractionalRank.generateNKeys(items.size))
            .associate { (item, rank) -> idOf(item) to rank }
    return items.associate { item ->
        val raw = rankOf(item)
        val chosen = if (raw != null && FractionalRank.isValid(raw)) raw else derived.getValue(idOf(item))
        idOf(item) to chosen
    }
}

internal fun TaskSection.toSectionDto(sortOrder: Int): TaskSectionBackupDto =
    TaskSectionBackupDto(
        id = id,
        categoryId = categoryId,
        name = name,
        sortOrder = sortOrder,
        rank = rank,
        uid = uid.ifEmpty { null },
        createdAt = createdAt.takeIf { it != UNSET_TIMESTAMP },
        updatedAt = updatedAt.takeIf { it != UNSET_TIMESTAMP },
    )

internal fun SavedSession.toFocusSessionDto(): FocusSessionBackupDto =
    FocusSessionBackupDto(
        id = id,
        title = title,
        focusMinutes = focusMinutes,
        breakMinutes = breakMinutes,
        rounds = rounds,
        lastUsedAt = lastUsedAt,
        uid = uid.ifEmpty { null },
        createdAt = createdAt.takeIf { it != UNSET_TIMESTAMP },
        updatedAt = updatedAt.takeIf { it != UNSET_TIMESTAMP },
    )
