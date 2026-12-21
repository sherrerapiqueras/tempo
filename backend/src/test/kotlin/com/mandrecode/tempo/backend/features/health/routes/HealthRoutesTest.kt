package com.mandrecode.tempo.backend.features.health.routes

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.db.DatabaseClient
import com.mandrecode.tempo.backend.core.db.DatabaseHealthCheck
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.ProblemDetails
import com.mandrecode.tempo.backend.core.observability.CorrelationId
import com.mandrecode.tempo.backend.features.health.ReadinessCheck
import com.mandrecode.tempo.backend.features.health.dto.HealthResponse
import com.mandrecode.tempo.backend.module
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.delay
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger

class HealthRoutesTest {
    @Test
    fun `GET health live returns 200 OK with serialized JSON and never invokes ReadinessCheck`() =
        testApplication {
            val checkInvocations = AtomicInteger(0)
            val dependencies =
                AppDependencies.default(
                    readinessCheck =
                        ReadinessCheck {
                            checkInvocations.incrementAndGet()
                            false
                        },
                )
            application {
                module(dependencies)
            }

            val response = client.get("/health/live")

            assertThat(response.status).isEqualTo(HttpStatusCode.OK)
            assertThat(response.contentType()?.withoutParameters()).isEqualTo(ContentType.Application.Json)
            assertThat(response.headers[CorrelationId.HEADER_NAME]).isNotEmpty()
            assertThat(checkInvocations.get()).isEqualTo(0)

            val payload = dependencies.json.decodeFromString<HealthResponse>(response.bodyAsText())
            assertThat(payload).isEqualTo(HealthResponse(status = "ok"))
        }

    @Test
    fun `GET health ready returns 200 OK when ReadinessCheck succeeds`() =
        testApplication {
            val dependencies = AppDependencies.default(readinessCheck = ReadinessCheck { true })
            application {
                module(dependencies)
            }

            val response =
                client.get("/health/ready") {
                    header(CorrelationId.HEADER_NAME, "ready-ok-1")
                }

            assertThat(response.status).isEqualTo(HttpStatusCode.OK)
            assertThat(response.contentType()?.withoutParameters()).isEqualTo(ContentType.Application.Json)
            assertThat(response.headers[CorrelationId.HEADER_NAME]).isEqualTo("ready-ok-1")

            val payload = dependencies.json.decodeFromString<HealthResponse>(response.bodyAsText())
            assertThat(payload).isEqualTo(HealthResponse(status = "ready"))
        }

    @Test
    fun `GET health ready returns 503 ProblemDetails when ReadinessCheck returns false`() =
        testApplication {
            val dependencies = AppDependencies.default(readinessCheck = ReadinessCheck { false })
            application {
                module(dependencies)
            }

            val response =
                client.get("/health/ready") {
                    header(CorrelationId.HEADER_NAME, "ready-down-1")
                }

            assertThat(response.status).isEqualTo(HttpStatusCode.ServiceUnavailable)
            assertThat(response.contentType()?.withoutParameters())
                .isEqualTo(ContentType.Application.ProblemJson)
            assertThat(response.headers[CorrelationId.HEADER_NAME]).isEqualTo("ready-down-1")

            val problem = dependencies.json.decodeFromString<ProblemDetails>(response.bodyAsText())
            assertThat(problem).isEqualTo(
                ProblemDetails(
                    type = "https://tempo.mandrecode.com/errors/service-unavailable",
                    title = "Service Unavailable",
                    status = 503,
                    detail = "Service dependencies are not ready.",
                    instance = "/health/ready",
                    code = ErrorCode.SERVICE_UNAVAILABLE,
                    retryable = true,
                    correlationId = "ready-down-1",
                ),
            )
        }

    @Test
    fun `GET health ready returns 503 ProblemDetails without leaking exception message when check throws`() =
        testApplication {
            val dependencies =
                AppDependencies.default(
                    readinessCheck =
                        ReadinessCheck {
                            error("postgres auth failed for password=ultra-secret")
                        },
                )
            application {
                module(dependencies)
            }

            val response = client.get("/health/ready")

            assertThat(response.status).isEqualTo(HttpStatusCode.ServiceUnavailable)
            assertThat(response.contentType()?.withoutParameters())
                .isEqualTo(ContentType.Application.ProblemJson)

            val rawBody = response.bodyAsText()
            assertThat(rawBody).doesNotContain("ultra-secret")
            val problem = dependencies.json.decodeFromString<ProblemDetails>(rawBody)
            assertThat(problem.code).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE)
            assertThat(problem.retryable).isTrue()
            assertThat(problem.correlationId).isEqualTo(response.headers[CorrelationId.HEADER_NAME])
        }

    @Test
    fun `GET health ready returns 503 ProblemDetails when ReadinessCheck exceeds READINESS_TIMEOUT_MS`() =
        testApplication {
            val shortTimeoutConfig =
                AppConfig.fromEnv(
                    mapOf(
                        AppConfig.ENV_TEMPO_ENV to "development",
                        AppConfig.ENV_READINESS_TIMEOUT_MS to "50",
                    ),
                )
            val dependencies =
                AppDependencies.default(
                    config = shortTimeoutConfig,
                    readinessCheck =
                        ReadinessCheck {
                            delay(5_000)
                            true
                        },
                )
            application {
                module(dependencies)
            }

            val response =
                client.get("/health/ready") {
                    header(CorrelationId.HEADER_NAME, "ready-timeout-1")
                }

            assertThat(response.status).isEqualTo(HttpStatusCode.ServiceUnavailable)
            assertThat(response.contentType()?.withoutParameters())
                .isEqualTo(ContentType.Application.ProblemJson)
            assertThat(response.headers[CorrelationId.HEADER_NAME]).isEqualTo("ready-timeout-1")

            val problem = dependencies.json.decodeFromString<ProblemDetails>(response.bodyAsText())
            assertThat(problem).isEqualTo(
                ProblemDetails(
                    type = "https://tempo.mandrecode.com/errors/service-unavailable",
                    title = "Service Unavailable",
                    status = 503,
                    detail = "Service readiness check timed out.",
                    instance = "/health/ready",
                    code = ErrorCode.SERVICE_UNAVAILABLE,
                    retryable = true,
                    correlationId = "ready-timeout-1",
                ),
            )
        }

    @Test
    fun `AppDependencies withDatabase wires DatabaseHealthCheck into GET health ready`() =
        testApplication {
            val databaseClient = mockk<DatabaseClient>()
            coEvery { databaseClient.isHealthy() } returnsMany listOf(true, false)
            val dependencies =
                AppDependencies.withDatabase(
                    config = AppConfig.devDefaults(),
                    databaseHealthCheck = DatabaseHealthCheck(databaseClient),
                )
            application {
                module(dependencies)
            }

            val healthy = client.get("/health/ready")
            assertThat(healthy.status).isEqualTo(HttpStatusCode.OK)

            val unhealthy = client.get("/health/ready")
            assertThat(unhealthy.status).isEqualTo(HttpStatusCode.ServiceUnavailable)
            assertThat(unhealthy.contentType()?.withoutParameters())
                .isEqualTo(ContentType.Application.ProblemJson)
        }
}
