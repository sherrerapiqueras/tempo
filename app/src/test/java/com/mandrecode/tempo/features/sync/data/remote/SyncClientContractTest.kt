package com.mandrecode.tempo.features.sync.data.remote

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.contract.HttpRequestSnapshot
import com.mandrecode.tempo.contract.HttpResponseSnapshot
import com.mandrecode.tempo.contract.OpenApiContractValidator
import com.mandrecode.tempo.core.data.entity.CategoryEntity
import com.mandrecode.tempo.core.data.entity.PendingChangeEntity
import com.mandrecode.tempo.core.data.entity.SyncedCategoryMembershipEntity
import com.mandrecode.tempo.core.data.entity.SyncedRecordEntity
import com.mandrecode.tempo.core.data.entity.TaskEntity
import com.mandrecode.tempo.core.data.entity.TaskSectionEntity
import com.mandrecode.tempo.core.domain.model.DayOfWeek
import com.mandrecode.tempo.core.domain.model.MonthDayOption
import com.mandrecode.tempo.core.domain.model.Periodicity
import com.mandrecode.tempo.core.domain.model.Priority
import com.mandrecode.tempo.features.sync.data.diff.CategorySnapshot
import com.mandrecode.tempo.features.sync.data.diff.SparsePatchBuilder
import com.mandrecode.tempo.features.sync.data.diff.SyncJson
import com.mandrecode.tempo.features.sync.data.diff.TaskSnapshot
import com.mandrecode.tempo.features.sync.data.engine.PushPlanningState
import com.mandrecode.tempo.features.sync.data.engine.SyncPushPlanner
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.JsonNull
import org.junit.Test

class SyncClientContractTest {
    private val validator = OpenApiContractValidator.loadDefault()
    private val categoryUid = "550e8400-e29b-41d4-a716-446655440000"
    private val sectionUid = "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d"
    private val taskUid = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
    private val newTaskUid = "44444444-4444-4444-8444-444444444444"
    private val deletedTaskUid = "66666666-6666-4666-8666-666666666666"
    private val idempotencyKey = "0195f3c2-7b41-7000-8000-000000000099"
    private val nowMs = 1_784_628_280_000L

    @Test
    fun givenPlannedMutations_whenSentViaSyncApiClient_thenOutgoingRequestsConformToOpenApi() =
        runTest {
            val plan = SyncPushPlanner().plan(samplePlanningState())
            assertThat(plan.mutations).hasSize(5)
            val plannedPairs = plan.mutations.map { it.mutation.entityType to it.mutation.operation }
            assertThat(plannedPairs).containsExactly(
                "CATEGORY" to SyncPushOperationDto.UPSERT,
                "TASK_SECTION" to SyncPushOperationDto.UPSERT,
                "TASK" to SyncPushOperationDto.UPSERT,
                "TASK" to SyncPushOperationDto.UPSERT,
                "TASK" to SyncPushOperationDto.DELETE,
            )
            val categoryPatch =
                plan.mutations
                    .single { it.mutation.entityType == "CATEGORY" }
                    .mutation.patch
            assertThat(categoryPatch?.get("color")).isEqualTo(JsonNull)
            val rawRequest =
                SparsePatchBuilder.serializePushRequest(
                    SyncPushRequestDto(
                        idempotencyKey = idempotencyKey,
                        cursor = "eyJ2IjoxLCJzZXEiOjE4NDF9",
                        mutations = plan.mutations.map { it.mutation },
                    ),
                )
            val pushResponseBody = samplePushResponseJson()
            validator.assertValidResponse(
                "/v1/sync/push",
                "POST",
                HttpResponseSnapshot(
                    status = 200,
                    headers = mapOf("X-Request-Id" to "req-push-1", "Cache-Control" to "no-store"),
                    contentType = "application/json",
                    body = pushResponseBody,
                ),
            )

            val captured = mutableListOf<HttpRequestSnapshot>()
            val api = mockSyncClient(pushResponseBody, HttpStatusCode.OK, captured)
            val result = api.pushRaw("access-1", rawRequest)

            assertThat(captured).hasSize(1)
            validator.assertValidRequest("/v1/sync/push", captured.single())
            assertThat(result).isInstanceOf(SyncApiResult.Success::class.java)
            val decoded = (result as SyncApiResult.Success).data
            assertThat(
                decoded.results
                    .single()
                    .error
                    ?.errors,
            ).hasSize(1)
        }

