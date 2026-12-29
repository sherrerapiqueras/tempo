package com.mandrecode.tempo.backend.features.sync.application

import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncEntityType
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncItemRejection
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPushOutcome
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTombstone
import com.mandrecode.tempo.backend.features.sync.domain.repository.CategoryMembershipRepository
import com.mandrecode.tempo.backend.features.sync.domain.repository.SyncQueryRepository
import com.mandrecode.tempo.backend.features.sync.domain.repository.SyncWriteRepository
import com.mandrecode.tempo.backend.features.sync.domain.service.MergeContext
import com.mandrecode.tempo.backend.features.sync.domain.service.ParsedTaskPatch
import com.mandrecode.tempo.backend.features.sync.domain.service.SyncMergeEngine
import com.mandrecode.tempo.backend.features.sync.domain.service.SyncPatchValidator
import com.mandrecode.tempo.backend.features.sync.dto.SyncDtoMapper.toDto
import com.mandrecode.tempo.backend.features.sync.dto.SyncDtoMapper.toEnvelopeDto
import com.mandrecode.tempo.backend.features.sync.dto.SyncPushItemResultDto
import com.mandrecode.tempo.backend.features.sync.dto.SyncPushMutationDto
import java.util.UUID
import kotlin.time.Instant

internal object SyncMutationResults {
    const val FORBIDDEN_CATEGORY_DETAIL = "You do not have permission to modify this category."
    const val DELETED_CATEGORY_DETAIL = "The target category has been deleted."
    const val STALE_SERVER_VERSION_DETAIL = "baseVersion cannot exceed the server's current version."
    const val INBOX_DETAIL = "The default Inbox category cannot be shared or synced."

    fun tombstoned(
        mutation: SyncPushMutationDto,
        tombstone: SyncTombstone,
        strategies: MutableList<String>,
    ): SyncPushItemResultDto {
        strategies += SyncConstants.METRIC_STRATEGY_DELETE_WINS
        return SyncPushItemResultDto(
            uid = mutation.uid,
            entityType = mutation.entityType,
            status = SyncPushOutcome.TOMBSTONED,
            record = tombstone.toEnvelopeDto(),
        )
    }

    fun rejected(
        mutation: SyncPushMutationDto,
        code: ErrorCode,
        detail: String,
    ): SyncPushItemResultDto = rejectedFrom(mutation, SyncItemRejection(code = code, detail = detail))

    fun rejectedFrom(
        mutation: SyncPushMutationDto,
        rejection: SyncItemRejection,
    ): SyncPushItemResultDto =
        SyncPushItemResultDto(
            uid = mutation.uid,
            entityType = mutation.entityType,
            status = SyncPushOutcome.REJECTED,
            record = null,
            error = rejection.toDto(),
        )

    fun resolveExistingTombstone(
        memberships: CategoryMembershipRepository,
        scope: AccountTransactionScope,
        mutation: SyncPushMutationDto,
        tombstone: SyncTombstone,
        strategies: MutableList<String>,
    ): SyncPushItemResultDto {
        val role = memberships.findRole(scope, tombstone.categoryUid)
        val allowed =
            if (mutation.entityType == SyncEntityType.CATEGORY) {
                role?.canWriteCategory == true
            } else {
                role?.canWriteChildren == true
            }
        return if (allowed) {
            tombstoned(mutation, tombstone, strategies)
        } else {
            rejected(mutation, ErrorCode.FORBIDDEN, FORBIDDEN_CATEGORY_DETAIL)
        }
    }
}

internal sealed interface TaskLinkCheckResult {
    data class Ok(
        val sanitizedPatch: ParsedTaskPatch,
    ) : TaskLinkCheckResult

    data class ParentTombstoned(
        val tombstone: SyncTombstone,
    ) : TaskLinkCheckResult

    data class Rejected(
        val rejection: SyncItemRejection,
    ) : TaskLinkCheckResult
}

