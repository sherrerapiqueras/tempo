package com.mandrecode.tempo.backend.features.sync.application

import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncEntityType
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncItemRejection
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPushOperation
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPushOutcome
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTask
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTaskSection
import com.mandrecode.tempo.backend.features.sync.domain.repository.CategoryMembershipRepository
import com.mandrecode.tempo.backend.features.sync.domain.repository.ScopeRemovalCommand
import com.mandrecode.tempo.backend.features.sync.domain.repository.SyncQueryRepository
import com.mandrecode.tempo.backend.features.sync.domain.repository.SyncWriteRepository
import com.mandrecode.tempo.backend.features.sync.domain.service.MergeContext
import com.mandrecode.tempo.backend.features.sync.domain.service.ParsedSectionPatch
import com.mandrecode.tempo.backend.features.sync.domain.service.ParsedTaskPatch
import com.mandrecode.tempo.backend.features.sync.domain.service.PatchValidationResult
import com.mandrecode.tempo.backend.features.sync.domain.service.SyncMergeEngine
import com.mandrecode.tempo.backend.features.sync.domain.service.SyncPatchValidator
import com.mandrecode.tempo.backend.features.sync.dto.SyncDtoMapper.toEnvelopeDto
import com.mandrecode.tempo.backend.features.sync.dto.SyncPushItemResultDto
import com.mandrecode.tempo.backend.features.sync.dto.SyncPushMutationDto
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.UUID
import kotlin.time.Instant

/**
 * Per-item processor for `POST /v1/sync/push` delegating link validation to [SyncTaskLinkValidator]
 * and deletions/cascades to [SyncDeleteHandler].
 */
