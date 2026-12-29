package com.mandrecode.tempo.backend.features.sync.application

import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.core.db.DatabaseClient
import com.mandrecode.tempo.backend.core.http.ConflictException
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.FieldError
import com.mandrecode.tempo.backend.core.http.InvalidRequestException
import com.mandrecode.tempo.backend.core.http.SyncCursorExpiredException
import com.mandrecode.tempo.backend.core.http.UnauthorizedException
import com.mandrecode.tempo.backend.core.http.ValidationException
import com.mandrecode.tempo.backend.core.observability.BackendMetrics
import com.mandrecode.tempo.backend.features.accounts.auth.DevicePrincipal
import com.mandrecode.tempo.backend.features.accounts.domain.repository.DeviceRepository
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncCursorPayload
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPullQuery
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPurgeWatermark
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPushOutcome
import com.mandrecode.tempo.backend.features.sync.domain.repository.CategoryMembershipRepository
import com.mandrecode.tempo.backend.features.sync.domain.repository.StorePushResultCommand
import com.mandrecode.tempo.backend.features.sync.domain.repository.SyncIdempotencyRepository
import com.mandrecode.tempo.backend.features.sync.domain.repository.SyncQueryRepository
import com.mandrecode.tempo.backend.features.sync.domain.repository.SyncWriteRepository
import com.mandrecode.tempo.backend.features.sync.domain.service.SyncCursorCodec
import com.mandrecode.tempo.backend.features.sync.domain.service.SyncPatchValidator
import com.mandrecode.tempo.backend.features.sync.dto.SyncDtoMapper.toDto
import com.mandrecode.tempo.backend.features.sync.dto.SyncDtoMapper.toEnvelopeDto
import com.mandrecode.tempo.backend.features.sync.dto.SyncPullResponseDto
import com.mandrecode.tempo.backend.features.sync.dto.SyncPushRequestDto
import com.mandrecode.tempo.backend.features.sync.dto.SyncPushResponseDto
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/**
 * Grouped persistence collaborators for [SyncService] (keeps constructor concise for detekt).
 */
data class SyncStores(
    val databaseClient: DatabaseClient,
    val devices: DeviceRepository,
    val memberships: CategoryMembershipRepository,
    val queryRepository: SyncQueryRepository,
    val writeRepository: SyncWriteRepository,
    val idempotencyRepository: SyncIdempotencyRepository,
)

/**
 * Orchestrates authenticated `GET /v1/sync/pull` and `POST /v1/sync/push` operations with
 * HMAC-signed `(xid8, seq)` cursors, 7-day idempotency, safe non-advancing push cursors, and
 * privacy-preserving [BackendMetrics].
 */
