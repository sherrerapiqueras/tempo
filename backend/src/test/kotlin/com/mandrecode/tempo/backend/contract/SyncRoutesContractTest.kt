package com.mandrecode.tempo.backend.contract

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.http.ConflictException
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.FieldError
import com.mandrecode.tempo.backend.core.http.InvalidRequestException
import com.mandrecode.tempo.backend.core.http.RollingWindowRateLimiter
import com.mandrecode.tempo.backend.core.http.SyncCursorExpiredException
import com.mandrecode.tempo.backend.core.http.ValidationException
import com.mandrecode.tempo.backend.features.accounts.auth.TokenService
import com.mandrecode.tempo.backend.features.sync.application.SyncRateLimiters
import com.mandrecode.tempo.backend.features.sync.application.SyncService
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncEntityType
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPushOperation
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPushOutcome
import com.mandrecode.tempo.backend.features.sync.dto.CategoryMembershipSummaryDto
import com.mandrecode.tempo.backend.features.sync.dto.CategoryRecordDto
import com.mandrecode.tempo.backend.features.sync.dto.SyncItemErrorDto
import com.mandrecode.tempo.backend.features.sync.dto.SyncPullResponseDto
import com.mandrecode.tempo.backend.features.sync.dto.SyncPushItemResultDto
import com.mandrecode.tempo.backend.features.sync.dto.SyncPushMutationDto
import com.mandrecode.tempo.backend.features.sync.dto.SyncPushRequestDto
import com.mandrecode.tempo.backend.features.sync.dto.SyncPushResponseDto
import com.mandrecode.tempo.backend.features.sync.dto.SyncRecordEnvelopeDto
import com.mandrecode.tempo.backend.features.sync.dto.TaskRecordDto
import com.mandrecode.tempo.backend.features.sync.dto.TaskSectionRecordDto
import com.mandrecode.tempo.backend.module
import com.mandrecode.tempo.contract.HttpRequestSnapshot
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.time.Duration.Companion.minutes

class SyncRoutesContractTest {
    private val validator = BackendContractValidator.validator
    private val config = AppConfig.localDefaults()
    private val tokenService = TokenService.fromConfig(config)
    private val json = AppDependencies.defaultJson()
    private val accountId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val deviceId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val categoryUid = "550e8400-e29b-41d4-a716-446655440000"
    private val sectionUid = "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d"
    private val taskUid = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
    private val idempotencyKey = "0195f3c2-7b41-7000-8000-000000000099"
    private val nowMs = 1_784_628_280_000L

    private fun bearer(): String = "Bearer ${tokenService.issueAccessToken(accountId, deviceId).token}"

    private fun categoryEnvelope(): SyncRecordEnvelopeDto =
        SyncRecordEnvelopeDto(
            uid = categoryUid,
            entityType = SyncEntityType.CATEGORY,
            version = 1,
            deleted = false,
            deletedAt = null,
            updatedAt = nowMs,
            payload =
                json
                    .encodeToJsonElement(
                        CategoryRecordDto(
                            name = "Groceries",
                            color = "#4CAF50",
                            icon = "shopping_cart",
                            sectionsEnabled = true,
                            rank = "a0",
                            createdAt = nowMs - 1000L,
                            updatedAt = nowMs,
                        ),
                    ).jsonObject,
        )

    private fun sectionTombstone(): SyncRecordEnvelopeDto =
        SyncRecordEnvelopeDto(
            uid = sectionUid,
            entityType = SyncEntityType.TASK_SECTION,
            version = 4,
            deleted = true,
            deletedAt = nowMs + 10_000L,
            updatedAt = nowMs + 10_000L,
            payload = null,
        )