internal class SyncDeleteHandler(
    private val memberships: CategoryMembershipRepository,
    private val queryRepository: SyncQueryRepository,
    private val writeRepository: SyncWriteRepository,
) {
    fun process(
        scope: AccountTransactionScope,
        uid: UUID,
        mutation: SyncPushMutationDto,
        now: Instant,
        strategies: MutableList<String>,
    ): SyncPushItemResultDto {
        val invalidShape =
            when {
                mutation.patch != null -> {
                    "DELETE mutations must not include 'patch'."
                }

                mutation.baseVersion != null && mutation.baseVersion < 0L -> {
                    "Field 'baseVersion' must be non-negative."
                }

                else -> {
                    null
                }
            }
        if (invalidShape != null) {
            return SyncMutationResults.rejected(mutation, ErrorCode.VALIDATION_FAILED, invalidShape)
        }
        val maxFutureMs = now.toEpochMilliseconds() + SyncConstants.CLOCK_SKEW_TOLERANCE_MS
        val effectiveMs = minOf(mutation.clientUpdatedAt, maxFutureMs)
        val isInbox = mutation.entityType == SyncEntityType.CATEGORY && uid == SyncConstants.INBOX_CATEGORY_UID
        val existingTombstone =
            if (isInbox) null else queryRepository.findTombstone(scope, uid, mutation.entityType)
        return when {
            isInbox -> {
                SyncMutationResults.rejected(mutation, ErrorCode.INBOX_NOT_SHAREABLE, SyncMutationResults.INBOX_DETAIL)
            }

            existingTombstone != null -> {
                SyncMutationResults.resolveExistingTombstone(
                    memberships,
                    scope,
                    mutation,
                    existingTombstone,
                    strategies,
                )
            }

            mutation.entityType == SyncEntityType.CATEGORY -> {
                deleteCategory(scope, uid, mutation, effectiveMs, now)
            }

            mutation.entityType == SyncEntityType.TASK_SECTION -> {
                deleteSection(scope, uid, mutation, effectiveMs, now)
            }

            mutation.entityType == SyncEntityType.TASK -> {
                deleteTask(scope, uid, mutation, effectiveMs, now)
            }

            else -> {
                SyncMutationResults.rejected(mutation, ErrorCode.VALIDATION_FAILED, "Unsupported entity type.")
            }
        }
    }

    private fun deleteCategory(
        scope: AccountTransactionScope,
        uid: UUID,
        mutation: SyncPushMutationDto,
        effectiveMs: Long,
        now: Instant,
    ): SyncPushItemResultDto {
        val canWrite = memberships.findRole(scope, uid)?.canWriteCategory == true
        val category = if (canWrite) queryRepository.findCategory(scope, uid) else null
        return when {
            !canWrite -> {
                SyncMutationResults.rejected(
                    mutation,
                    ErrorCode.FORBIDDEN,
                    SyncMutationResults.FORBIDDEN_CATEGORY_DETAIL,
                )
            }

            category == null -> {
                SyncMutationResults.rejected(mutation, ErrorCode.NOT_FOUND, "Category not found.")
            }

            else -> {
                val tombstone = writeRepository.deleteCategoryWithCascade(scope, category, effectiveMs, now)
                SyncPushItemResultDto(
                    mutation.uid,
                    mutation.entityType,
                    SyncPushOutcome.TOMBSTONED,
                    tombstone.toEnvelopeDto(),
                )
            }
        }
    }

    private fun deleteSection(
        scope: AccountTransactionScope,
        uid: UUID,
        mutation: SyncPushMutationDto,
        effectiveMs: Long,
        now: Instant,
    ): SyncPushItemResultDto {
        val section = queryRepository.findSection(scope, uid)
        return if (section == null || memberships.findRole(scope, section.categoryUid)?.canWriteChildren != true) {
            SyncMutationResults.rejected(mutation, ErrorCode.FORBIDDEN, SyncMutationResults.FORBIDDEN_CATEGORY_DETAIL)
        } else {
            val tombstone = writeRepository.deleteSectionAndUnsectionTasks(scope, section, effectiveMs, now)
            SyncPushItemResultDto(
                mutation.uid,
                mutation.entityType,
                SyncPushOutcome.TOMBSTONED,
                tombstone.toEnvelopeDto(),
            )
        }
    }

    private fun deleteTask(
        scope: AccountTransactionScope,
        uid: UUID,
        mutation: SyncPushMutationDto,
        effectiveMs: Long,
        now: Instant,
    ): SyncPushItemResultDto {
        val task = queryRepository.findTask(scope, uid)
        return if (task == null || memberships.findRole(scope, task.placement.categoryUid)?.canWriteChildren != true) {
            SyncMutationResults.rejected(mutation, ErrorCode.FORBIDDEN, SyncMutationResults.FORBIDDEN_CATEGORY_DETAIL)
        } else {
            val tombstone = writeRepository.deleteTaskWithCascade(scope, task, effectiveMs, now)
            SyncPushItemResultDto(
                mutation.uid,
                mutation.entityType,
                SyncPushOutcome.TOMBSTONED,
                tombstone.toEnvelopeDto(),
            )
        }
    }
}