class SyncService(
    private val stores: SyncStores,
    private val cursorCodec: SyncCursorCodec,
    private val metrics: BackendMetrics,
    private val json: Json,
    private val clock: () -> Instant = { Clock.System.now() },
) {
    private val mutationProcessor =
        SyncMutationProcessor(
            memberships = stores.memberships,
            queryRepository = stores.queryRepository,
            writeRepository = stores.writeRepository,
        )

    suspend fun pull(
        principal: DevicePrincipal,
        cursorRaw: String?,
        limit: Int,
        fullResync: Boolean,
    ): SyncPullResponseDto {
        if (limit !in SyncConstants.MIN_PULL_LIMIT..SyncConstants.MAX_PULL_LIMIT) {
            val min = SyncConstants.MIN_PULL_LIMIT
            val max = SyncConstants.MAX_PULL_LIMIT
            throw InvalidRequestException("Query parameter 'limit' must be between $min and $max.")
        }
        val decodedCursor =
            if (fullResync || cursorRaw == null) {
                null
            } else {
                cursorCodec.decode(cursorRaw) ?: throw InvalidRequestException(INVALID_CURSOR_DETAIL)
            }
        val now = clock()
        val nowMs = now.toEpochMilliseconds()

        val page =
            stores.databaseClient.inAccountTransaction(
                accountId = principal.accountId,
                readOnlySnapshot = true,
            ) {
                requireActiveDevice(this, principal.deviceId)
                if (decodedCursor != null) {
                    val watermark = stores.queryRepository.readPurgeWatermark(this)
                    ensureCursorNotExpired(decodedCursor, watermark, nowMs)
                }
                stores.queryRepository.pullPage(
                    scope = this,
                    query =
                        SyncPullQuery(
                            cursor = decodedCursor,
                            limit = limit,
                            fullResync = fullResync,
                            serverNowMs = nowMs,
                        ),
                )
            }

        return SyncPullResponseDto(
            cursor = cursorCodec.encode(page.nextCursor),
            hasMore = page.hasMore,
            serverTime = now.toString(),
            tombstoneRetentionDays = SyncConstants.TOMBSTONE_RETENTION_DAYS,
            changes = page.items.map { it.toEnvelopeDto() },
            memberships = page.memberships.map { it.toDto() },
        )
    }

    suspend fun push(
        principal: DevicePrincipal,
        rawBodyBytes: ByteArray,
    ): SyncPushResponseDto {
        val (request, requestHash) = parseAndValidatePushRequest(rawBodyBytes)
        val idempotencyKey =
            SyncPatchValidator.parseUuid(request.idempotencyKey)
                ?: rejectBatch(ErrorCode.INVALID_REQUEST) {
                    InvalidRequestException("Field 'idempotencyKey' must be a valid UUID.")
                }
        val decodedCursor =
            request.cursor?.let { raw ->
                val decoded =
                    cursorCodec.decode(raw)
                        ?: rejectBatch(ErrorCode.INVALID_REQUEST) { InvalidRequestException(INVALID_CURSOR_DETAIL) }
                if (decoded.ceilingTxid != null) {
                    rejectBatch(ErrorCode.INVALID_REQUEST) {
                        InvalidRequestException("Push 'cursor' must be a completed pull cursor.")
                    }
                }
                decoded
            }

        val now = clock()
        val pushOutcome =
            stores.databaseClient.inAccountTransaction(principal.accountId) {
                executePushTransaction(
                    scope = this,
                    principal = principal,
                    request = request,
                    requestHash = requestHash,
                    idempotencyKey = idempotencyKey,
                    decodedCursor = decodedCursor,
                    now = now,
                )
            }

        recordPushMetrics(pushOutcome)
        return pushOutcome.response
    }

    private fun executePushTransaction(
        scope: AccountTransactionScope,
        principal: DevicePrincipal,
        request: SyncPushRequestDto,
        requestHash: String,
        idempotencyKey: UUID,
        decodedCursor: SyncCursorPayload?,
        now: Instant,
    ): PushExecutionOutcome {
        requireActiveDevice(scope, principal.deviceId)
        validatePushCursor(scope, decodedCursor, now.toEpochMilliseconds())
        stores.idempotencyRepository.acquireLock(scope, idempotencyKey)
        val cached = stores.idempotencyRepository.findActive(scope, idempotencyKey, now)
        return if (cached != null) {
            replayOrConflict(cached.requestHash, requestHash, cached.responseJson)
        } else {
            applyAndCachePush(scope, principal, request, requestHash, idempotencyKey, now)
        }
    }

    private fun validatePushCursor(
        scope: AccountTransactionScope,
        decodedCursor: SyncCursorPayload?,
        nowMs: Long,
    ) {
        if (decodedCursor == null) return
        val watermark = stores.queryRepository.readPurgeWatermark(scope)
        try {
            ensureCursorNotExpired(decodedCursor, watermark, nowMs)
        } catch (ex: SyncCursorExpiredException) {
            metrics.recordSyncBatchRejected(ErrorCode.SYNC_CURSOR_EXPIRED)
            throw ex
        }
    }

    private fun replayOrConflict(
        cachedHash: String,
        requestHash: String,
        cachedJson: String,
    ): PushExecutionOutcome {
        if (cachedHash != requestHash) {
            metrics.recordSyncBatchRejected(ErrorCode.CONFLICT)
            throw ConflictException("Idempotency key was already used with a different request payload.")
        }
        val replay = json.decodeFromString(SyncPushResponseDto.serializer(), cachedJson)
        return PushExecutionOutcome(response = replay, strategies = emptyList(), isReplay = true)
    }

    private fun applyAndCachePush(
        scope: AccountTransactionScope,
        principal: DevicePrincipal,
        request: SyncPushRequestDto,
        requestHash: String,
        idempotencyKey: UUID,
        now: Instant,
    ): PushExecutionOutcome {
        val categoryUidsToLock = mutationProcessor.collectCategoryUids(scope, request.mutations)
        stores.queryRepository.lockCategoriesForUpdate(scope, categoryUidsToLock)

        val strategies = mutableListOf<String>()
        val results =
            request.mutations.map { mutation ->
                mutationProcessor.process(
                    scope = scope,
                    actorId = principal.deviceId.toString(),
                    mutation = mutation,
                    now = now,
                    strategies = strategies,
                )
            }
        // Never advance cursor past unpulled concurrent edits from other devices.
        val safeCursor =
            request.cursor ?: cursorCodec.encode(
                SyncCursorPayload(baseTxid = "0", baseSeq = 0L, issuedAtMs = now.toEpochMilliseconds()),
            )
        val response =
            SyncPushResponseDto(
                idempotencyKey = request.idempotencyKey,
                serverTime = now.toString(),
                cursor = safeCursor,
                results = results,
            )
        stores.idempotencyRepository.store(
            scope = scope,
            command =
                StorePushResultCommand(
                    idempotencyKey = idempotencyKey,
                    requestHash = requestHash,
                    responseJson = json.encodeToString(SyncPushResponseDto.serializer(), response),
                    createdAt = now,
                    expiresAt = now + SyncConstants.IDEMPOTENCY_TTL_DAYS.days,
                ),
        )
        return PushExecutionOutcome(response = response, strategies = strategies, isReplay = false)
    }

    private fun requireActiveDevice(
        scope: AccountTransactionScope,
        deviceId: UUID,
    ) {
        stores.devices.findById(scope, deviceId)
            ?: throw UnauthorizedException(detail = SESSION_REVOKED_DETAIL)
    }

    private fun ensureCursorNotExpired(
        cursor: SyncCursorPayload,
        watermark: SyncPurgeWatermark,
        nowMs: Long,
    ) {
        val oldestAllowedMs = nowMs - SyncConstants.TOMBSTONE_RETENTION_MS
        val minValidTxid = watermark.minValidTxid.toULong()
        val txidExpired =
            if (minValidTxid == 0UL) {
                false
            } else if (cursor.fullResync) {
                (cursor.ceilingTxid ?: cursor.baseTxid).toULong() <= minValidTxid
            } else {
                val baseTxid = cursor.baseTxid.toULong()
                baseTxid < minValidTxid || (baseTxid == minValidTxid && cursor.baseSeq < Long.MAX_VALUE)
            }
        if (cursor.issuedAtMs < oldestAllowedMs || txidExpired) {
            throw SyncCursorExpiredException()
        }
    }

    private fun parseAndValidatePushRequest(rawBodyBytes: ByteArray): Pair<SyncPushRequestDto, String> {
        val (rawText, request) =
            try {
                val decoded = rawBodyBytes.decodeToString(throwOnInvalidSequence = true)
                decoded to json.decodeFromString(SyncPushRequestDto.serializer(), decoded)
            } catch (ex: CharacterCodingException) {
                rejectBatch(ErrorCode.INVALID_REQUEST) {
                    InvalidRequestException(detail = MALFORMED_JSON_DETAIL, cause = ex)
                }
            } catch (ex: SerializationException) {
                rejectBatch(ErrorCode.INVALID_REQUEST) {
                    InvalidRequestException(detail = MALFORMED_JSON_DETAIL, cause = ex)
                }
            } catch (ex: IllegalArgumentException) {
                rejectBatch(ErrorCode.INVALID_REQUEST) {
                    InvalidRequestException(detail = MALFORMED_JSON_DETAIL, cause = ex)
                }
            }
        if (request.mutations.isEmpty() || request.mutations.size > SyncConstants.MAX_PUSH_MUTATIONS) {
            rejectBatch(ErrorCode.VALIDATION_FAILED) {
                ValidationException(
                    errors =
                        listOf(
                            FieldError(
                                field = "mutations",
                                message = "Must contain between 1 and ${SyncConstants.MAX_PUSH_MUTATIONS} mutations.",
                            ),
                        ),
                )
            }
        }
        return request to sha256Hex(canonicalizeJson(json.parseToJsonElement(rawText)))
    }

    private fun recordPushMetrics(outcome: PushExecutionOutcome) {
        if (outcome.isReplay) return
        val accepted = outcome.response.results.count { it.status != SyncPushOutcome.REJECTED }
        if (accepted > 0) {
            metrics.recordSyncPushAccepted(accepted)
        }
        outcome.strategies.forEach(metrics::recordSyncConflictResolved)
    }

    private inline fun rejectBatch(
        code: ErrorCode,
        buildException: () -> Throwable,
    ): Nothing {
        metrics.recordSyncBatchRejected(code)
        throw buildException()
    }

    private data class PushExecutionOutcome(
        val response: SyncPushResponseDto,
        val strategies: List<String>,
        val isReplay: Boolean,
    )

    companion object {
        private const val SESSION_REVOKED_DETAIL = "Device session is no longer active."
        private const val INVALID_CURSOR_DETAIL = "The supplied sync cursor is invalid."
        private const val MALFORMED_JSON_DETAIL = "Request body could not be parsed as valid JSON."

        internal fun sha256Hex(raw: String): String =
            MessageDigest
                .getInstance("SHA-256")
                .digest(raw.toByteArray(Charsets.UTF_8))
                .toHexString()

        internal fun canonicalizeJson(element: JsonElement): String =
            when (element) {
                is JsonObject -> {
                    element.entries
                        .sortedBy { it.key }
                        .joinToString(prefix = "{", postfix = "}", separator = ",") { (k, v) ->
                            "${JsonPrimitive(k)}:${canonicalizeJson(v)}"
                        }
                }

                is JsonArray -> {
                    element.joinToString(prefix = "[", postfix = "]", separator = ",") { canonicalizeJson(it) }
                }

                is JsonPrimitive -> {
                    element.jsonPrimitive.toString()
                }
            }
    }
}
