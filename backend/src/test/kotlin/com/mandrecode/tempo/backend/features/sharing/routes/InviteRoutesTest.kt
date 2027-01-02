package com.mandrecode.tempo.backend.features.sharing.routes

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.ProblemDetails
import com.mandrecode.tempo.backend.core.http.RollingWindowRateLimiter
import com.mandrecode.tempo.backend.features.accounts.auth.TokenService
import com.mandrecode.tempo.backend.features.sharing.application.InviteRateLimiters
import com.mandrecode.tempo.backend.features.sharing.application.InviteService
import com.mandrecode.tempo.backend.features.sharing.domain.model.ShareableRole
import com.mandrecode.tempo.backend.features.sharing.dto.CategoryInviteCreatedResponseDto
import com.mandrecode.tempo.backend.features.sharing.dto.CategoryInviteDto
import com.mandrecode.tempo.backend.features.sharing.dto.CategoryInviteListResponseDto
import com.mandrecode.tempo.backend.features.sharing.dto.InvitePreviewResponseDto
import com.mandrecode.tempo.backend.features.sharing.dto.InviteRedeemResponseDto
import com.mandrecode.tempo.backend.module
import io.ktor.client.request.delete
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

class InviteRoutesTest {
    private val config = AppConfig.localDefaults()
    private val tokenService = TokenService.fromConfig(config)
    private val json = AppDependencies.defaultJson()
    private val accountId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val deviceId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val categoryUid = UUID.fromString("550e8400-e29b-41d4-a716-446655440000")
    private val inviteId = UUID.fromString("77777777-7777-4777-8777-777777777777")
    private val sampleToken = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789_-abcde"

    private fun bearer(): String = "Bearer ${tokenService.issueAccessToken(accountId, deviceId).token}"

    private fun mockInviteService(): InviteService {
        val service = mockk<InviteService>()
        val inviteDto =
            CategoryInviteDto(
                inviteId = inviteId.toString(),
                categoryUid = categoryUid.toString(),
                role = ShareableRole.EDITOR,
                createdAt = "2026-07-21T10:00:00Z",
                expiresAt = "2026-07-28T10:00:00Z",
                maxUses = 1,
                useCount = 0,
            )
        coEvery { service.createInvite(any(), categoryUid, any()) } returns
            CategoryInviteCreatedResponseDto(
                invite = inviteDto,
                token = sampleToken,
                inviteUrl = "http://localhost:8080/invite#$sampleToken",
            )
        coEvery { service.listInvites(any(), categoryUid) } returns
            CategoryInviteListResponseDto(categoryUid.toString(), listOf(inviteDto))
        coEvery { service.revokeInvite(any(), categoryUid, inviteId) } returns Unit
        coEvery { service.previewInvite(any()) } returns
            InvitePreviewResponseDto(
                categoryName = "Groceries",
                categoryColor = "#4CAF50",
                categoryIcon = "cart",
                role = ShareableRole.EDITOR,
                expiresAt = "2026-07-28T10:00:00Z",
            )
        coEvery { service.redeemInvite(any(), any()) } returns
            InviteRedeemResponseDto(
                categoryUid = categoryUid.toString(),
                categoryName = "Groceries",
                role = ShareableRole.EDITOR,
                joinedAt = "2026-07-21T10:05:00Z",
            )
        return service
    }