internal class SyncTaskLinkValidator(
    private val queryRepository: SyncQueryRepository,
    private val writeRepository: SyncWriteRepository,
) {
    fun validate(
        scope: AccountTransactionScope,
        taskUid: UUID,
        destCat: UUID,
        parsed: ParsedTaskPatch,
        current: com.mandrecode.tempo.backend.features.sync.domain.model.SyncTask?,
        ctx: MergeContext,
    ): TaskLinkCheckResult {
        val incomingParentWins = "parentTaskUid" in parsed.present && willFieldWin(current, "parentTaskUid", ctx)
        val effectiveParentUid = if (incomingParentWins) parsed.links.parentTaskUid else current?.parentTaskUid
        val incomingPlacementWins =
            parsed.placement != null && willFieldWin(current, SyncPatchValidator.GROUP_PLACEMENT, ctx)
        val effectiveDestCat = if (incomingPlacementWins) destCat else (current?.placement?.categoryUid ?: destCat)
        val parentResult =
            effectiveParentUid?.let { checkParentTaskLink(scope, taskUid, it, effectiveDestCat, current, ctx) }
        return when {
            parentResult != null -> parentResult
            incomingPlacementWins -> checkSectionLink(scope, effectiveDestCat, parsed)
            else -> TaskLinkCheckResult.Ok(parsed)
        }
    }

    private fun willFieldWin(
        current: com.mandrecode.tempo.backend.features.sync.domain.model.SyncTask?,
        fieldKey: String,
        ctx: MergeContext,
    ): Boolean =
        current == null ||
            ctx.baseVersion == current.sync.version ||
            SyncMergeEngine.shouldIncomingWin(
                existing = current.sync.fieldMeta[fieldKey],
                baseVersion = ctx.baseVersion,
                incomingEffectiveMs = ctx.effectiveUpdatedAtMs,
                incomingActorId = ctx.actorId,
            )

    private fun checkParentTaskLink(
        scope: AccountTransactionScope,
        taskUid: UUID,
        parentUid: UUID,
        destCat: UUID,
        current: com.mandrecode.tempo.backend.features.sync.domain.model.SyncTask?,
        ctx: MergeContext,
    ): TaskLinkCheckResult? {
        val parentTombstone = queryRepository.findTombstone(scope, parentUid, SyncEntityType.TASK)
        val parentTask = if (parentTombstone == null) queryRepository.findTask(scope, parentUid) else null
        return when {
            parentTombstone != null -> {
                val now = Instant.fromEpochMilliseconds(ctx.serverNowMs)
                val orphan =
                    if (current != null) {
                        writeRepository.deleteTaskWithCascade(scope, current, ctx.effectiveUpdatedAtMs, now)
                    } else {
                        writeRepository.recordOrphanTaskTombstone(
                            scope = scope,
                            uid = taskUid,
                            categoryUid = destCat,
                            deletedAtMs = ctx.effectiveUpdatedAtMs,
                            now = now,
                        )
                    }
                TaskLinkCheckResult.ParentTombstoned(orphan)
            }

            parentTask == null -> {
                TaskLinkCheckResult.Rejected(
                    SyncItemRejection(ErrorCode.VALIDATION_FAILED, "Referenced parentTaskUid does not exist."),
                )
            }

            parentTask.placement.categoryUid != destCat -> {
                TaskLinkCheckResult.Rejected(
                    SyncItemRejection(ErrorCode.VALIDATION_FAILED, "parentTaskUid must belong to the same category."),
                )
            }

            queryRepository.hasTaskCycle(scope, taskUid, parentUid) -> {
                TaskLinkCheckResult.Rejected(
                    SyncItemRejection(ErrorCode.VALIDATION_FAILED, "parentTaskUid creates a cycle."),
                )
            }

            else -> {
                null
            }
        }
    }

    private fun checkSectionLink(
        scope: AccountTransactionScope,
        destCat: UUID,
        parsed: ParsedTaskPatch,
    ): TaskLinkCheckResult {
        val placement = parsed.placement
        val sectionUid = placement?.sectionUid
        return if (placement == null || sectionUid == null) {
            TaskLinkCheckResult.Ok(parsed)
        } else {
            val sectionTombstone = queryRepository.findTombstone(scope, sectionUid, SyncEntityType.TASK_SECTION)
            val section = if (sectionTombstone == null) queryRepository.findSection(scope, sectionUid) else null
            when {
                sectionTombstone != null && sectionTombstone.categoryUid == destCat -> {
                    TaskLinkCheckResult.Ok(parsed.copy(placement = placement.copy(sectionUid = null)))
                }

                section == null -> {
                    TaskLinkCheckResult.Rejected(
                        SyncItemRejection(ErrorCode.VALIDATION_FAILED, "Referenced sectionUid does not exist."),
                    )
                }

                section.categoryUid != destCat -> {
                    TaskLinkCheckResult.Rejected(
                        SyncItemRejection(ErrorCode.VALIDATION_FAILED, "sectionUid must belong to the same category."),
                    )
                }

                else -> {
                    TaskLinkCheckResult.Ok(parsed)
                }
            }
        }
    }
}
