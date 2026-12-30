package com.mandrecode.tempo.backend.features.sharing

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.db.DatabaseHealthCheck
import com.mandrecode.tempo.backend.core.db.PostgresDatabaseClient
import com.mandrecode.tempo.backend.core.db.PostgresTestHarness
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.http.ProblemDetails
import com.mandrecode.tempo.backend.features.accounts.auth.TokenService
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresAccountRepository
import com.mandrecode.tempo.backend.features.accounts.dto.AccountExportResponse
import com.mandrecode.tempo.backend.features.sharing.data.repository.PostgresSharingLifecycleRepository
import com.mandrecode.tempo.backend.features.sharing.dto.CategoryMemberDto
import com.mandrecode.tempo.backend.features.sharing.dto.CategoryMemberListResponseDto
import com.mandrecode.tempo.backend.features.sharing.dto.SharedCategorySummaryDto
import com.mandrecode.tempo.backend.features.sync.data.repository.PostgresCategoryMembershipRepository
import com.mandrecode.tempo.backend.features.sync.data.table.SyncCategoriesTable
import com.mandrecode.tempo.backend.features.sync.data.table.SyncTombstonesTable
import com.mandrecode.tempo.backend.features.sync.domain.model.CategoryRole
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncConstants
import com.mandrecode.tempo.backend.features.sync.dto.SyncPullResponseDto
import com.mandrecode.tempo.backend.module
import io.ktor.client.HttpClient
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
import kotlinx.coroutines.test.runTest
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.util.UUID
import kotlin.time.Instant

@Tag("integration")
@Testcontainers
class SharingPostgresIntegrationTest {
    @Container
    private val postgres: PostgreSQLContainer = PostgresTestHarness.createContainer()

    private lateinit var dbClient: PostgresDatabaseClient
    private lateinit var accountRepo: PostgresAccountRepository
    private lateinit var membershipRepo: PostgresCategoryMembershipRepository
    private lateinit var lifecycleRepo: PostgresSharingLifecycleRepository
    private lateinit var config: AppConfig
    private lateinit var tokenService: TokenService
    private val json = AppDependencies.defaultJson()

    private data class UserSession(
        val accountId: UUID,
        val deviceId: UUID,
        val bearer: String,
    )

    @BeforeEach
    fun setUp() {
        PostgresTestHarness.provisionAndMigrate(postgres)
        dbClient = PostgresTestHarness.createAppClient(postgres, maximumPoolSize = 6)
        accountRepo = PostgresAccountRepository(dbClient)
        membershipRepo = PostgresCategoryMembershipRepository()
        lifecycleRepo = PostgresSharingLifecycleRepository()
        config = AppConfig.localDefaults()
        tokenService = TokenService.fromConfig(config)
    }

    @AfterEach
    fun tearDown() {
        if (::dbClient.isInitialized) {
            dbClient.close()
        }
    }

    private fun testDeps(): AppDependencies =
        AppDependencies.withDatabase(
            config = config,
            databaseClient = dbClient,
            databaseHealthCheck = DatabaseHealthCheck(dbClient),
        )

    private suspend fun createUser(): UserSession {
        val accountId = UUID.randomUUID()
        val deviceId = UUID.randomUUID()
        accountRepo.createWithInitialDevice(
            accountId = accountId,
            deviceId = deviceId,
            refreshTokenHash = "hash-$deviceId",
            now = Instant.parse("2026-07-21T10:00:00Z"),
        )
        val token = tokenService.issueAccessToken(accountId, deviceId).token
        return UserSession(accountId, deviceId, "Bearer $token")
    }

    private suspend fun addMember(
        accountId: UUID,
        categoryUid: UUID,
        role: CategoryRole,
        joinedAt: Instant,
    ) {
        dbClient.inAccountTransaction(accountId) {
            membershipRepo.upsertMembership(this, categoryUid, role, joinedAt)
        }
    }

    private suspend fun HttpClient.share(
        bearer: String,
        categoryUid: UUID,
        name: String,
    ) = post("/v1/categories/$categoryUid/share") {
        header(HttpHeaders.Authorization, bearer)
        contentType(ContentType.Application.Json)
        setBody("""{"name":"$name"}""")
    }