    @Test
    fun givenPullRequestsAndResponsesIncludingFutureEntityType_whenCalled_thenConformsAndDecodes() =
        runTest {
            val pullBody = samplePullResponseJson()
            validator.assertValidResponse(
                "/v1/sync/pull",
                "GET",
                HttpResponseSnapshot(
                    status = 200,
                    headers = mapOf("X-Request-Id" to "req-pull-1", "Cache-Control" to "no-store"),
                    contentType = "application/json",
                    body = pullBody,
                ),
            )

            val captured = mutableListOf<HttpRequestSnapshot>()
            val api = mockSyncClient(pullBody, HttpStatusCode.OK, captured)

            assertThat(api.pull("tok", cursor = null, limit = 100)).isInstanceOf(SyncApiResult.Success::class.java)
            assertThat(api.pull("tok", cursor = "eyJ2IjoxfQ.sig", limit = 50))
                .isInstanceOf(SyncApiResult.Success::class.java)
            val fullRes = api.pull("tok", cursor = "ignored", limit = 100, fullResync = true)
            assertThat(fullRes).isInstanceOf(SyncApiResult.Success::class.java)
            assertThat((fullRes as SyncApiResult.Success).data.changes.map { it.entityType })
                .containsExactly("TASK", "SPACE")
                .inOrder()
            captured.forEach { validator.assertValidRequest("/v1/sync/pull", it) }
        }

    @Test
    fun givenConformingProblemDetailsErrors_whenDecodedBySyncApiClient_thenMapsRetryabilityAccurately() =
        runTest {
            val cases =
                listOf(
                    errorCase(400, "INVALID_REQUEST", false, SyncApiError.InvalidRequest("INVALID_REQUEST")),
                    errorCase(401, "UNAUTHORIZED", false, SyncApiError.Unauthorized),
                    errorCase(403, "FORBIDDEN", false, SyncApiError.Forbidden),
                    errorCase(409, "CONFLICT", false, SyncApiError.Conflict),
                    errorCase(410, "SYNC_CURSOR_EXPIRED", false, SyncApiError.CursorExpired),
                    errorCase(422, "VALIDATION_FAILED", false, SyncApiError.InvalidRequest("VALIDATION_FAILED")),
                    errorCase(422, "INBOX_NOT_SHAREABLE", false, SyncApiError.InvalidRequest("INBOX_NOT_SHAREABLE")),
                    errorCase(429, "RATE_LIMITED", true, SyncApiError.RateLimited(30L)),
                    errorCase(500, "INTERNAL_ERROR", true, SyncApiError.ServerError(500, "INTERNAL_ERROR", true)),
                    errorCase(
                        503,
                        "SERVICE_UNAVAILABLE",
                        true,
                        SyncApiError.ServerError(503, "SERVICE_UNAVAILABLE", true),
                    ),
                )
            cases.forEach { verifyProblemMapping(it) }
            val pullCases =
                cases.filter {
                    it.status in setOf(400, 401, 410, 429, 500, 503) && it.code != "FORBIDDEN"
                }
            pullCases.forEach { verifyPullProblemMapping(it) }
        }

