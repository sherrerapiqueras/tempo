package com.mandrecode.tempo.backend.features.sharing.routes

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.ProblemDetails
import com.mandrecode.tempo.backend.features.accounts.auth.TokenService
import com.mandrecode.tempo.backend.features.sharing.application.SharingService
import com.mandrecode.tempo.backend.features.sharing.dto.CategoryMemberDto
import com.mandrecode.tempo.backend.features.sharing.dto.CategoryMemberListResponseDto
import com.mandrecode.tempo.backend.features.sharing.dto.SharedCategorySummaryDto
import com.mandrecode.tempo.backend.features.sync.domain.model.CategoryRole
import com.mandrecode.tempo.backend.module
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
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

class SharingRoutesTest {
    private val config = AppConfig.localDefaults()
    private val tokenService = TokenService.fromConfig(config)
    private val json = AppDependencies.defaultJson()
    private val accountId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val memberId = UUID.fromString("33333333-3333-4333-8333-333333333333")
    private val deviceId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val categoryUid = UUID.fromString("550e8400-e29b-41d4-a716-446655440000")

    private fun bearer(): String = "Bearer ${tokenService.issueAccessToken(accountId, deviceId).token}"

    private fun mockService(): SharingService {
        val service = mockk<SharingService>()
        val summary =
            SharedCategorySummaryDto(
                categoryUid = categoryUid.toString(),
                name = "Groceries",
                color = "#4CAF50",
                icon = "cart",
                role = CategoryRole.OWNER,
                version = 1L,
                rank = "a0",
                sharedAt = "2026-07-21T10:00:00Z",
                memberCount = 1,
            )
        val memberDto =
            CategoryMemberDto(
                accountId = memberId.toString(),
                role = CategoryRole.VIEWER,
                joinedAt = "2026-07-21T10:05:00Z",
                isCurrent = false,
            )
        coEvery { service.shareCategory(any(), categoryUid, any()) } returns summary
        coEvery { service.listMembers(any(), categoryUid) } returns
            CategoryMemberListResponseDto(categoryUid.toString(), listOf(memberDto))
        coEvery { service.updateMemberRole(any(), categoryUid, memberId, any()) } returns memberDto
        coEvery { service.removeMember(any(), categoryUid, memberId) } returns Unit
        coEvery { service.leaveCategory(any(), categoryUid) } returns Unit
        coEvery { service.unshareCategory(any(), categoryUid) } returns Unit
        return service
    }

    @Test
    fun `unauthenticated requests return 401`() =
        testApplication {
            application { module(AppDependencies.default(config = config)) }
            val response = client.get("/v1/categories/$categoryUid/members")
            assertThat(response.status).isEqualTo(HttpStatusCode.Unauthorized)
        }

    @Test
    fun `unconfigured sharing service returns 503`() =
        testApplication {
            application { module(AppDependencies.default(config = config, sharingService = null)) }
            val response =
                client.get("/v1/categories/$categoryUid/members") {
                    header(HttpHeaders.Authorization, bearer())
                }
            assertThat(response.status).isEqualTo(HttpStatusCode.ServiceUnavailable)
        }

    @Test
    fun `malformed UUID path param returns 400 INVALID_REQUEST`() =
        testApplication {
            val service = mockk<SharingService>(relaxed = true)
            application { module(AppDependencies.default(config = config, sharingService = service)) }
            val response =
                client.post("/v1/categories/not-a-uuid/leave") {
                    header(HttpHeaders.Authorization, bearer())
                }
            assertThat(response.status).isEqualTo(HttpStatusCode.BadRequest)
            val problem = json.decodeFromString(ProblemDetails.serializer(), response.bodyAsText())
            assertThat(problem.code).isEqualTo(ErrorCode.INVALID_REQUEST)
        }

    @Test
    fun `share, list, and update routes return 200 with Cache-Control no-store`() =
        testApplication {
            application { module(AppDependencies.default(config = config, sharingService = mockService())) }

            val shareRes =
                client.post("/v1/categories/$categoryUid/share") {
                    header(HttpHeaders.Authorization, bearer())
                    contentType(ContentType.Application.Json)
                    setBody("""{"name":"Groceries"}""")
                }
            assertThat(shareRes.status).isEqualTo(HttpStatusCode.OK)
            assertThat(shareRes.headers[HttpHeaders.CacheControl]).isEqualTo("no-store")

            val listRes =
                client.get("/v1/categories/$categoryUid/members") {
                    header(HttpHeaders.Authorization, bearer())
                }
            assertThat(listRes.status).isEqualTo(HttpStatusCode.OK)
            assertThat(listRes.headers[HttpHeaders.CacheControl]).isEqualTo("no-store")

            val patchRes =
                client.patch("/v1/categories/$categoryUid/members/$memberId") {
                    header(HttpHeaders.Authorization, bearer())
                    contentType(ContentType.Application.Json)
                    setBody("""{"role":"VIEWER"}""")
                }
            assertThat(patchRes.status).isEqualTo(HttpStatusCode.OK)
            assertThat(patchRes.headers[HttpHeaders.CacheControl]).isEqualTo("no-store")
        }

    @Test
    fun `remove, leave, and unshare routes return 204`() =
        testApplication {
            application { module(AppDependencies.default(config = config, sharingService = mockService())) }

            val removeRes =
                client.delete("/v1/categories/$categoryUid/members/$memberId") {
                    header(HttpHeaders.Authorization, bearer())
                }
            assertThat(removeRes.status).isEqualTo(HttpStatusCode.NoContent)

            val leaveRes =
                client.post("/v1/categories/$categoryUid/leave") {
                    header(HttpHeaders.Authorization, bearer())
                }
            assertThat(leaveRes.status).isEqualTo(HttpStatusCode.NoContent)

            val unshareRes =
                client.delete("/v1/categories/$categoryUid/share") {
                    header(HttpHeaders.Authorization, bearer())
                }
            assertThat(unshareRes.status).isEqualTo(HttpStatusCode.NoContent)
        }
}
