package com.mandrecode.tempo.backend.core.http

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.observability.CorrelationId
import com.mandrecode.tempo.backend.module
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.request.receive
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.sql.SQLException

class StatusPagesTest {
    private val dependencies = AppDependencies.default()

    @Serializable
    private data class SamplePayload(
        val name: String,
    )

    @Test
    fun `ErrorCode catalog exposes all required baseline codes with canonical metadata`() {
        assertThat(ErrorCode.entries.map { it.name }).containsExactly(
            "INVALID_REQUEST",
            "VALIDATION_FAILED",
            "UNAUTHORIZED",
            "FORBIDDEN",
            "NOT_FOUND",
            "CONFLICT",
            "ACCOUNT_MERGE_REQUIRED",
            "SYNC_CURSOR_EXPIRED",
            "INBOX_NOT_SHAREABLE",
            "RATE_LIMITED",
            "INTERNAL_ERROR",
            "SERVICE_UNAVAILABLE",
        )

        assertThat(ErrorCode.INVALID_REQUEST.httpStatus).isEqualTo(HttpStatusCode.BadRequest)
        assertThat(ErrorCode.VALIDATION_FAILED.httpStatus).isEqualTo(HttpStatusCode.UnprocessableEntity)
        assertThat(ErrorCode.UNAUTHORIZED.httpStatus).isEqualTo(HttpStatusCode.Unauthorized)
        assertThat(ErrorCode.FORBIDDEN.httpStatus).isEqualTo(HttpStatusCode.Forbidden)
        assertThat(ErrorCode.NOT_FOUND.httpStatus).isEqualTo(HttpStatusCode.NotFound)
        assertThat(ErrorCode.CONFLICT.httpStatus).isEqualTo(HttpStatusCode.Conflict)
        assertThat(ErrorCode.ACCOUNT_MERGE_REQUIRED.httpStatus).isEqualTo(HttpStatusCode.Conflict)
        assertThat(ErrorCode.ACCOUNT_MERGE_REQUIRED.retryable).isFalse()
        assertThat(ErrorCode.ACCOUNT_MERGE_REQUIRED.typeUri)
            .isEqualTo("https://tempo.mandrecode.com/errors/account-merge-required")
        assertThat(ErrorCode.SYNC_CURSOR_EXPIRED.httpStatus).isEqualTo(HttpStatusCode.Gone)
        assertThat(ErrorCode.INBOX_NOT_SHAREABLE.httpStatus).isEqualTo(HttpStatusCode.UnprocessableEntity)
        assertThat(ErrorCode.RATE_LIMITED.httpStatus).isEqualTo(HttpStatusCode.TooManyRequests)
        assertThat(ErrorCode.INTERNAL_ERROR.httpStatus).isEqualTo(HttpStatusCode.InternalServerError)
        assertThat(ErrorCode.SERVICE_UNAVAILABLE.httpStatus).isEqualTo(HttpStatusCode.ServiceUnavailable)

        assertThat(ErrorCode.RATE_LIMITED.retryable).isTrue()
        assertThat(ErrorCode.INTERNAL_ERROR.retryable).isTrue()
        assertThat(ErrorCode.SERVICE_UNAVAILABLE.retryable).isTrue()
        assertThat(ErrorCode.INVALID_REQUEST.retryable).isFalse()
        assertThat(ErrorCode.SYNC_CURSOR_EXPIRED.retryable).isFalse()
        assertThat(ErrorCode.INBOX_NOT_SHAREABLE.typeUri)
            .isEqualTo("https://tempo.mandrecode.com/errors/inbox-not-shareable")
    }