    @Test
    fun givenDeliberatelyMismatchedClientRequest_whenValidated_thenFailsNamingField() {
        val badBody =
            """
            {
              "batchId": "$idempotencyKey",
              "mutations": [
                {
                  "uid": "$taskUid",
                  "entityType": "TASK",
                  "operation": "DELETE",
                  "clientUpdatedAt": $nowMs,
                  "patch": {}
                }
              ]
            }
            """.trimIndent()
        val result =
            validator.validateRequest(
                "/v1/sync/push",
                HttpRequestSnapshot(
                    method = "POST",
                    path = "/v1/sync/push",
                    headers = mapOf(HttpHeaders.Authorization to "Bearer tok"),
                    contentType = "application/json",
                    body = badBody,
                ),
            )
        assertThat(result.isValid).isFalse()
        val msg = result.formatMessage()
        assertThat(msg).contains("idempotencyKey")
        assertThat(msg).contains("$.mutations[0].patch")
    }

    private suspend fun verifyProblemMapping(case: ProblemCase) {
        val slug = case.code.lowercase().replace('_', '-')
        val body =
            """
            {
              "type": "https://tempo.mandrecode.com/errors/$slug",
              "title": "${case.code}",
              "status": ${case.status},
              "detail": "Contract test error.",
              "instance": "/v1/sync/push",
              "code": "${case.code}",
              "retryable": ${case.retryable},
              "correlationId": "corr-${case.status}"
            }
            """.trimIndent()
        val headersMap =
            buildMap {
                put("X-Request-Id", "corr-${case.status}")
                if (case.status == 429) put("Retry-After", "30")
            }
        val snapshot = HttpResponseSnapshot(case.status, headersMap, "application/problem+json", body)
        validator.assertValidProblemDetails("POST /v1/sync/push (${case.status} ${case.code})", snapshot)
        if (case.code != "FORBIDDEN" && case.code != "INBOX_NOT_SHAREABLE") {
            validator.assertValidResponse("/v1/sync/push", "POST", snapshot)
        }
        val responseHeaders =
            headersOf(
                *headersMap.map { (k, v) -> k to listOf(v) }.toTypedArray(),
                HttpHeaders.ContentType to listOf("application/problem+json"),
            )
        val api =
            SyncApiClient(
                httpClient =
                    HttpClient(
                        MockEngine { respond(body, HttpStatusCode.fromValue(case.status), responseHeaders) },
                    ),
                baseUrl = "https://api.tempo.test",
                requireHttps = true,
            )
        assertThat(api.pushRaw("tok", "{}")).isEqualTo(SyncApiResult.Failure(case.expected))
    }

    private suspend fun verifyPullProblemMapping(case: ProblemCase) {
        val slug = case.code.lowercase().replace('_', '-')
        val body =
            """
            {
              "type": "https://tempo.mandrecode.com/errors/$slug",
              "title": "${case.code}",
              "status": ${case.status},
              "detail": "Contract test pull error.",
              "instance": "/v1/sync/pull",
              "code": "${case.code}",
              "retryable": ${case.retryable},
              "correlationId": "corr-pull-${case.status}"
            }
            """.trimIndent()
        val headersMap =
            buildMap {
                put("X-Request-Id", "corr-pull-${case.status}")
                if (case.status == 429) put("Retry-After", "30")
            }
        val snapshot = HttpResponseSnapshot(case.status, headersMap, "application/problem+json", body)
        validator.assertValidResponse("/v1/sync/pull", "GET", snapshot)
        val responseHeaders =
            headersOf(
                *headersMap.map { (k, v) -> k to listOf(v) }.toTypedArray(),
                HttpHeaders.ContentType to listOf("application/problem+json"),
            )
        val api =
            SyncApiClient(
                httpClient =
                    HttpClient(
                        MockEngine { respond(body, HttpStatusCode.fromValue(case.status), responseHeaders) },
                    ),
                baseUrl = "https://api.tempo.test",
                requireHttps = true,
            )
        assertThat(api.pull("tok", cursor = null, limit = 100)).isEqualTo(SyncApiResult.Failure(case.expected))
    }