    @Test
    fun `all 5 invite routes succeed with Cache-Control no-store`() =
        testApplication {
            application { module(AppDependencies.default(config = config, inviteService = mockInviteService())) }

            val createRes =
                client.post("/v1/categories/$categoryUid/invites") {
                    header(HttpHeaders.Authorization, bearer())
                    contentType(ContentType.Application.Json)
                    setBody("""{"role":"EDITOR","expiresInSeconds":604800,"maxUses":1}""")
                }
            assertThat(createRes.status).isEqualTo(HttpStatusCode.Created)
            assertThat(createRes.headers[HttpHeaders.CacheControl]).isEqualTo("no-store")

            val listRes =
                client.get("/v1/categories/$categoryUid/invites") {
                    header(HttpHeaders.Authorization, bearer())
                }
            assertThat(listRes.status).isEqualTo(HttpStatusCode.OK)
            assertThat(listRes.headers[HttpHeaders.CacheControl]).isEqualTo("no-store")

            val revokeRes =
                client.delete("/v1/categories/$categoryUid/invites/$inviteId") {
                    header(HttpHeaders.Authorization, bearer())
                }
            assertThat(revokeRes.status).isEqualTo(HttpStatusCode.NoContent)

            val previewRes =
                client.post("/v1/invites/preview") {
                    contentType(ContentType.Application.Json)
                    setBody("""{"token":"$sampleToken"}""")
                }
            assertThat(previewRes.status).isEqualTo(HttpStatusCode.OK)
            assertThat(previewRes.headers[HttpHeaders.CacheControl]).isEqualTo("no-store")

            val redeemRes =
                client.post("/v1/invites/redeem") {
                    header(HttpHeaders.Authorization, bearer())
                    contentType(ContentType.Application.Json)
                    setBody("""{"token":"$sampleToken"}""")
                }
            assertThat(redeemRes.status).isEqualTo(HttpStatusCode.OK)
            assertThat(redeemRes.headers[HttpHeaders.CacheControl]).isEqualTo("no-store")
        }

    @Test
    fun `authenticated routes reject missing auth and unconfigured service returns 503`() =
        testApplication {
            application { module(AppDependencies.default(config = config, inviteService = null)) }

            assertThat(client.get("/v1/categories/$categoryUid/invites").status)
                .isEqualTo(HttpStatusCode.Unauthorized)
            assertThat(
                client
                    .post("/v1/invites/redeem") {
                        contentType(ContentType.Application.Json)
                        setBody("""{"token":"$sampleToken"}""")
                    }.status,
            ).isEqualTo(HttpStatusCode.Unauthorized)

            val previewUnavailable =
                client.post("/v1/invites/preview") {
                    contentType(ContentType.Application.Json)
                    setBody("""{"token":"$sampleToken"}""")
                }
            assertThat(previewUnavailable.status).isEqualTo(HttpStatusCode.ServiceUnavailable)
        }

    @Test
    fun `preview and redeem enforce rate limits with Retry-After and RFC 9457 payload`() =
        testApplication {
            val limiters =
                InviteRateLimiters(
                    preview = RollingWindowRateLimiter(maxRequests = 1, window = 1.minutes),
                    redeemAccount = RollingWindowRateLimiter(maxRequests = 1, window = 1.minutes),
                    redeemIp = RollingWindowRateLimiter(maxRequests = 10, window = 1.minutes),
                )
            application {
                module(
                    AppDependencies.default(
                        config = config,
                        inviteService = mockInviteService(),
                        inviteRateLimiters = limiters,
                    ),
                )
            }

            assertThat(
                client
                    .post("/v1/invites/preview") {
                        header(HttpHeaders.XForwardedFor, "198.51.100.1")
                        contentType(ContentType.Application.Json)
                        setBody("""{"token":"$sampleToken"}""")
                    }.status,
            ).isEqualTo(HttpStatusCode.OK)

            val previewLimited =
                client.post("/v1/invites/preview") {
                    header(HttpHeaders.XForwardedFor, "198.51.100.1")
                    contentType(ContentType.Application.Json)
                    setBody("""{"token":"$sampleToken"}""")
                }
            assertThat(previewLimited.status).isEqualTo(HttpStatusCode.TooManyRequests)
            assertThat(previewLimited.headers[HttpHeaders.RetryAfter]).isNotNull()
            val problem = json.decodeFromString(ProblemDetails.serializer(), previewLimited.bodyAsText())
            assertThat(problem.code).isEqualTo(ErrorCode.RATE_LIMITED)
            assertThat(problem.retryable).isTrue()

            assertThat(
                client
                    .post("/v1/invites/redeem") {
                        header(HttpHeaders.Authorization, bearer())
                        contentType(ContentType.Application.Json)
                        setBody("""{"token":"$sampleToken"}""")
                    }.status,
            ).isEqualTo(HttpStatusCode.OK)

            val redeemLimited =
                client.post("/v1/invites/redeem") {
                    header(HttpHeaders.Authorization, bearer())
                    contentType(ContentType.Application.Json)
                    setBody("""{"token":"$sampleToken"}""")
                }
            assertThat(redeemLimited.status).isEqualTo(HttpStatusCode.TooManyRequests)
        }
}