    private fun fullTaskEnvelope(): SyncRecordEnvelopeDto =
        SyncRecordEnvelopeDto(
            uid = taskUid,
            entityType = SyncEntityType.TASK,
            version = 3,
            deleted = false,
            deletedAt = null,
            updatedAt = nowMs,
            payload =
                json
                    .encodeToJsonElement(
                        TaskRecordDto(
                            title = "Buy oat milk",
                            description = "Barista edition",
                            isCompleted = true,
                            completedAt = "2026-07-21T10:00:00",
                            categoryUid = categoryUid,
                            sectionUid = sectionUid,
                            parentTaskUid = null,
                            priority = "HIGH",
                            reminderDate = "2026-07-22T09:00",
                            periodicity = "WEEKLY",
                            periodicityInterval = 2,
                            repeatDays = listOf(1, 3, 5),
                            monthDayOption = "SAME_DAY",
                            periodicityEndDate = "2026-12-31",
                            rank = "a1",
                            nextInstanceUid = null,
                            spawnEpoch = 1,
                            createdAt = nowMs - 5000L,
                            updatedAt = nowMs,
                        ),
                    ).jsonObject,
        )

    private fun samplePullResponse(): SyncPullResponseDto =
        SyncPullResponseDto(
            cursor = "eyJ2IjoxLCJzZXEiOjE4NDJ9",
            hasMore = true,
            serverTime = "2026-07-21T10:05:00Z",
            tombstoneRetentionDays = 180,
            changes =
                listOf(
                    categoryEnvelope(),
                    SyncRecordEnvelopeDto(
                        uid = "33333333-3333-4333-8333-333333333333",
                        entityType = SyncEntityType.TASK_SECTION,
                        version = 2,
                        deleted = false,
                        updatedAt = nowMs,
                        payload =
                            json
                                .encodeToJsonElement(
                                    TaskSectionRecordDto(
                                        categoryUid = categoryUid,
                                        name = "Dairy",
                                        rank = "a0",
                                        createdAt = nowMs - 2000L,
                                        updatedAt = nowMs,
                                    ),
                                ).jsonObject,
                    ),
                    fullTaskEnvelope(),
                    sectionTombstone(),
                ),
            memberships =
                listOf(
                    CategoryMembershipSummaryDto(
                        categoryUid = categoryUid,
                        role = "OWNER",
                        joinedAt = "2026-07-20T09:15:00Z",
                    ),
                ),
        )

    @Test
    fun `GET v1 sync pull conforms on 200 and declared errors`() =
        testApplication {
            val service = mockk<SyncService>()
            coEvery { service.pull(any(), isNull(), 50, false) } returns samplePullResponse()
            coEvery { service.pull(any(), "expired", 100, false) } throws SyncCursorExpiredException()
            coEvery { service.pull(any(), "boom", 100, false) } throws IllegalStateException("internal")
            val limiters =
                SyncRateLimiters(
                    syncPull = RollingWindowRateLimiter(maxRequests = 4, window = 1.minutes),
                    syncPush = RollingWindowRateLimiter(maxRequests = 10, window = 1.minutes),
                )
            application {
                module(
                    AppDependencies.default(
                        config = config,
                        tokenService = tokenService,
                        syncService = service,
                        syncRateLimiters = limiters,
                    ),
                )
            }

            val unauth = client.get("/v1/sync/pull")
            assertThat(unauth.status).isEqualTo(HttpStatusCode.Unauthorized)
            validator.assertValidResponse("/v1/sync/pull", "GET", unauth.toContractSnapshot())

            val ok =
                client.get("/v1/sync/pull?limit=50&fullResync=false") {
                    header(HttpHeaders.Authorization, bearer())
                }
            assertThat(ok.status).isEqualTo(HttpStatusCode.OK)
            validator.assertValidResponse("/v1/sync/pull", "GET", ok.toContractSnapshot())

            val badQuery =
                client.get("/v1/sync/pull?limit=nope") {
                    header(HttpHeaders.Authorization, bearer())
                }
            assertThat(badQuery.status).isEqualTo(HttpStatusCode.BadRequest)
            validator.assertValidResponse("/v1/sync/pull", "GET", badQuery.toContractSnapshot())

            val expired =
                client.get("/v1/sync/pull?cursor=expired") {
                    header(HttpHeaders.Authorization, bearer())
                }
            assertThat(expired.status).isEqualTo(HttpStatusCode.Gone)
            validator.assertValidResponse("/v1/sync/pull", "GET", expired.toContractSnapshot())

            val boom =
                client.get("/v1/sync/pull?cursor=boom") {
                    header(HttpHeaders.Authorization, bearer())
                }
            assertThat(boom.status).isEqualTo(HttpStatusCode.InternalServerError)
            validator.assertValidResponse("/v1/sync/pull", "GET", boom.toContractSnapshot())

            val limited =
                client.get("/v1/sync/pull") {
                    header(HttpHeaders.Authorization, bearer())
                }
            assertThat(limited.status).isEqualTo(HttpStatusCode.TooManyRequests)
            validator.assertValidResponse("/v1/sync/pull", "GET", limited.toContractSnapshot())
        }