    @Test
    fun `share rejects Inbox and enforces owner idempotency`() =
        testApplication {
            application { module(testDeps()) }
            val owner = createUser()
            val categoryUid = UUID.randomUUID()

            val inboxRes = client.share(owner.bearer, SyncConstants.INBOX_CATEGORY_UID, "Inbox")
            assertThat(inboxRes.status).isEqualTo(HttpStatusCode.UnprocessableEntity)
            val problem = json.decodeFromString(ProblemDetails.serializer(), inboxRes.bodyAsText())
            assertThat(problem.code).isEqualTo(ErrorCode.INBOX_NOT_SHAREABLE)

            val first = client.share(owner.bearer, categoryUid, "Groceries")
            assertThat(first.status).isEqualTo(HttpStatusCode.OK)
            val s1 = json.decodeFromString(SharedCategorySummaryDto.serializer(), first.bodyAsText())
            assertThat(s1.role).isEqualTo(CategoryRole.OWNER)
            assertThat(s1.memberCount).isEqualTo(1)

            val second = client.share(owner.bearer, categoryUid, "Ignored")
            assertThat(second.status).isEqualTo(HttpStatusCode.OK)
            val s2 = json.decodeFromString(SharedCategorySummaryDto.serializer(), second.bodyAsText())
            assertThat(s2.name).isEqualTo("Groceries")
        }

    @Test
    fun `non-member cannot read, sync, hijack, or unshare, and owner can unshare and re-share`() =
        testApplication {
            application { module(testDeps()) }
            val owner = createUser()
            val outsider = createUser()
            val categoryUid = UUID.randomUUID()

            assertThat(client.share(owner.bearer, categoryUid, "Groceries").status).isEqualTo(HttpStatusCode.OK)
            assertThat(client.share(outsider.bearer, categoryUid, "Hijack").status).isEqualTo(HttpStatusCode.Forbidden)

            val outsiderMembers =
                client.get("/v1/categories/$categoryUid/members") {
                    header(HttpHeaders.Authorization, outsider.bearer)
                }
            assertThat(outsiderMembers.status).isEqualTo(HttpStatusCode.NotFound)

            val outsiderPull =
                client.get("/v1/sync/pull") {
                    header(HttpHeaders.Authorization, outsider.bearer)
                }
            val pullDto = json.decodeFromString(SyncPullResponseDto.serializer(), outsiderPull.bodyAsText())
            assertThat(pullDto.changes).isEmpty()
            assertThat(pullDto.memberships).isEmpty()

            val outsiderUnshare =
                client.delete("/v1/categories/$categoryUid/share") {
                    header(HttpHeaders.Authorization, outsider.bearer)
                }
            assertThat(outsiderUnshare.status).isEqualTo(HttpStatusCode.NotFound)

            val unshareRes =
                client.delete("/v1/categories/$categoryUid/share") { header(HttpHeaders.Authorization, owner.bearer) }
            assertThat(unshareRes.status).isEqualTo(HttpStatusCode.NoContent)

            val reShare = client.share(owner.bearer, categoryUid, "Groceries Again")
            assertThat(reShare.status).isEqualTo(HttpStatusCode.OK)
            assertThat(json.decodeFromString(SharedCategorySummaryDto.serializer(), reShare.bodyAsText()).name)
                .isEqualTo("Groceries Again")
        }