internal class SyncMutationProcessor(
    private val memberships: CategoryMembershipRepository,
    private val queryRepository: SyncQueryRepository,
    private val writeRepository: SyncWriteRepository,
) {
    private val deleteHandler = SyncDeleteHandler(memberships, queryRepository, writeRepository)
    private val taskLinkValidator = SyncTaskLinkValidator(queryRepository, writeRepository)

    fun collectCategoryUids(
        scope: AccountTransactionScope,
        mutations: List<SyncPushMutationDto>,
    ): Set<UUID> =
        buildSet {
            mutations.forEach { mutation ->
                val uid = SyncPatchValidator.parseUuid(mutation.uid) ?: return@forEach
                when (mutation.entityType) {
                    SyncEntityType.CATEGORY -> {
                        add(uid)
                    }

                    SyncEntityType.TASK_SECTION -> {
                        extractPatchCategoryUid(mutation.patch)?.let(::add)
                        queryRepository.findSection(scope, uid)?.categoryUid?.let(::add)
                    }

                    SyncEntityType.TASK -> {
                        extractPatchCategoryUid(mutation.patch)?.let(::add)
                        queryRepository
                            .findTask(scope, uid)
                            ?.placement
                            ?.categoryUid
                            ?.let(::add)
                    }

                    else -> {
                        // Deferred entity types are rejected per item without locking.
                    }
                }
            }
        }

    fun process(
        scope: AccountTransactionScope,
        actorId: String,
        mutation: SyncPushMutationDto,
        now: Instant,
        strategies: MutableList<String>,
    ): SyncPushItemResultDto {
        val uid = SyncPatchValidator.parseUuid(mutation.uid)
        return when {
            !mutation.entityType.isSupportedInV2 -> {
                SyncMutationResults.rejected(
                    mutation,
                    ErrorCode.VALIDATION_FAILED,
                    "Entity type '${mutation.entityType.name}' is not enabled in milestone 2.0.",
                )
            }

            uid == null -> {
                SyncMutationResults.rejected(mutation, ErrorCode.VALIDATION_FAILED, "Field 'uid' must be a valid UUID.")
            }

            mutation.operation == SyncPushOperation.UPSERT -> {
                processUpsert(scope, actorId, uid, mutation, now, strategies)
            }

            else -> {
                deleteHandler.process(scope, uid, mutation, now, strategies)
            }
        }
    }

    private fun processUpsert(
        scope: AccountTransactionScope,
        actorId: String,
        uid: UUID,
        mutation: SyncPushMutationDto,
        now: Instant,
        strategies: MutableList<String>,
    ): SyncPushItemResultDto {
        val baseVersion = mutation.baseVersion
        val patch = mutation.patch
        return if (baseVersion == null || baseVersion < 0L || patch == null) {
            SyncMutationResults.rejected(
                mutation,
                ErrorCode.VALIDATION_FAILED,
                "UPSERT mutations require non-negative 'baseVersion' and 'patch' object.",
            )
        } else {
            val ctx =
                MergeContext(
                    baseVersion = baseVersion,
                    clientUpdatedAtMs = mutation.clientUpdatedAt,
                    serverNowMs = now.toEpochMilliseconds(),
                    actorId = actorId,
                    nextChange = writeRepository.allocateChangeStamp(scope),
                )
            when (mutation.entityType) {
                SyncEntityType.CATEGORY -> upsertCategory(scope, uid, mutation, patch, ctx, strategies)
                SyncEntityType.TASK_SECTION -> upsertSection(scope, uid, mutation, patch, ctx, strategies)
                SyncEntityType.TASK -> upsertTask(scope, uid, mutation, patch, ctx, strategies)
                else -> SyncMutationResults.rejected(mutation, ErrorCode.VALIDATION_FAILED, "Unsupported entity type.")
            }
        }
    }

    private fun upsertCategory(
        scope: AccountTransactionScope,
        uid: UUID,
        mutation: SyncPushMutationDto,
        rawPatch: JsonObject,
        ctx: MergeContext,
        strategies: MutableList<String>,
    ): SyncPushItemResultDto {
        val isInbox = uid == SyncConstants.INBOX_CATEGORY_UID
        val tombstone = if (isInbox) null else queryRepository.findTombstone(scope, uid, SyncEntityType.CATEGORY)
        val current =
            if (!isInbox && tombstone == null && memberships.findRole(scope, uid)?.canWriteCategory == true) {
                queryRepository.findCategory(scope, uid)
            } else {
                null
            }
        return when {
            isInbox -> {
                SyncMutationResults.rejected(mutation, ErrorCode.INBOX_NOT_SHAREABLE, SyncMutationResults.INBOX_DETAIL)
            }

            tombstone != null -> {
                SyncMutationResults.resolveExistingTombstone(memberships, scope, mutation, tombstone, strategies)
            }

            current == null -> {
                SyncMutationResults.rejected(
                    mutation,
                    ErrorCode.FORBIDDEN,
                    SyncMutationResults.FORBIDDEN_CATEGORY_DETAIL,
                )
            }

            ctx.baseVersion > current.sync.version -> {
                SyncMutationResults.rejected(
                    mutation,
                    ErrorCode.CONFLICT,
                    SyncMutationResults.STALE_SERVER_VERSION_DETAIL,
                )
            }

            else -> {
                applyValidatedCategory(writeRepository, scope, uid, mutation, current, rawPatch, ctx, strategies)
            }
        }
    }

    private fun upsertSection(
        scope: AccountTransactionScope,
        uid: UUID,
        mutation: SyncPushMutationDto,
        rawPatch: JsonObject,
        ctx: MergeContext,
        strategies: MutableList<String>,
    ): SyncPushItemResultDto {
        val tombstone = queryRepository.findTombstone(scope, uid, SyncEntityType.TASK_SECTION)
        return if (tombstone != null) {
            SyncMutationResults.resolveExistingTombstone(memberships, scope, mutation, tombstone, strategies)
        } else {
            val current = queryRepository.findSection(scope, uid)
            val isCreate = ctx.baseVersion == 0L
            when (val res = SyncPatchValidator.validateSectionPatch(rawPatch, isCreate = isCreate)) {
                is PatchValidationResult.Invalid -> {
                    SyncMutationResults.rejectedFrom(mutation, res.rejection)
                }

                is PatchValidationResult.Valid -> {
                    commitSectionUpsert(scope, uid, mutation, current, res.patch, ctx, strategies)
                }
            }
        }
    }

    private fun commitSectionUpsert(
        scope: AccountTransactionScope,
        uid: UUID,
        mutation: SyncPushMutationDto,
        current: SyncTaskSection?,
        patch: ParsedSectionPatch,
        ctx: MergeContext,
        strategies: MutableList<String>,
    ): SyncPushItemResultDto {
        val destCat = patch.categoryUid ?: checkNotNull(current).categoryUid
        val rejection =
            evaluateSectionRejection(
                memberships = memberships,
                queryRepository = queryRepository,
                scope = scope,
                current = current,
                destCat = destCat,
                patch = patch,
                baseVersion = ctx.baseVersion,
            )
        return when {
            rejection != null -> {
                SyncMutationResults.rejectedFrom(mutation, rejection)
            }

            current == null -> {
                val created = SyncMergeEngine.createSection(uid, patch, ctx)
                writeRepository.upsertSection(scope, created, isNew = true)
                SyncPushItemResultDto(
                    mutation.uid,
                    mutation.entityType,
                    SyncPushOutcome.APPLIED,
                    created.toEnvelopeDto(),
                )
            }

            else -> {
                val merged = SyncMergeEngine.mergeSection(current, patch, ctx)
                strategies += merged.conflictStrategies
                if (merged.mutated) writeRepository.upsertSection(scope, merged.value, isNew = false)
                SyncPushItemResultDto(mutation.uid, mutation.entityType, merged.outcome, merged.value.toEnvelopeDto())
            }
        }
    }

    private fun upsertTask(
        scope: AccountTransactionScope,
        uid: UUID,
        mutation: SyncPushMutationDto,
        rawPatch: JsonObject,
        ctx: MergeContext,
        strategies: MutableList<String>,
    ): SyncPushItemResultDto {
        val tombstone = queryRepository.findTombstone(scope, uid, SyncEntityType.TASK)
        return if (tombstone != null) {
            SyncMutationResults.resolveExistingTombstone(memberships, scope, mutation, tombstone, strategies)
        } else {
            val current = queryRepository.findTask(scope, uid)
            val isCreate = ctx.baseVersion == 0L
            when (val res = SyncPatchValidator.validateTaskPatch(uid, rawPatch, isCreate = isCreate)) {
                is PatchValidationResult.Invalid -> {
                    SyncMutationResults.rejectedFrom(mutation, res.rejection)
                }

                is PatchValidationResult.Valid -> {
                    authorizeAndCommitTask(scope, uid, mutation, current, res.patch, ctx, strategies)
                }
            }
        }
    }

    private fun authorizeAndCommitTask(
        scope: AccountTransactionScope,
        uid: UUID,
        mutation: SyncPushMutationDto,
        current: SyncTask?,
        parsed: ParsedTaskPatch,
        ctx: MergeContext,
        strategies: MutableList<String>,
    ): SyncPushItemResultDto {
        val destCat = parsed.placement?.categoryUid ?: current?.placement?.categoryUid
        val authError =
            evaluateTaskAuthorization(
                memberships = memberships,
                queryRepository = queryRepository,
                scope = scope,
                current = current,
                destCat = destCat,
                baseVersion = ctx.baseVersion,
            )
        return if (authError != null) {
            SyncMutationResults.rejectedFrom(mutation, authError)
        } else {
            when (val linkCheck = taskLinkValidator.validate(scope, uid, checkNotNull(destCat), parsed, current, ctx)) {
                is TaskLinkCheckResult.Rejected -> {
                    SyncMutationResults.rejectedFrom(mutation, linkCheck.rejection)
                }

                is TaskLinkCheckResult.ParentTombstoned -> {
                    SyncMutationResults.tombstoned(mutation, linkCheck.tombstone, strategies)
                }

                is TaskLinkCheckResult.Ok -> {
                    commitTaskUpsert(scope, uid, mutation, current, linkCheck.sanitizedPatch, ctx, strategies)
                }
            }
        }
    }

    private fun commitTaskUpsert(
        scope: AccountTransactionScope,
        uid: UUID,
        mutation: SyncPushMutationDto,
        current: SyncTask?,
        patch: ParsedTaskPatch,
        ctx: MergeContext,
        strategies: MutableList<String>,
    ): SyncPushItemResultDto =
        if (current == null) {
            val created = clearDanglingNextInstance(queryRepository, scope, SyncMergeEngine.createTask(uid, patch, ctx))
            writeRepository.upsertTask(scope, created, isNew = true)
            SyncPushItemResultDto(mutation.uid, mutation.entityType, SyncPushOutcome.APPLIED, created.toEnvelopeDto())
        } else {
            val merged = SyncMergeEngine.mergeTask(current, patch, ctx)
            strategies += merged.conflictStrategies
            val finalTask = if (merged.mutated) persistMergedTask(scope, current, merged.value, ctx) else merged.value
            SyncPushItemResultDto(mutation.uid, mutation.entityType, merged.outcome, finalTask.toEnvelopeDto())
        }

    private fun persistMergedTask(
        scope: AccountTransactionScope,
        current: SyncTask,
        merged: SyncTask,
        ctx: MergeContext,
    ): SyncTask {
        val cleared = clearDanglingNextInstance(queryRepository, scope, merged)
        writeRepository.upsertTask(scope, cleared, isNew = false)
        if (current.placement.categoryUid != cleared.placement.categoryUid) {
            writeRepository.recordTaskMoveScopeRemoval(
                scope = scope,
                command =
                    ScopeRemovalCommand(
                        sourceCategoryUid = current.placement.categoryUid,
                        destinationCategoryUid = cleared.placement.categoryUid,
                        uid = cleared.uid,
                        version = cleared.sync.version,
                        removedAtMs = ctx.effectiveUpdatedAtMs,
                        change = ctx.nextChange,
                    ),
            )
        }
        return cleared
    }

    private fun canWriteChildren(
        scope: AccountTransactionScope,
        categoryUid: UUID,
    ): Boolean = memberships.findRole(scope, categoryUid)?.canWriteChildren == true
}