    @Test
    fun `GET v1 sync pull returns conforming 503 when syncService is missing`() =
        testApplication {
            application {
                module(AppDependencies.default(config = config, tokenService = tokenService, syncService = null))
            }
            val unavailable =
                client.get("/v1/sync/pull") {
                    header(HttpHeaders.Authorization, bearer())
                }
            assertThat(unavailable.status).isEqualTo(HttpStatusCode.ServiceUnavailable)
            validator.assertValidResponse("/v1/sync/pull", "GET", unavailable.toContractSnapshot())
        }

    @Test
    fun `POST v1 sync push request DTO and responses conform across outcomes and errors`() =
        testApplication {
            val requestJson = json.encodeToString(SyncPushRequestDto.serializer(), samplePushRequest())
            validateSamplePushRequest(requestJson)
            val service = mockPushService(samplePushResponse())
            val limiters =
                SyncRateLimiters(
                    syncPull = RollingWindowRateLimiter(maxRequests = 10, window = 1.minutes),
                    syncPush = RollingWindowRateLimiter(maxRequests = 6, window = 1.minutes),
                )
            application {
                module(
                    AppDependencies.default(
                        config = config,
                        tokenService = tokenService,
                        syncService = service,
                        syncRateLimiters = limiters,
                    ),
                )
            }

            val unauth = client.post("/v1/sync/push")
            assertThat(unauth.status).isEqualTo(HttpStatusCode.Unauthorized)
            validator.assertValidResponse("/v1/sync/push", "POST", unauth.toContractSnapshot())
            val expectedStatuses =
                listOf(
                    HttpStatusCode.OK,
                    HttpStatusCode.BadRequest,
                    HttpStatusCode.Conflict,
                    HttpStatusCode.Gone,
                    HttpStatusCode.UnprocessableEntity,
                    HttpStatusCode.InternalServerError,
                )
            expectedStatuses.forEach { expectedStatus ->
                val res =
                    client.post("/v1/sync/push") {
                        header(HttpHeaders.Authorization, bearer())
                        contentType(ContentType.Application.Json)
                        setBody(requestJson)
                    }
                assertThat(res.status).isEqualTo(expectedStatus)
                validator.assertValidResponse("/v1/sync/push", "POST", res.toContractSnapshot())
            }
            val limited =
                client.post("/v1/sync/push") {
                    header(HttpHeaders.Authorization, bearer())
                    contentType(ContentType.Application.Json)
                    setBody(requestJson)
                }
            assertThat(limited.status).isEqualTo(HttpStatusCode.TooManyRequests)
            validator.assertValidResponse("/v1/sync/push", "POST", limited.toContractSnapshot())
        }