    @Test
    fun `role updates, member removal, owner protections, and voluntary leave work end-to-end`() =
        testApplication {
            application { module(testDeps()) }
            val owner = createUser()
            val memberB = createUser()
            val memberC = createUser()
            val categoryUid = UUID.randomUUID()

            client.share(owner.bearer, categoryUid, "Team")
            addMember(memberB.accountId, categoryUid, CategoryRole.EDITOR, Instant.parse("2026-07-21T10:01:00Z"))
            addMember(memberC.accountId, categoryUid, CategoryRole.VIEWER, Instant.parse("2026-07-21T10:02:00Z"))

            val listRes =
                client.get("/v1/categories/$categoryUid/members") { header(HttpHeaders.Authorization, memberB.bearer) }
            val listed = json.decodeFromString(CategoryMemberListResponseDto.serializer(), listRes.bodyAsText())
            assertThat(listed.members.map { it.role })
                .containsExactly(CategoryRole.OWNER, CategoryRole.EDITOR, CategoryRole.VIEWER)
                .inOrder()

            assertThat(
                client
                    .post("/v1/categories/$categoryUid/leave") { header(HttpHeaders.Authorization, owner.bearer) }
                    .status,
            ).isEqualTo(HttpStatusCode.Conflict)
            assertThat(
                client
                    .delete("/v1/categories/$categoryUid/members/${owner.accountId}") {
                        header(HttpHeaders.Authorization, owner.bearer)
                    }.status,
            ).isEqualTo(HttpStatusCode.Conflict)

            val demoteRes =
                client.patch("/v1/categories/$categoryUid/members/${memberB.accountId}") {
                    header(HttpHeaders.Authorization, owner.bearer)
                    contentType(ContentType.Application.Json)
                    setBody("""{"role":"VIEWER"}""")
                }
            assertThat(json.decodeFromString(CategoryMemberDto.serializer(), demoteRes.bodyAsText()).role)
                .isEqualTo(CategoryRole.VIEWER)

            assertThat(
                client
                    .delete("/v1/categories/$categoryUid/members/${memberB.accountId}") {
                        header(HttpHeaders.Authorization, owner.bearer)
                    }.status,
            ).isEqualTo(HttpStatusCode.NoContent)
            assertThat(
                client
                    .get("/v1/categories/$categoryUid/members") { header(HttpHeaders.Authorization, memberB.bearer) }
                    .status,
            ).isEqualTo(HttpStatusCode.NotFound)
            assertThat(
                client
                    .post("/v1/categories/$categoryUid/leave") { header(HttpHeaders.Authorization, memberC.bearer) }
                    .status,
            ).isEqualTo(HttpStatusCode.NoContent)
        }

    @Test
    fun `account deletion transfers ownership and anonymizes actorId, or purges sole-member category`() =
        testApplication {
            application { module(testDeps()) }
            val owner = createUser()
            val earlier = createUser()
            val later = createUser()
            val sharedUid = UUID.randomUUID()
            val soloUid = UUID.randomUUID()

            client.share(owner.bearer, sharedUid, "Shared")
            client.share(owner.bearer, soloUid, "Solo")
            addMember(earlier.accountId, sharedUid, CategoryRole.VIEWER, Instant.parse("2026-07-21T10:01:00Z"))
            addMember(later.accountId, sharedUid, CategoryRole.EDITOR, Instant.parse("2026-07-21T10:02:00Z"))

            val exportRes = client.get("/v1/account/export") { header(HttpHeaders.Authorization, owner.bearer) }
            val exportDto = json.decodeFromString(AccountExportResponse.serializer(), exportRes.bodyAsText())
            assertThat(exportDto.backup.categories).hasSize(2)
            assertThat(
                exportDto.backup.categories
                    .first()
                    .keys,
            ).containsAtLeast(
                "id",
                "uid",
                "name",
                "isDefault",
                "sortOrder",
                "sectionsEnabled",
                "rank",
                "createdAt",
                "updatedAt",
            )

            assertThat(
                client.delete("/v1/account") { header(HttpHeaders.Authorization, owner.bearer) }.status,
            ).isEqualTo(HttpStatusCode.NoContent)

            val earlierRole =
                dbClient.inAccountTransaction(earlier.accountId) {
                    membershipRepo.findRole(this, sharedUid)
                }
            assertThat(earlierRole).isEqualTo(CategoryRole.OWNER)

            val fieldMeta =
                dbClient.inAccountTransaction(earlier.accountId) {
                    SyncCategoriesTable
                        .selectAll()
                        .where { SyncCategoriesTable.uid eq sharedUid }
                        .single()[SyncCategoriesTable.fieldMeta]
                }
            assertThat(fieldMeta).doesNotContain(owner.accountId.toString())
        }