private fun extractPatchCategoryUid(patch: JsonObject?): UUID? =
    (patch?.get("categoryUid") as? JsonPrimitive)
        ?.takeIf { it.isString }
        ?.let { SyncPatchValidator.parseUuid(it.content) }

private fun applyValidatedCategory(
    writeRepository: SyncWriteRepository,
    scope: AccountTransactionScope,
    uid: UUID,
    mutation: SyncPushMutationDto,
    current: com.mandrecode.tempo.backend.features.sync.domain.model.SyncCategory,
    rawPatch: JsonObject,
    ctx: MergeContext,
    strategies: MutableList<String>,
): SyncPushItemResultDto =
    when (val res = SyncPatchValidator.validateCategoryPatch(uid, rawPatch)) {
        is PatchValidationResult.Invalid -> {
            SyncMutationResults.rejectedFrom(mutation, res.rejection)
        }

        is PatchValidationResult.Valid -> {
            val merged = SyncMergeEngine.mergeCategory(current, res.patch, ctx)
            strategies += merged.conflictStrategies
            if (merged.mutated) writeRepository.upsertCategory(scope, merged.value)
            SyncPushItemResultDto(mutation.uid, mutation.entityType, merged.outcome, merged.value.toEnvelopeDto())
        }
    }

private fun evaluateSectionRejection(
    memberships: CategoryMembershipRepository,
    queryRepository: SyncQueryRepository,
    scope: AccountTransactionScope,
    current: SyncTaskSection?,
    destCat: UUID,
    patch: ParsedSectionPatch,
    baseVersion: Long,
): SyncItemRejection? {
    val forbidden =
        (current != null && memberships.findRole(scope, current.categoryUid)?.canWriteChildren != true) ||
            memberships.findRole(scope, destCat)?.canWriteChildren != true
    val catTombstoned = queryRepository.findTombstone(scope, destCat, SyncEntityType.CATEGORY) != null
    val categoryChanged = current != null && patch.categoryUid != null && patch.categoryUid != current.categoryUid
    return when {
        forbidden -> {
            SyncItemRejection(ErrorCode.FORBIDDEN, SyncMutationResults.FORBIDDEN_CATEGORY_DETAIL)
        }

        catTombstoned -> {
            SyncItemRejection(ErrorCode.CONFLICT, SyncMutationResults.DELETED_CATEGORY_DETAIL)
        }

        categoryChanged -> {
            SyncItemRejection(ErrorCode.VALIDATION_FAILED, "Field 'categoryUid' is immutable for an existing section.")
        }

        (current == null && baseVersion > 0L) || (current != null && baseVersion > current.sync.version) -> {
            SyncItemRejection(ErrorCode.CONFLICT, SyncMutationResults.STALE_SERVER_VERSION_DETAIL)
        }

        else -> {
            null
        }
    }
}