    @Test
    fun `ValidationException maps to 422 RFC 9457 ProblemDetails with field errors and correlationId`() =
        testApplication {
            application {
                module(dependencies)
                routing {
                    get("/test/validation") {
                        throw ValidationException(
                            errors =
                                listOf(
                                    FieldError(field = "title", message = "must not be blank"),
                                ),
                        )
                    }
                }
            }

            val response =
                client.get("/test/validation?debug=secret") {
                    header(CorrelationId.HEADER_NAME, "corr-val-1")
                }
            assertThat(response.status).isEqualTo(HttpStatusCode.UnprocessableEntity)
            assertThat(response.contentType()?.withoutParameters())
                .isEqualTo(ContentType.Application.ProblemJson)
            assertThat(response.headers[CorrelationId.HEADER_NAME]).isEqualTo("corr-val-1")

            val problem = dependencies.json.decodeFromString<ProblemDetails>(response.bodyAsText())
            assertThat(problem).isEqualTo(
                ProblemDetails(
                    type = "https://tempo.mandrecode.com/errors/validation-failed",
                    title = "Validation Failed",
                    status = 422,
                    detail = "One or more request fields are invalid.",
                    instance = "/test/validation",
                    code = ErrorCode.VALIDATION_FAILED,
                    retryable = false,
                    correlationId = "corr-val-1",
                    errors = listOf(FieldError(field = "title", message = "must not be blank")),
                ),
            )
        }

    @Test
    fun `ApiException and NotFoundException map to RFC 9457 ProblemDetails and omit empty errors`() =
        testApplication {
            application {
                module(dependencies)
                routing {
                    get("/test/not-found") {
                        throw NotFoundException(detail = "Shared list does not exist.")
                    }
                    get("/test/inbox") {
                        throw ApiException(
                            errorCode = ErrorCode.INBOX_NOT_SHAREABLE,
                            detail = "The seeded Inbox category cannot be shared.",
                        )
                    }
                    get("/test/invalid") {
                        throw InvalidRequestException(detail = "Missing cursor header.")
                    }
                }
            }

            val customNotFoundResponse = client.get("/test/not-found")
            assertThat(customNotFoundResponse.status).isEqualTo(HttpStatusCode.NotFound)
            assertThat(customNotFoundResponse.contentType()?.withoutParameters())
                .isEqualTo(ContentType.Application.ProblemJson)
            val customNotFoundProblem =
                dependencies.json.decodeFromString<ProblemDetails>(customNotFoundResponse.bodyAsText())
            assertThat(customNotFoundProblem.detail).isEqualTo("Shared list does not exist.")
            assertThat(customNotFoundProblem.code).isEqualTo(ErrorCode.NOT_FOUND)
            assertThat(customNotFoundProblem.correlationId)
                .isEqualTo(customNotFoundResponse.headers[CorrelationId.HEADER_NAME])

            val inboxResponse = client.get("/test/inbox")
            assertThat(inboxResponse.status).isEqualTo(HttpStatusCode.UnprocessableEntity)
            val inboxBody = inboxResponse.bodyAsText()
            assertThat(inboxBody).doesNotContain("\"errors\"")
            val inboxProblem = dependencies.json.decodeFromString<ProblemDetails>(inboxBody)
            assertThat(inboxProblem.code).isEqualTo(ErrorCode.INBOX_NOT_SHAREABLE)
            assertThat(inboxProblem.retryable).isFalse()

            val invalidResponse = client.get("/test/invalid")
            assertThat(invalidResponse.status).isEqualTo(HttpStatusCode.BadRequest)
            val invalidProblem = dependencies.json.decodeFromString<ProblemDetails>(invalidResponse.bodyAsText())
            assertThat(invalidProblem.code).isEqualTo(ErrorCode.INVALID_REQUEST)
            assertThat(invalidProblem.detail).isEqualTo("Missing cursor header.")
        }

    @Test
    fun `unknown route returns 404 RFC 9457 ProblemDetails without query string in instance`() =
        testApplication {
            application {
                module(dependencies)
            }

            val response =
                client.get("/does-not-exist?token=secret-token") {
                    header(CorrelationId.HEADER_NAME, "corr-404")
                }

            assertThat(response.status).isEqualTo(HttpStatusCode.NotFound)
            assertThat(response.contentType()?.withoutParameters())
                .isEqualTo(ContentType.Application.ProblemJson)
            assertThat(response.headers[CorrelationId.HEADER_NAME]).isEqualTo("corr-404")

            val body = response.bodyAsText()
            assertThat(body).doesNotContain("secret-token")
            val problem = dependencies.json.decodeFromString<ProblemDetails>(body)
            assertThat(problem).isEqualTo(
                ProblemDetails(
                    type = "https://tempo.mandrecode.com/errors/not-found",
                    title = "Not Found",
                    status = 404,
                    detail = "The requested resource was not found.",
                    instance = "/does-not-exist",
                    code = ErrorCode.NOT_FOUND,
                    retryable = false,
                    correlationId = "corr-404",
                ),
            )
        }

