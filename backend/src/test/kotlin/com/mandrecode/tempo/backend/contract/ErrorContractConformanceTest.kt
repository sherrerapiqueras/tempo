package com.mandrecode.tempo.backend.contract

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.http.AccountMergeRequiredException
import com.mandrecode.tempo.backend.core.http.ApiException
import com.mandrecode.tempo.backend.core.http.ConflictException
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.FieldError
import com.mandrecode.tempo.backend.core.http.ForbiddenException
import com.mandrecode.tempo.backend.core.http.InvalidRequestException
import com.mandrecode.tempo.backend.core.http.NotFoundException
import com.mandrecode.tempo.backend.core.http.ProblemDetails
import com.mandrecode.tempo.backend.core.http.RateLimitedException
import com.mandrecode.tempo.backend.core.http.ServiceUnavailableException
import com.mandrecode.tempo.backend.core.http.SyncCursorExpiredException
import com.mandrecode.tempo.backend.core.http.UnauthorizedException
import com.mandrecode.tempo.backend.core.http.ValidationException
import com.mandrecode.tempo.backend.core.observability.CorrelationId
import com.mandrecode.tempo.backend.features.accounts.dto.AccountLinkOutcome
import com.mandrecode.tempo.backend.features.sync.domain.model.CategoryRole
import com.mandrecode.tempo.backend.features.sync.domain.model.MonthDayOption
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncEntityType
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPushOutcome
import com.mandrecode.tempo.backend.features.sync.domain.model.TaskPeriodicity
import com.mandrecode.tempo.backend.features.sync.domain.model.TaskPriority
import com.mandrecode.tempo.backend.module
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import org.junit.jupiter.api.Test

class ErrorContractConformanceTest {
    private val validator = BackendContractValidator.validator
    private val dependencies = AppDependencies.default()

    @Test
    fun `backend enums match OpenAPI 3_1 contract 1-to-1`() {
        assertThat(ErrorCode.entries.map { it.name })
            .containsExactlyElementsIn(validator.enumValues("ErrorCode"))
        assertThat(SyncEntityType.entries.map { it.name })
            .containsExactlyElementsIn(validator.enumValues("SyncEntityType"))
        assertThat(SyncPushOutcome.entries.map { it.name })
            .containsExactlyElementsIn(validator.enumValues("SyncPushOutcome"))
        assertThat(TaskPriority.entries.map { it.name })
            .containsExactlyElementsIn(validator.enumValues("TaskPriority"))
        assertThat(TaskPeriodicity.entries.map { it.name })
            .containsExactlyElementsIn(validator.enumValues("TaskPeriodicity"))
        assertThat(MonthDayOption.entries.map { it.name })
            .containsExactlyElementsIn(validator.enumValues("MonthDayOption"))
        assertThat(CategoryRole.entries.map { it.name })
            .containsExactlyElementsIn(validator.enumValues("CategoryRole"))
        assertThat(AccountLinkOutcome.entries.map { it.name })
            .containsExactlyElementsIn(validator.enumValues("AccountLinkOutcome"))
    }

    @Test
    fun `all 12 ErrorCode values render conforming RFC 9457 ProblemDetails responses`() =
        testApplication {
            val cases =
                mapOf(
                    ErrorCode.INVALID_REQUEST to { InvalidRequestException("Malformed parameter.") },
                    ErrorCode.VALIDATION_FAILED to {
                        ValidationException(listOf(FieldError("title", "Must not be blank.")))
                    },
                    ErrorCode.UNAUTHORIZED to { UnauthorizedException() },
                    ErrorCode.FORBIDDEN to { ForbiddenException() },
                    ErrorCode.NOT_FOUND to { NotFoundException() },
                    ErrorCode.CONFLICT to { ConflictException() },
                    ErrorCode.ACCOUNT_MERGE_REQUIRED to { AccountMergeRequiredException() },
                    ErrorCode.SYNC_CURSOR_EXPIRED to { SyncCursorExpiredException() },
                    ErrorCode.INBOX_NOT_SHAREABLE to {
                        ApiException(ErrorCode.INBOX_NOT_SHAREABLE, "Default Inbox cannot be shared.")
                    },
                    ErrorCode.RATE_LIMITED to { RateLimitedException(retryAfterSeconds = 30L) },
                    ErrorCode.INTERNAL_ERROR to { error("sensitive internal failure") },
                    ErrorCode.SERVICE_UNAVAILABLE to { ServiceUnavailableException() },
                )
            assertThat(cases.keys).containsExactlyElementsIn(ErrorCode.entries)

            application {
                module(dependencies)
                routing {
                    cases.forEach { (code, thrower) ->
                        get("/contract-errors/${code.name.lowercase()}") {
                            throw thrower()
                        }
                    }
                }
            }

            cases.keys.forEach { code ->
                val corrId = "corr-${code.name.lowercase()}"
                val response =
                    client.get("/contract-errors/${code.name.lowercase()}?secret=leak") {
                        header(CorrelationId.HEADER_NAME, corrId)
                    }
                val snapshot = response.toContractSnapshot()
                assertThat(response.status).isEqualTo(code.httpStatus)
                validator.assertValidProblemDetails("GET /contract-errors/${code.name.lowercase()}", snapshot)
                val problem = dependencies.json.decodeFromString(ProblemDetails.serializer(), snapshot.body.orEmpty())
                assertThat(problem.code).isEqualTo(code)
                assertThat(problem.type).isEqualTo(code.typeUri)
                assertThat(problem.title).isEqualTo(code.title)
                assertThat(problem.retryable).isEqualTo(code.retryable)
                assertThat(problem.correlationId).isEqualTo(corrId)
                assertThat(problem.instance).doesNotContain("secret")
                if (code == ErrorCode.RATE_LIMITED) {
                    assertThat(response.headers[HttpHeaders.RetryAfter]).isEqualTo("30")
                }
                if (code == ErrorCode.INTERNAL_ERROR) {
                    assertThat(snapshot.body).doesNotContain("sensitive internal failure")
                }
            }
        }

    @Test
    fun `method not allowed 405 renders conforming RFC 9457 ProblemDetails`() =
        testApplication {
            application {
                module(dependencies)
            }

            val response =
                client.post("/health/live") {
                    header(CorrelationId.HEADER_NAME, "corr-405")
                }
            assertThat(response.status).isEqualTo(HttpStatusCode.MethodNotAllowed)
            val snapshot = response.toContractSnapshot()
            validator.assertValidProblemDetails("POST /health/live (405)", snapshot)
        }
}
