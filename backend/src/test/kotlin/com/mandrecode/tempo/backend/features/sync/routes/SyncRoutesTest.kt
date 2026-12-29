package com.mandrecode.tempo.backend.features.sync.routes

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.ProblemDetails
import com.mandrecode.tempo.backend.core.http.RollingWindowRateLimiter
import com.mandrecode.tempo.backend.core.http.SyncCursorExpiredException
import com.mandrecode.tempo.backend.features.accounts.auth.TokenService
import com.mandrecode.tempo.backend.features.sync.application.SyncRateLimiters
import com.mandrecode.tempo.backend.features.sync.application.SyncService
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
import com.mandrecode.tempo.backend.features.sync.dto.SyncPullResponseDto
import com.mandrecode.tempo.backend.features.sync.dto.SyncPushResponseDto
import com.mandrecode.tempo.backend.module
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import io.mockk.coEvery
import io.mockk.mockk
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.time.Duration.Companion.minutes

class SyncRoutesTest {
    private val config = AppConfig.localDefaults()
    private val tokenService = TokenService.fromConfig(config)
    private val json = AppDependencies.defaultJson()
    private val accountId = UUID.randomUUID()
    private val deviceId = UUID.randomUUID()

    private fun bearerToken(): String = "Bearer ${tokenService.issueAccessToken(accountId, deviceId).token}"

    @Test
    fun `unauthenticated pull and push return 401 problem json`() =
        testApplication {
            application {
                module(AppDependencies.default(config = config, tokenService = tokenService, syncService = mockk()))
            }

            val pullRes = client.get("/v1/sync/pull")
            assertThat(pullRes.status).isEqualTo(HttpStatusCode.Unauthorized)
            val pullProblem = json.decodeFromString(ProblemDetails.serializer(), pullRes.bodyAsText())
            assertThat(pullProblem.code).isEqualTo(ErrorCode.UNAUTHORIZED)

            val pushRes = client.post("/v1/sync/push")
            assertThat(pushRes.status).isEqualTo(HttpStatusCode.Unauthorized)
        }

    @Test
    fun `pull validates query parameters and returns no-store header`() =
        testApplication {
            val service = mockk<SyncService>()
            coEvery {
                service.pull(any(), isNull(), 50, false)
            } returns
                SyncPullResponseDto(
                    cursor = "cur.sig",
                    hasMore = false,
                    serverTime = "2026-07-21T10:05:00Z",
                    changes = emptyList(),
                    memberships = emptyList(),
                )
            application {
                module(AppDependencies.default(config = config, tokenService = tokenService, syncService = service))
            }

            val ok =
                client.get("/v1/sync/pull?limit=50&fullResync=false") {
                    header(HttpHeaders.Authorization, bearerToken())
                    header("X-Request-Id", "req-sync-1")
                }
            assertThat(ok.status).isEqualTo(HttpStatusCode.OK)
            assertThat(ok.headers[HttpHeaders.CacheControl]).isEqualTo("no-store")
            assertThat(ok.headers["X-Request-Id"]).isEqualTo("req-sync-1")

            val badLimit =
                client.get("/v1/sync/pull?limit=abc") {
                    header(HttpHeaders.Authorization, bearerToken())
                }
            assertThat(badLimit.status).isEqualTo(HttpStatusCode.BadRequest)

            val badFullResync =
                client.get("/v1/sync/pull?fullResync=maybe") {
                    header(HttpHeaders.Authorization, bearerToken())
                }
            assertThat(badFullResync.status).isEqualTo(HttpStatusCode.BadRequest)

            val emptyCursor =
                client.get("/v1/sync/pull?cursor=") {
                    header(HttpHeaders.Authorization, bearerToken())
                }
            assertThat(emptyCursor.status).isEqualTo(HttpStatusCode.BadRequest)
        }