    @Test
    fun `unsupported HTTP method returns 405 RFC 9457 ProblemDetails`() =
        testApplication {
            application {
                module(dependencies)
            }

            val response = client.post("/health/live")

            assertThat(response.status).isEqualTo(HttpStatusCode.MethodNotAllowed)
            assertThat(response.contentType()?.withoutParameters())
                .isEqualTo(ContentType.Application.ProblemJson)
            val problem = dependencies.json.decodeFromString<ProblemDetails>(response.bodyAsText())
            assertThat(problem.status).isEqualTo(405)
            assertThat(problem.code).isEqualTo(ErrorCode.INVALID_REQUEST)
            assertThat(problem.retryable).isFalse()
            assertThat(problem.instance).isEqualTo("/health/live")
            assertThat(problem.correlationId).isEqualTo(response.headers[CorrelationId.HEADER_NAME])
        }

    @Test
    fun `malformed JSON payload returns 400 ProblemDetails and never logs raw request body`() =
        testApplication {
            val statusLogger = LoggerFactory.getLogger("com.mandrecode.tempo.backend.core.http.StatusPages") as Logger
            val appender = ListAppender<ILoggingEvent>().apply { start() }
            statusLogger.addAppender(appender)
            try {
                application {
                    module(dependencies)
                    routing {
                        post("/test/echo") {
                            call.receive<SamplePayload>()
                        }
                    }
                }

                val response =
                    client.post("/test/echo") {
                        header(CorrelationId.HEADER_NAME, "corr-400")
                        contentType(ContentType.Application.Json)
                        setBody("""{"name":"PRIVATE_TASK_TITLE_123"""")
                    }

                assertThat(response.status).isEqualTo(HttpStatusCode.BadRequest)
                assertThat(response.contentType()?.withoutParameters())
                    .isEqualTo(ContentType.Application.ProblemJson)
                assertThat(response.headers[CorrelationId.HEADER_NAME]).isEqualTo("corr-400")

                val body = response.bodyAsText()
                assertThat(body).doesNotContain("JsonDecodingException")
                assertThat(body).doesNotContain("PRIVATE_TASK_TITLE_123")
                val problem = dependencies.json.decodeFromString<ProblemDetails>(body)
                assertThat(problem).isEqualTo(
                    ProblemDetails(
                        type = "https://tempo.mandrecode.com/errors/invalid-request",
                        title = "Invalid Request",
                        status = 400,
                        detail = "The request payload or parameters are malformed.",
                        instance = "/test/echo",
                        code = ErrorCode.INVALID_REQUEST,
                        retryable = false,
                        correlationId = "corr-400",
                    ),
                )

                assertThat(appender.list).isNotEmpty()
                for (event in appender.list) {
                    assertThat(event.formattedMessage).doesNotContain("PRIVATE_TASK_TITLE_123")
                    assertThat(event.throwableProxy).isNull()
                }
            } finally {
                statusLogger.detachAppender(appender)
                appender.stop()
            }
        }

    @Test
    fun `CancellationException propagates instead of being converted into a 500 ProblemDetails`() =
        testApplication {
            val statusLogger = LoggerFactory.getLogger("com.mandrecode.tempo.backend.core.http.StatusPages") as Logger
            val appender = ListAppender<ILoggingEvent>().apply { start() }
            statusLogger.addAppender(appender)
            try {
                application {
                    module(dependencies)
                    routing {
                        get("/test/cancel") {
                            throw CancellationException("client disconnected")
                        }
                    }
                }

                val result = runCatching { client.get("/test/cancel") }
                if (result.isSuccess) {
                    val response = result.getOrThrow()
                    assertThat(response.contentType()?.withoutParameters())
                        .isNotEqualTo(ContentType.Application.ProblemJson)
                    assertThat(response.bodyAsText()).doesNotContain("INTERNAL_ERROR")
                }
                assertThat(appender.list).isEmpty()
            } finally {
                statusLogger.detachAppender(appender)
                appender.stop()
            }
        }

    @Test
    fun `unhandled Throwable returns sanitized 500 ProblemDetails and logs full exception with correlationId`() =
        testApplication {
            val statusLogger = LoggerFactory.getLogger("com.mandrecode.tempo.backend.core.http.StatusPages") as Logger
            val appender = ListAppender<ILoggingEvent>().apply { start() }
            statusLogger.addAppender(appender)
            try {
                application {
                    module(dependencies)
                    routing {
                        get("/test/boom") {
                            error("SENSITIVE_DB_SECRET_LEAK_42")
                        }
                    }
                }

                val response =
                    client.get("/test/boom") {
                        header(CorrelationId.HEADER_NAME, "corr-500")
                    }

                assertThat(response.status).isEqualTo(HttpStatusCode.InternalServerError)
                assertThat(response.contentType()?.withoutParameters())
                    .isEqualTo(ContentType.Application.ProblemJson)
                assertThat(response.headers[CorrelationId.HEADER_NAME]).isEqualTo("corr-500")

                val rawBody = response.bodyAsText()
                assertThat(rawBody).doesNotContain("SENSITIVE_DB_SECRET_LEAK_42")
                assertThat(rawBody).doesNotContain("IllegalStateException")
                assertThat(rawBody).doesNotContain("StatusPagesTest")

                val problem = dependencies.json.decodeFromString<ProblemDetails>(rawBody)
                assertThat(problem).isEqualTo(
                    ProblemDetails(
                        type = "https://tempo.mandrecode.com/errors/internal-error",
                        title = "Internal Server Error",
                        status = 500,
                        detail = "An unexpected internal error occurred.",
                        instance = "/test/boom",
                        code = ErrorCode.INTERNAL_ERROR,
                        retryable = true,
                        correlationId = "corr-500",
                    ),
                )

                val loggedEvent = appender.list.firstOrNull { it.throwableProxy != null }
                assertThat(loggedEvent).isNotNull()
                assertThat(checkNotNull(loggedEvent).throwableProxy.message)
                    .isEqualTo("SENSITIVE_DB_SECRET_LEAK_42")
                assertThat(loggedEvent.formattedMessage).contains("corr-500")
                assertThat(loggedEvent.mdcPropertyMap[CorrelationId.MDC_KEY]).isEqualTo("corr-500")
            } finally {
                statusLogger.detachAppender(appender)
                appender.stop()
            }
        }

    @Test
    fun `unhandled SQLException returns 500 ProblemDetails and logs sanitized SQLState without detail text`() =
        testApplication {
            val statusLogger = LoggerFactory.getLogger("com.mandrecode.tempo.backend.core.http.StatusPages") as Logger
            val appender = ListAppender<ILoggingEvent>().apply { start() }
            statusLogger.addAppender(appender)
            try {
                application {
                    module(dependencies)
                    routing {
                        get("/test/sql-boom") {
                            throw IllegalStateException(
                                "wrapper failure",
                                SQLException(
                                    "ERROR: duplicate key value violates unique constraint\n" +
                                        "DETAIL: Key (provider_subject)=(SECRET_SUBJECT_XYZ) already exists.",
                                    "23505",
                                    7,
                                ),
                            )
                        }
                    }
                }

                val response =
                    client.get("/test/sql-boom") {
                        header(CorrelationId.HEADER_NAME, "corr-sql-500")
                    }

                assertThat(response.status).isEqualTo(HttpStatusCode.InternalServerError)
                assertThat(response.bodyAsText()).doesNotContain("provider_subject")
                assertThat(response.bodyAsText()).doesNotContain("SECRET_SUBJECT_XYZ")

                assertThat(appender.list).hasSize(1)
                val loggedEvent = appender.list.single()
                assertThat(loggedEvent.throwableProxy).isNull()
                assertThat(loggedEvent.formattedMessage).contains("corr-sql-500")
                assertThat(loggedEvent.formattedMessage).contains("sqlState=23505")
                assertThat(loggedEvent.formattedMessage).contains("errorCode=7")
                assertThat(loggedEvent.formattedMessage).contains("IllegalStateException -> SQLException")
                assertThat(loggedEvent.formattedMessage).doesNotContain("provider_subject")
                assertThat(loggedEvent.formattedMessage).doesNotContain("SECRET_SUBJECT_XYZ")
            } finally {
                statusLogger.detachAppender(appender)
                appender.stop()
            }
        }
}