    private fun mockSyncClient(
        body: String,
        status: HttpStatusCode,
        captured: MutableList<HttpRequestSnapshot>,
    ): SyncApiClient =
        SyncApiClient(
            httpClient =
                HttpClient(
                    MockEngine { req ->
                        captured += req.toContractSnapshot()
                        respond(
                            content = body,
                            status = status,
                            headers =
                                headersOf(
                                    HttpHeaders.ContentType to listOf("application/json"),
                                    HttpHeaders.CacheControl to listOf("no-store"),
                                    "X-Request-Id" to listOf("req-sync-1"),
                                ),
                        )
                    },
                ),
            baseUrl = "https://api.tempo.test",
            requireHttps = true,
        )

    private fun samplePlanningState(): PushPlanningState {
        val prevCat = CategorySnapshot("Groceries", "#4CAF50", "shopping_cart", true, "a0", nowMs - 5000L)
        val prevTask =
            TaskSnapshot(
                title = "Buy milk",
                description = "",
                isCompleted = false,
                categoryUid = categoryUid,
                sectionUid = sectionUid,
                rank = "a0",
                createdAt = nowMs - 3000L,
            )
        val category =
            CategoryEntity(
                id = 1L,
                name = "Groceries Updated",
                color = null,
                icon = "shopping_cart",
                sectionsEnabled = true,
                rank = "a0",
                uid = categoryUid,
                createdAt = nowMs - 5000L,
                updatedAt = nowMs,
            )
        return PushPlanningState(
            pendingChanges =
                listOf(
                    PendingChangeEntity(1L, categoryUid, "categories", PendingChangeEntity.OPERATION_UPSERT, nowMs),
                    PendingChangeEntity(2L, sectionUid, "task_sections", PendingChangeEntity.OPERATION_UPSERT, nowMs),
                    PendingChangeEntity(3L, taskUid, "tasks", PendingChangeEntity.OPERATION_UPSERT, nowMs),
                    PendingChangeEntity(4L, newTaskUid, "tasks", PendingChangeEntity.OPERATION_UPSERT, nowMs),
                    PendingChangeEntity(5L, deletedTaskUid, "tasks", PendingChangeEntity.OPERATION_DELETE, nowMs),
                ),
            memberships = listOf(SyncedCategoryMembershipEntity(categoryUid, "OWNER", "2026-07-20T09:00:00Z")),
            syncedRecords = sampleSyncedRecords(prevCat, prevTask),
            tombstones = emptyList(),
            categories = listOf(category),
            sections = listOf(TaskSectionEntity(10L, 1L, "Produce", "a0", sectionUid, nowMs - 4000L, nowMs)),
            tasks = sampleTasks(),
        )
    }

    private fun sampleSyncedRecords(
        prevCat: CategorySnapshot,
        prevTask: TaskSnapshot,
    ): List<SyncedRecordEntity> =
        listOf(
            SyncedRecordEntity(
                categoryUid,
                "categories",
                1L,
                SyncJson.SNAPSHOT.encodeToString(CategorySnapshot.serializer(), prevCat),
                nowMs - 5000L,
            ),
            SyncedRecordEntity(
                taskUid,
                "tasks",
                2L,
                SyncJson.SNAPSHOT.encodeToString(TaskSnapshot.serializer(), prevTask),
                nowMs - 3000L,
            ),
            SyncedRecordEntity(
                deletedTaskUid,
                "tasks",
                3L,
                SyncJson.SNAPSHOT.encodeToString(TaskSnapshot.serializer(), prevTask),
                nowMs - 3000L,
            ),
        )