    @Test
    fun `pull maps expired cursor to 410 SYNC_CURSOR_EXPIRED`() =
        testApplication {
            val service = mockk<SyncService>()
            coEvery {
                service.pull(any(), "old.sig", 100, false)
            } throws SyncCursorExpiredException()
            application {
                module(AppDependencies.default(config = config, tokenService = tokenService, syncService = service))
            }

            val res =
                client.get("/v1/sync/pull?cursor=old.sig") {
                    header(HttpHeaders.Authorization, bearerToken())
                }
            assertThat(res.status).isEqualTo(HttpStatusCode.Gone)
            val problem = json.decodeFromString(ProblemDetails.serializer(), res.bodyAsText())
            assertThat(problem.code).isEqualTo(ErrorCode.SYNC_CURSOR_EXPIRED)
        }

    @Test
    fun `push enforces 1 MiB body limit and returns no-store header on success`() =
        testApplication {
            val service = mockk<SyncService>()
            coEvery {
                service.push(any(), any())
            } returns
                SyncPushResponseDto(
                    idempotencyKey = UUID.randomUUID().toString(),
                    serverTime = "2026-07-21T10:05:00Z",
                    cursor = "cur.sig",
                    results = emptyList(),
                )
            application {
                module(AppDependencies.default(config = config, tokenService = tokenService, syncService = service))
            }

            val ok =
                client.post("/v1/sync/push") {
                    header(HttpHeaders.Authorization, bearerToken())
                    contentType(ContentType.Application.Json)
                    setBody("{}")
                }
            assertThat(ok.status).isEqualTo(HttpStatusCode.OK)
            assertThat(ok.headers[HttpHeaders.CacheControl]).isEqualTo("no-store")

            val oversized =
                client.post("/v1/sync/push") {
                    header(HttpHeaders.Authorization, bearerToken())
                    contentType(ContentType.Application.Json)
                    setBody("x".repeat(SyncConstants.MAX_PUSH_BODY_BYTES + 1))
                }
            assertThat(oversized.status).isEqualTo(HttpStatusCode.BadRequest)
            val problem = json.decodeFromString(ProblemDetails.serializer(), oversized.bodyAsText())
            assertThat(problem.code).isEqualTo(ErrorCode.INVALID_REQUEST)
        }

    @Test
    fun `rate limit returns 429 RATE_LIMITED with Retry-After`() =
        testApplication {
            val service = mockk<SyncService>()
            coEvery {
                service.pull(any(), isNull(), 100, false)
            } returns
                SyncPullResponseDto(
                    cursor = "cur.sig",
                    hasMore = false,
                    serverTime = "2026-07-21T10:05:00Z",
                    changes = emptyList(),
                    memberships = emptyList(),
                )
            val tightLimiters =
                SyncRateLimiters(
                    syncPull = RollingWindowRateLimiter(maxRequests = 1, window = 1.minutes),
                    syncPush = RollingWindowRateLimiter(maxRequests = 1, window = 1.minutes),
                )
            application {
                module(
                    AppDependencies.default(
                        config = config,
                        tokenService = tokenService,
                        syncService = service,
                        syncRateLimiters = tightLimiters,
                    ),
                )
            }

            assertThat(
                client.get("/v1/sync/pull") { header(HttpHeaders.Authorization, bearerToken()) }.status,
            ).isEqualTo(HttpStatusCode.OK)

            val limited = client.get("/v1/sync/pull") { header(HttpHeaders.Authorization, bearerToken()) }
            assertThat(limited.status).isEqualTo(HttpStatusCode.TooManyRequests)
            assertThat(limited.headers[HttpHeaders.RetryAfter]).isNotNull()
        }

    @Test
    fun `missing syncService returns 503 SERVICE_UNAVAILABLE`() =
        testApplication {
            application {
                module(AppDependencies.default(config = config, tokenService = tokenService, syncService = null))
            }

            val res = client.get("/v1/sync/pull") { header(HttpHeaders.Authorization, bearerToken()) }
            assertThat(res.status).isEqualTo(HttpStatusCode.ServiceUnavailable)
        }
}