    @Test
    fun `merge_category_memberships preserves highest-privilege role`() =
        runTest {
            val source = createUser()
            val target = createUser()
            val catShared = UUID.randomUUID()
            val catSourceOnly = UUID.randomUUID()

            addMember(source.accountId, catShared, CategoryRole.OWNER, Instant.parse("2026-07-21T10:00:00Z"))
            addMember(target.accountId, catShared, CategoryRole.VIEWER, Instant.parse("2026-07-21T10:01:00Z"))
            addMember(source.accountId, catSourceOnly, CategoryRole.EDITOR, Instant.parse("2026-07-21T10:02:00Z"))

            dbClient.inAccountTransaction(source.accountId) {
                lifecycleRepo.mergeMemberships(this, source.accountId, target.accountId)
            }

            assertThat(dbClient.inAccountTransaction(target.accountId) { membershipRepo.findRole(this, catShared) })
                .isEqualTo(CategoryRole.OWNER)
            assertThat(dbClient.inAccountTransaction(target.accountId) { membershipRepo.findRole(this, catSourceOnly) })
                .isEqualTo(CategoryRole.EDITOR)
        }

    @Test
    fun `deleted shared category returns 404 on sharing endpoints without purging tombstone`() =
        testApplication {
            application { module(testDeps()) }
            val owner = createUser()
            val member = createUser()
            val categoryUid = UUID.randomUUID()

            client.share(owner.bearer, categoryUid, "Gone Soon")
            addMember(member.accountId, categoryUid, CategoryRole.EDITOR, Instant.parse("2026-07-21T10:01:00Z"))

            // Simulate category DELETE leaving category_memberships + sync_tombstones intact.
            dbClient.inAccountTransaction(owner.accountId) {
                SyncCategoriesTable.deleteWhere { SyncCategoriesTable.uid eq categoryUid }
                SyncTombstonesTable.insert { row ->
                    row[uid] = categoryUid
                    row[entityType] = "CATEGORY"
                    row[SyncTombstonesTable.categoryUid] = categoryUid
                    row[version] = 2L
                    row[deletedAtMs] = 1_784_628_200_000L
                    row[purgedAfter] = Instant.parse("2027-01-20T00:00:00Z")
                    row[changeTxid] = "1"
                    row[changeSeq] = 9999L
                }
            }

            assertThat(
                client
                    .get("/v1/categories/$categoryUid/members") { header(HttpHeaders.Authorization, owner.bearer) }
                    .status,
            ).isEqualTo(HttpStatusCode.NotFound)
            assertThat(
                client
                    .patch("/v1/categories/$categoryUid/members/${member.accountId}") {
                        header(HttpHeaders.Authorization, owner.bearer)
                        contentType(ContentType.Application.Json)
                        setBody("""{"role":"VIEWER"}""")
                    }.status,
            ).isEqualTo(HttpStatusCode.NotFound)
            assertThat(
                client
                    .delete("/v1/categories/$categoryUid/members/${member.accountId}") {
                        header(HttpHeaders.Authorization, owner.bearer)
                    }.status,
            ).isEqualTo(HttpStatusCode.NotFound)
            assertThat(
                client
                    .post("/v1/categories/$categoryUid/leave") { header(HttpHeaders.Authorization, member.bearer) }
                    .status,
            ).isEqualTo(HttpStatusCode.NotFound)
            assertThat(
                client
                    .delete("/v1/categories/$categoryUid/share") { header(HttpHeaders.Authorization, owner.bearer) }
                    .status,
            ).isEqualTo(HttpStatusCode.NotFound)

            val tombstoneCount =
                dbClient.inAccountTransaction(owner.accountId) {
                    SyncTombstonesTable
                        .selectAll()
                        .where { SyncTombstonesTable.uid eq categoryUid }
                        .count()
                }
            assertThat(tombstoneCount).isEqualTo(1L)
        }

    @Test
    fun `merge_category_memberships rewrites field_meta actorId to target account`() =
        testApplication {
            application { module(testDeps()) }
            val source = createUser()
            val target = createUser()
            val categoryUid = UUID.randomUUID()

            client.share(source.bearer, categoryUid, "Merged Cat")

            dbClient.inAccountTransaction(source.accountId) {
                lifecycleRepo.mergeMemberships(this, source.accountId, target.accountId)
            }

            val fieldMeta =
                dbClient.inAccountTransaction(target.accountId) {
                    SyncCategoriesTable
                        .selectAll()
                        .where { SyncCategoriesTable.uid eq categoryUid }
                        .single()[SyncCategoriesTable.fieldMeta]
                }
            assertThat(fieldMeta).doesNotContain(source.accountId.toString())
            assertThat(fieldMeta).contains(target.accountId.toString())
        }
}