    private fun sampleTasks(): List<TaskEntity> =
        listOf(
            TaskEntity(
                id = 20L,
                title = "Buy milk",
                description = "",
                isCompleted = true,
                completedAt = LocalDateTime(2026, 7, 21, 10, 0),
                categoryId = 1L,
                sectionId = null,
                priority = Priority.HIGH,
                periodicity = Periodicity.WEEKLY,
                periodicityInterval = 2,
                repeatDays = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY),
                monthDayOption = MonthDayOption.SAME_DAY,
                periodicityEndDate = LocalDate(2026, 12, 31),
                rank = "a0",
                spawnEpoch = 0,
                uid = taskUid,
                createdAt = nowMs - 3000L,
                updatedAt = nowMs,
            ),
            TaskEntity(
                id = 21L,
                title = "Brand new",
                description = "Details",
                isCompleted = false,
                categoryId = 1L,
                sectionId = 10L,
                rank = "a1",
                uid = newTaskUid,
                createdAt = nowMs,
                updatedAt = nowMs,
            ),
        )

    private fun samplePushResponseJson(): String =
        """
        {
          "idempotencyKey": "$idempotencyKey",
          "serverTime": "2026-07-21T10:05:00Z",
          "cursor": "eyJ2IjoxLCJzZXEiOjE4NDJ9",
          "results": [
            {
              "uid": "$newTaskUid",
              "entityType": "TASK",
              "status": "REJECTED",
              "record": null,
              "error": {
                "code": "VALIDATION_FAILED",
                "detail": "One or more patch fields failed validation.",
                "retryable": false,
                "errors": [
                  { "field": "title", "message": "Must not be blank." }
                ]
              }
            }
          ]
        }
        """.trimIndent()

    private fun samplePullResponseJson(): String =
        """
        {
          "cursor": "eyJ2IjoxLCJzZXEiOjE4NDJ9",
          "hasMore": false,
          "serverTime": "2026-07-21T10:05:00Z",
          "tombstoneRetentionDays": 180,
          "changes": [
            {
              "uid": "$taskUid",
              "entityType": "TASK",
              "version": 3,
              "deleted": false,
              "deletedAt": null,
              "updatedAt": $nowMs,
              "payload": {
                "title": "Buy milk",
                "description": "",
                "isCompleted": false,
                "categoryUid": "$categoryUid",
                "periodicityInterval": 1,
                "rank": "a0",
                "spawnEpoch": 0,
                "createdAt": ${nowMs - 1000L},
                "updatedAt": $nowMs
              }
            },
            {
              "uid": "77777777-7777-4777-8777-777777777777",
              "entityType": "SPACE",
              "version": 1,
              "deleted": false,
              "deletedAt": null,
              "updatedAt": $nowMs,
              "payload": {
                "name": "Personal",
                "rank": "a0",
                "createdAt": ${nowMs - 1000L},
                "updatedAt": $nowMs
              }
            }
          ],
          "memberships": [
            {
              "categoryUid": "$categoryUid",
              "role": "EDITOR",
              "joinedAt": "2026-07-20T09:15:00Z"
            }
          ]
        }
        """.trimIndent()

    private data class ProblemCase(
        val status: Int,
        val code: String,
        val retryable: Boolean,
        val expected: SyncApiError,
    )

    private fun errorCase(
        status: Int,
        code: String,
        retryable: Boolean,
        expected: SyncApiError,
    ) = ProblemCase(status, code, retryable, expected)
}

internal suspend fun HttpRequestData.toContractSnapshot(): HttpRequestSnapshot {
    val bodyText =
        when (val content = body) {
            is TextContent -> content.text
            else -> content.toByteArray().decodeToString().takeIf { it.isNotEmpty() }
        }
    val flatHeaders =
        buildMap {
            headers.names().forEach { name ->
                headers[name]?.let { put(name, it) }
            }
        }
    val queryMap =
        buildMap {
            url.parameters.names().forEach { name ->
                put(name, url.parameters.getAll(name).orEmpty())
            }
        }
    val contentTypeHeader = body.contentType?.toString() ?: headers[HttpHeaders.ContentType]
    return HttpRequestSnapshot(
        method = method.value,
        path = url.encodedPath,
        queryParams = queryMap,
        headers = flatHeaders,
        contentType = contentTypeHeader,
        body = bodyText,
    )
}
