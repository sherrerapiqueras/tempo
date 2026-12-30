package com.mandrecode.tempo.backend.contract

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.http.ApiException
import com.mandrecode.tempo.backend.core.http.ConflictException
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.FieldError
import com.mandrecode.tempo.backend.core.http.ForbiddenException
import com.mandrecode.tempo.backend.core.http.NotFoundException
import com.mandrecode.tempo.backend.core.http.ValidationException
import com.mandrecode.tempo.backend.features.accounts.auth.TokenService
import com.mandrecode.tempo.backend.features.sharing.application.SharingService
import com.mandrecode.tempo.backend.features.sharing.dto.CategoryMemberDto
import com.mandrecode.tempo.backend.features.sharing.dto.CategoryMemberListResponseDto
import com.mandrecode.tempo.backend.features.sharing.dto.ShareCategoryRequestDto
import com.mandrecode.tempo.backend.features.sharing.dto.SharedCategorySummaryDto
import com.mandrecode.tempo.backend.features.sharing.dto.UpdateMemberRoleRequestDto
import com.mandrecode.tempo.backend.features.sync.domain.model.CategoryRole
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
import com.mandrecode.tempo.backend.module
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import io.mockk.coEvery
import io.mockk.mockk
import org.junit.jupiter.api.Test
import java.util.UUID

class SharingRoutesContractTest {
    private val validator = BackendContractValidator.validator
    private val config = AppConfig.localDefaults()
    private val tokenService = TokenService.fromConfig(config)
    private val json = AppDependencies.defaultJson()
    private val accountId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val memberId = UUID.fromString("33333333-3333-4333-8333-333333333333")
    private val deviceId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val categoryUid = UUID.fromString("550e8400-e29b-41d4-a716-446655440000")

    private fun bearer(): String = "Bearer ${tokenService.issueAccessToken(accountId, deviceId).token}"

    private fun happyService(): SharingService {
        val service = mockk<SharingService>()
        val summary =
            SharedCategorySummaryDto(
                categoryUid = categoryUid.toString(),
                name = "Groceries",
                color = "#4CAF50",
                icon = "shopping_cart",
                role = CategoryRole.OWNER,
                version = 1L,
                rank = "a0",
                sharedAt = "2026-07-20T09:15:00Z",
                memberCount = 2,
            )
        val ownerMember =
            CategoryMemberDto(accountId.toString(), CategoryRole.OWNER, "2026-07-20T09:15:00Z", true)
        val otherMember =
            CategoryMemberDto(memberId.toString(), CategoryRole.VIEWER, "2026-07-20T09:20:00Z", false)
        coEvery { service.shareCategory(any(), categoryUid, any()) } returns summary
        coEvery { service.listMembers(any(), categoryUid) } returns
            CategoryMemberListResponseDto(categoryUid.toString(), listOf(ownerMember, otherMember))
        coEvery { service.updateMemberRole(any(), categoryUid, memberId, any()) } returns otherMember
        coEvery { service.removeMember(any(), categoryUid, memberId) } returns Unit
        coEvery { service.leaveCategory(any(), categoryUid) } returns Unit
        coEvery { service.unshareCategory(any(), categoryUid) } returns Unit
        return service
    }

    @Test
    fun `share, list, and patch member conform to OpenAPI 3_1`() =
        testApplication {
            application { module(AppDependencies.default(config = config, sharingService = happyService())) }

            val shareBody =
                json.encodeToString(
                    ShareCategoryRequestDto.serializer(),
                    ShareCategoryRequestDto(
                        name = "Groceries",
                        color = "#4CAF50",
                        icon = "shopping_cart",
                        sectionsEnabled = true,
                        rank = "a0",
                        createdAt = 1_784_538_900_000L,
                    ),
                )
            val shareRes =
                client.post("/v1/categories/$categoryUid/share") {
                    header(HttpHeaders.Authorization, bearer())
                    contentType(ContentType.Application.Json)
                    setBody(shareBody)
                }
            assertThat(shareRes.status).isEqualTo(HttpStatusCode.OK)
            validator.assertValidResponse("/v1/categories/{categoryUid}/share", "POST", shareRes.toContractSnapshot())

            val listRes =
                client.get("/v1/categories/$categoryUid/members") {
                    header(HttpHeaders.Authorization, bearer())
                }
            assertThat(listRes.status).isEqualTo(HttpStatusCode.OK)
            validator.assertValidResponse("/v1/categories/{categoryUid}/members", "GET", listRes.toContractSnapshot())

            val patchBody =
                json.encodeToString(UpdateMemberRoleRequestDto.serializer(), UpdateMemberRoleRequestDto("VIEWER"))
            val patchRes =
                client.patch("/v1/categories/$categoryUid/members/$memberId") {
                    header(HttpHeaders.Authorization, bearer())
                    contentType(ContentType.Application.Json)
                    setBody(patchBody)
                }
            assertThat(patchRes.status).isEqualTo(HttpStatusCode.OK)
            validator.assertValidResponse(
                "/v1/categories/{categoryUid}/members/{accountId}",
                "PATCH",
                patchRes.toContractSnapshot(),
            )
        }