    private fun samplePushRequest(): SyncPushRequestDto =
        SyncPushRequestDto(
            idempotencyKey = idempotencyKey,
            cursor = "eyJ2IjoxLCJzZXEiOjE4NDF9",
            mutations =
                listOf(
                    SyncPushMutationDto(
                        uid = taskUid,
                        entityType = SyncEntityType.TASK,
                        operation = SyncPushOperation.UPSERT,
                        baseVersion = 2L,
                        clientUpdatedAt = nowMs,
                        patch = buildJsonObject { put("title", "Buy oat milk") },
                    ),
                    SyncPushMutationDto(
                        uid = sectionUid,
                        entityType = SyncEntityType.TASK_SECTION,
                        operation = SyncPushOperation.DELETE,
                        clientUpdatedAt = nowMs + 10_000L,
                    ),
                ),
        )

    private fun validateSamplePushRequest(requestJson: String) {
        validator.assertValidRequest(
            "/v1/sync/push",
            HttpRequestSnapshot(
                method = "POST",
                path = "/v1/sync/push",
                headers = mapOf(HttpHeaders.Authorization to bearer()),
                contentType = ContentType.Application.Json.toString(),
                body = requestJson,
            ),
        )
    }

    private fun samplePushResponse(): SyncPushResponseDto =
        SyncPushResponseDto(
            idempotencyKey = idempotencyKey,
            serverTime = "2026-07-21T10:05:00Z",
            cursor = "eyJ2IjoxLCJzZXEiOjE4NDJ9",
            results =
                listOf(
                    SyncPushItemResultDto(
                        uid = categoryUid,
                        entityType = SyncEntityType.CATEGORY,
                        status = SyncPushOutcome.APPLIED,
                        record = categoryEnvelope(),
                    ),
                    SyncPushItemResultDto(
                        uid = taskUid,
                        entityType = SyncEntityType.TASK,
                        status = SyncPushOutcome.MERGED,
                        record = fullTaskEnvelope(),
                    ),
                    SyncPushItemResultDto(
                        uid = sectionUid,
                        entityType = SyncEntityType.TASK_SECTION,
                        status = SyncPushOutcome.TOMBSTONED,
                        record = sectionTombstone(),
                    ),
                    SyncPushItemResultDto(
                        uid = SyncConstants.INBOX_CATEGORY_UID.toString(),
                        entityType = SyncEntityType.CATEGORY,
                        status = SyncPushOutcome.REJECTED,
                        error =
                            SyncItemErrorDto(
                                code = ErrorCode.INBOX_NOT_SHAREABLE,
                                detail = "Default Inbox cannot be shared.",
                                retryable = false,
                                errors = listOf(FieldError("uid", "Inbox is not shareable.")),
                            ),
                    ),
                ),
        )

    private fun mockPushService(responseDto: SyncPushResponseDto): SyncService {
        var pushAttempt = 0
        val errors =
            listOf(
                InvalidRequestException("Bad JSON."),
                ConflictException("Idempotency mismatch."),
                SyncCursorExpiredException(),
                ValidationException(listOf(FieldError("mutations", "Must contain 1..100 items."))),
                IllegalStateException("secret"),
            )
        val service = mockk<SyncService>()
        coEvery { service.push(any(), any()) } answers {
            val index = pushAttempt++
            if (index == 0) responseDto else throw errors[index - 1]
        }
        return service
    }

    @Test
    fun `deliberate mismatch on server pull response fails naming exact fields`() {
        val raw = json.encodeToString(SyncPullResponseDto.serializer(), samplePullResponse())
        val mutated =
            raw
                .replace(""""tombstoneRetentionDays"""", """"retentionDays"""")
                .replace(""""sectionsEnabled":true""", """"sectionsEnabled":true,"isDefault":true""")
        val result = validator.validateSchema("SyncPullResponse", mutated)
        assertThat(result.isValid).isFalse()
        val msg = result.formatMessage()
        assertThat(msg).contains("tombstoneRetentionDays")
        assertThat(msg).contains("isDefault")
    }
}
