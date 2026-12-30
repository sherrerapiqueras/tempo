package com.mandrecode.tempo.backend.features.sharing.application

import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.features.accounts.auth.AccountMergeParticipant
import com.mandrecode.tempo.backend.features.accounts.domain.AccountDeletionParticipant
import com.mandrecode.tempo.backend.features.accounts.domain.AccountExportBackupBuilder
import com.mandrecode.tempo.backend.features.accounts.domain.AccountExportContributor
import com.mandrecode.tempo.backend.features.sharing.domain.repository.SharingLifecycleRepository
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncCategory
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTask
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTaskSection
import com.mandrecode.tempo.backend.features.sync.domain.repository.CategoryMembershipRepository
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * Transfers ownership of multi-member categories, purges sole-member categories, and anonymizes
 * `actorId` references when an account is hard-deleted (`DELETE /v1/account`).
 */
class SharingAccountDeletionParticipant(
    private val lifecycleRepository: SharingLifecycleRepository,
) : AccountDeletionParticipant {
    override fun onAccountDeleting(scope: AccountTransactionScope) {
        lifecycleRepository.cleanupForDeletingAccount(scope)
    }
}

/**
 * Migrates shared-category memberships during a confirmed account merge, keeping the
 * highest-privilege role (`OWNER > EDITOR > VIEWER`) when both accounts share a category.
 */
class SharingAccountMergeParticipant(
    private val membershipRepository: CategoryMembershipRepository,
    private val lifecycleRepository: SharingLifecycleRepository,
) : AccountMergeParticipant {
    override fun hasCloudData(scope: AccountTransactionScope): Boolean =
        membershipRepository
            .listForAccount(scope)
            .isNotEmpty()

    override fun mergeInto(
        scope: AccountTransactionScope,
        targetAccountId: UUID,
    ) {
        lifecycleRepository.mergeMemberships(
            scope = scope,
            sourceAccountId = scope.accountId,
            targetAccountId = targetAccountId,
        )
    }
}

/**
 * Contributes authorized shared categories, sections, and tasks in `BACKUP_FORMAT.md` v2-compatible
 * JSON form to `GET /v1/account/export`.
 */
class SharingAccountExportContributor(
    private val lifecycleRepository: SharingLifecycleRepository,
) : AccountExportContributor {
    override fun contribute(
        scope: AccountTransactionScope,
        builder: AccountExportBackupBuilder,
    ) {
        val categories = lifecycleRepository.listExportCategories(scope)
        val categoryIds = categories.mapIndexed { index, cat -> cat.uid to (index + 1L) }.toMap()
        val sections = lifecycleRepository.listExportSections(scope).filter { it.categoryUid in categoryIds }
        val sectionIds = sections.mapIndexed { index, sec -> sec.uid to (index + 1L) }.toMap()
        val tasks = lifecycleRepository.listExportTasks(scope).filter { it.placement.categoryUid in categoryIds }
        val taskIds = tasks.mapIndexed { index, task -> task.uid to (index + 1L) }.toMap()

        categories.forEachIndexed { index, category ->
            builder.categories += category.toExportJson(id = index + 1L, sortOrder = index)
        }
        sections.forEachIndexed { index, section ->
            builder.taskSections +=
                section.toExportJson(
                    id = index + 1L,
                    categoryId = categoryIds.getValue(section.categoryUid),
                    sortOrder = index,
                )
        }
        tasks.forEachIndexed { index, task ->
            builder.tasks +=
                task.toExportJson(
                    id = index + 1L,
                    categoryId = categoryIds.getValue(task.placement.categoryUid),
                    sortOrder = index,
                    sectionIds = sectionIds,
                    taskIds = taskIds,
                )
        }
    }
}

private fun SyncCategory.toExportJson(
    id: Long,
    sortOrder: Int,
) = buildJsonObject {
    put("id", id)
    put("name", name)
    put("color", color?.let(::JsonPrimitive) ?: JsonNull)
    put("icon", icon?.let(::JsonPrimitive) ?: JsonNull)
    put("isDefault", false)
    put("sortOrder", sortOrder)
    put("rank", rank)
    put("sectionsEnabled", sectionsEnabled)
    put("uid", uid.toString())
    put("createdAt", sync.createdAtMs)
    put("updatedAt", sync.updatedAtMs)
}

private fun SyncTaskSection.toExportJson(
    id: Long,
    categoryId: Long,
    sortOrder: Int,
) = buildJsonObject {
    put("id", id)
    put("categoryId", categoryId)
    put("name", name)
    put("sortOrder", sortOrder)
    put("rank", rank)
    put("uid", uid.toString())
    put("createdAt", sync.createdAtMs)
    put("updatedAt", sync.updatedAtMs)
}

private fun SyncTask.toExportJson(
    id: Long,
    categoryId: Long,
    sortOrder: Int,
    sectionIds: Map<UUID, Long>,
    taskIds: Map<UUID, Long>,
) = buildJsonObject {
    put("id", id)
    put("title", title)
    put("description", description)
    put("isCompleted", completion.isCompleted)
    put("categoryId", categoryId)
    put("priority", scheduling.priority?.name?.let(::JsonPrimitive) ?: JsonNull)
    put("reminderDate", scheduling.reminderDate?.let(::JsonPrimitive) ?: JsonNull)
    put(
        "periodicity",
        scheduling.recurrence.periodicity
            ?.name
            ?.let(::JsonPrimitive) ?: JsonNull,
    )
    put("periodicityInterval", scheduling.recurrence.periodicityInterval)
    put(
        "repeatDays",
        scheduling.recurrence.repeatDays?.let { days -> JsonArray(days.map(::JsonPrimitive)) } ?: JsonNull,
    )
    put(
        "monthDayOption",
        scheduling.recurrence.monthDayOption
            ?.name
            ?.let(::JsonPrimitive) ?: JsonNull,
    )
    put("periodicityEndDate", scheduling.recurrence.periodicityEndDate?.let(::JsonPrimitive) ?: JsonNull)
    put("parentTaskId", parentTaskUid?.let(taskIds::get)?.let(::JsonPrimitive) ?: JsonNull)
    put("sortOrder", sortOrder)
    put("rank", rank)
    put("completedAt", completion.completedAt?.let(::JsonPrimitive) ?: JsonNull)
    put("nextInstanceId", scheduling.nextInstanceUid?.let(taskIds::get)?.let(::JsonPrimitive) ?: JsonNull)
    put("spawnEpoch", scheduling.spawnEpoch)
    put("sectionId", placement.sectionUid?.let(sectionIds::get)?.let(::JsonPrimitive) ?: JsonNull)
    put("uid", uid.toString())
    put("createdAt", sync.createdAtMs)
    put("updatedAt", sync.updatedAtMs)
}