    @Test
    fun `remove member, leave, and unshare conform to OpenAPI 3_1`() =
        testApplication {
            application { module(AppDependencies.default(config = config, sharingService = happyService())) }

            val removeRes =
                client.delete("/v1/categories/$categoryUid/members/$memberId") {
                    header(HttpHeaders.Authorization, bearer())
                }
            assertThat(removeRes.status).isEqualTo(HttpStatusCode.NoContent)
            validator.assertValidResponse(
                "/v1/categories/{categoryUid}/members/{accountId}",
                "DELETE",
                removeRes.toContractSnapshot(),
            )

            val leaveRes =
                client.post("/v1/categories/$categoryUid/leave") {
                    header(HttpHeaders.Authorization, bearer())
                }
            assertThat(leaveRes.status).isEqualTo(HttpStatusCode.NoContent)
            validator.assertValidResponse("/v1/categories/{categoryUid}/leave", "POST", leaveRes.toContractSnapshot())

            val unshareRes =
                client.delete("/v1/categories/$categoryUid/share") {
                    header(HttpHeaders.Authorization, bearer())
                }
            assertThat(unshareRes.status).isEqualTo(HttpStatusCode.NoContent)
            validator.assertValidResponse(
                "/v1/categories/{categoryUid}/share",
                "DELETE",
                unshareRes.toContractSnapshot(),
            )
        }

    @Test
    fun `tombstoned share 422 conforms to OpenAPI 3_1 contract`() =
        testApplication {
            val service = mockk<SharingService>()
            coEvery { service.shareCategory(any(), categoryUid, any()) } throws
                ValidationException(listOf(FieldError("categoryUid", "This category has already been deleted.")))

            application { module(AppDependencies.default(config = config, sharingService = service)) }

            val tombstonedRes =
                client.post("/v1/categories/$categoryUid/share") {
                    header(HttpHeaders.Authorization, bearer())
                    contentType(ContentType.Application.Json)
                    setBody("""{"name":"Deleted"}""")
                }
            assertThat(tombstonedRes.status).isEqualTo(HttpStatusCode.UnprocessableEntity)
            validator.assertValidResponse(
                "/v1/categories/{categoryUid}/share",
                "POST",
                tombstonedRes.toContractSnapshot(),
            )
        }

    @Test
    fun `sharing error responses conform to OpenAPI 3_1 contract`() =
        testApplication {
            val service = mockk<SharingService>()
            val inboxUid = SyncConstants.INBOX_CATEGORY_UID
            coEvery { service.shareCategory(any(), inboxUid, any()) } throws
                ApiException(ErrorCode.INBOX_NOT_SHAREABLE, "Default Inbox cannot be shared.")
            coEvery { service.listMembers(any(), categoryUid) } throws NotFoundException("Not found.")
            coEvery { service.unshareCategory(any(), categoryUid) } throws ForbiddenException("Owner required.")
            coEvery { service.leaveCategory(any(), categoryUid) } throws ConflictException("Owner cannot leave.")

            application { module(AppDependencies.default(config = config, sharingService = service)) }

            val inboxRes =
                client.post("/v1/categories/$inboxUid/share") {
                    header(HttpHeaders.Authorization, bearer())
                    contentType(ContentType.Application.Json)
                    setBody("""{"name":"Inbox"}""")
                }
            assertThat(inboxRes.status).isEqualTo(HttpStatusCode.UnprocessableEntity)
            validator.assertValidResponse("/v1/categories/{categoryUid}/share", "POST", inboxRes.toContractSnapshot())

            val notFoundRes =
                client.get("/v1/categories/$categoryUid/members") {
                    header(HttpHeaders.Authorization, bearer())
                }
            assertThat(notFoundRes.status).isEqualTo(HttpStatusCode.NotFound)
            validator.assertValidResponse(
                "/v1/categories/{categoryUid}/members",
                "GET",
                notFoundRes.toContractSnapshot(),
            )

            val forbiddenRes =
                client.delete("/v1/categories/$categoryUid/share") {
                    header(HttpHeaders.Authorization, bearer())
                }
            assertThat(forbiddenRes.status).isEqualTo(HttpStatusCode.Forbidden)
            validator.assertValidResponse(
                "/v1/categories/{categoryUid}/share",
                "DELETE",
                forbiddenRes.toContractSnapshot(),
            )

            val conflictRes =
                client.post("/v1/categories/$categoryUid/leave") {
                    header(HttpHeaders.Authorization, bearer())
                }
            assertThat(conflictRes.status).isEqualTo(HttpStatusCode.Conflict)
            validator.assertValidResponse(
                "/v1/categories/{categoryUid}/leave",
                "POST",
                conflictRes.toContractSnapshot(),
            )
        }
}