private fun evaluateTaskAuthorization(
    memberships: CategoryMembershipRepository,
    queryRepository: SyncQueryRepository,
    scope: AccountTransactionScope,
    current: SyncTask?,
    destCat: UUID?,
    baseVersion: Long,
): SyncItemRejection? =
    when {
        destCat == null -> {
            SyncItemRejection(ErrorCode.VALIDATION_FAILED, "Field 'categoryUid' is required.")
        }

        current != null && memberships.findRole(scope, current.placement.categoryUid)?.canWriteChildren != true -> {
            SyncItemRejection(ErrorCode.FORBIDDEN, SyncMutationResults.FORBIDDEN_CATEGORY_DETAIL)
        }

        memberships.findRole(scope, destCat)?.canWriteChildren != true -> {
            SyncItemRejection(ErrorCode.FORBIDDEN, SyncMutationResults.FORBIDDEN_CATEGORY_DETAIL)
        }

        queryRepository.findTombstone(scope, destCat, SyncEntityType.CATEGORY) != null -> {
            SyncItemRejection(ErrorCode.CONFLICT, SyncMutationResults.DELETED_CATEGORY_DETAIL)
        }

        current == null && baseVersion > 0L -> {
            SyncItemRejection(ErrorCode.CONFLICT, SyncMutationResults.STALE_SERVER_VERSION_DETAIL)
        }

        current != null && baseVersion > current.sync.version -> {
            SyncItemRejection(ErrorCode.CONFLICT, SyncMutationResults.STALE_SERVER_VERSION_DETAIL)
        }

        else -> {
            null
        }
    }

private fun clearDanglingNextInstance(
    queryRepository: SyncQueryRepository,
    scope: AccountTransactionScope,
    task: SyncTask,
): SyncTask {
    val nextUid = task.scheduling.nextInstanceUid
    return if (nextUid != null && queryRepository.findTombstone(scope, nextUid, SyncEntityType.TASK) != null) {
        task.copy(scheduling = task.scheduling.copy(nextInstanceUid = null))
    } else {
        task
    }
}
