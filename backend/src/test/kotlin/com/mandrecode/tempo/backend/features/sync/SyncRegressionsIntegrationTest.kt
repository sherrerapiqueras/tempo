package com.mandrecode.tempo.backend.features.sync

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.AppDependencies
import com.mandrecode.tempo.backend.core.config.AppConfig
import com.mandrecode.tempo.backend.core.db.HikariDataSourceFactory
import com.mandrecode.tempo.backend.core.db.PostgresDatabaseClient
import com.mandrecode.tempo.backend.core.db.PostgresTestHarness
import com.mandrecode.tempo.backend.core.http.ErrorCode
import com.mandrecode.tempo.backend.core.observability.BackendMetrics
import com.mandrecode.tempo.backend.features.accounts.auth.TokenService
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresAccountRepository
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresDeviceRepository
import com.mandrecode.tempo.backend.features.sync.application.SyncService
import com.mandrecode.tempo.backend.features.sync.application.SyncStores
import com.mandrecode.tempo.backend.features.sync.data.repository.PostgresCategoryMembershipRepository
import com.mandrecode.tempo.backend.features.sync.data.repository.PostgresSyncIdempotencyRepository
import com.mandrecode.tempo.backend.features.sync.data.repository.PostgresSyncQueryRepository
import com.mandrecode.tempo.backend.features.sync.data.repository.PostgresSyncWriteRepository
import com.mandrecode.tempo.backend.features.sync.data.repository.SyncPurgeMaintenance
import com.mandrecode.tempo.backend.features.sync.data.table.SyncCategoriesTable
import com.mandrecode.tempo.backend.features.sync.domain.model.CategoryRole
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncPushOutcome
import com.mandrecode.tempo.backend.features.sync.domain.service.SyncCursorCodec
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
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import io.mockk.mockk
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.v1.jdbc.insert
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

@Tag("integration")
@Testcontainers
class SyncRegressionsIntegrationTest {
    @Container
    private val postgres: PostgreSQLContainer = PostgresTestHarness.createContainer()

    private lateinit var client: PostgresDatabaseClient
    private lateinit var accountRepo: PostgresAccountRepository
    private lateinit var deviceRepo: PostgresDeviceRepository
    private lateinit var membershipRepo: PostgresCategoryMembershipRepository
    private lateinit var queryRepo: PostgresSyncQueryRepository
    private lateinit var writeRepo: PostgresSyncWriteRepository
    private lateinit var idempotencyRepo: PostgresSyncIdempotencyRepository
    private lateinit var config: AppConfig
    private lateinit var tokenService: TokenService
    private lateinit var cursorCodec: SyncCursorCodec
    private lateinit var nowRef: AtomicReference<Instant>

    private val json = AppDependencies.defaultJson()
    private val baseTime = Instant.parse("2026-07-21T10:00:00Z")
    private val baseMs = baseTime.toEpochMilliseconds()

    @BeforeEach
    fun setUp() {
        PostgresTestHarness.provisionAndMigrate(postgres)
        client = PostgresTestHarness.createAppClient(postgres, maximumPoolSize = 4)
        accountRepo = PostgresAccountRepository(client)
        deviceRepo = PostgresDeviceRepository(client)
        membershipRepo = PostgresCategoryMembershipRepository()
        queryRepo = PostgresSyncQueryRepository(membershipRepo)
        writeRepo = PostgresSyncWriteRepository()
        idempotencyRepo = PostgresSyncIdempotencyRepository()
        config = AppConfig.localDefaults()
        tokenService = TokenService.fromConfig(config)
        cursorCodec = SyncCursorCodec(config.authTokenPepper)
        nowRef = AtomicReference(baseTime)
    }

    @AfterEach
    fun tearDown() {
        if (::client.isInitialized) {
            client.close()
        }
    }

    private fun testDeps(): AppDependencies {
        val metrics = mockk<BackendMetrics>(relaxed = true)
        val stores = SyncStores(client, deviceRepo, membershipRepo, queryRepo, writeRepo, idempotencyRepo)
        val syncService = SyncService(stores, cursorCodec, metrics, json, clock = { nowRef.get() })
        return AppDependencies.default(
            config = config,
            tokenService = tokenService,
            metrics = metrics,
            syncService = syncService,
        )
    }

    private suspend fun createIdentity(): Pair<UUID, String> {
        val account = accountRepo.create(now = baseTime)
        val device = deviceRepo.register(account.id, "hash-${account.id}", now = baseTime)
        return account.id to "Bearer ${tokenService.issueAccessToken(account.id, device.id).token}"
    }

    private suspend fun seedSharedCategory(
        ownerId: UUID,
        name: String = "Groceries",
    ): UUID {
        val categoryUid = UUID.randomUUID()
        client.inAccountTransaction(ownerId) {
            val stamp = writeRepo.allocateChangeStamp(this)
            membershipRepo.upsertMembership(this, categoryUid, CategoryRole.OWNER, baseTime)
            SyncCategoriesTable.insert { row ->
                row[uid] = categoryUid
                row[SyncCategoriesTable.name] = name
                row[color] = "#4CAF50"
                row[icon] = "cart"
                row[sectionsEnabled] = true
                row[rank] = "a0"
                row[createdAtMs] = baseMs
                row[updatedAtMs] = baseMs
                row[version] = 1
                row[fieldMeta] = "{}"
                row[changeTxid] = stamp.txid
                row[changeSeq] = stamp.seq
            }
        }
        return categoryUid
    }

    private suspend fun grantMembership(
        accountId: UUID,
        categoryUid: UUID,
        role: CategoryRole,
    ) {
        client.inAccountTransaction(accountId) {
            membershipRepo.upsertMembership(this, categoryUid, role, nowRef.get())
        }
    }

    private fun taskCreateJson(
        uid: UUID,
        categoryUid: UUID,
        title: String,
        sectionUid: UUID? = null,
        parentTaskUid: UUID? = null,
        nextInstanceUid: UUID? = null,
    ): String {
        val sec = sectionUid?.let { "\"$it\"" } ?: "null"
        val parent = parentTaskUid?.let { "\"$it\"" } ?: "null"
        val next = nextInstanceUid?.let { "\"$it\"" } ?: "null"
        return """
            {"uid":"$uid","entityType":"TASK","operation":"UPSERT","baseVersion":0,
             "clientUpdatedAt":$baseMs,"patch":{"title":"$title","description":"",
             "isCompleted":false,"completedAt":null,"categoryUid":"$categoryUid",
             "sectionUid":$sec,"parentTaskUid":$parent,"priority":"MEDIUM",
             "reminderDate":null,"periodicity":null,"periodicityInterval":1,
             "repeatDays":null,"monthDayOption":null,"periodicityEndDate":null,
             "rank":"a0","nextInstanceUid":$next,"spawnEpoch":0}}
            """.trimIndent()
    }

    private fun pushEnvelope(mutationsJson: String): String {
        val key = UUID.randomUUID()
        return """{"idempotencyKey":"$key","mutations":[$mutationsJson]}"""
    }

    private fun deleteJson(
        uid: UUID,
        entityType: String,
        clientUpdatedAt: Long,
    ): String {
        val op = "DELETE"
        return """{"uid":"$uid","entityType":"$entityType","operation":"$op","clientUpdatedAt":$clientUpdatedAt}"""
    }

    private suspend fun ApplicationTestBuilder.push(
        jwt: String,
        mutationsJson: String,
    ): SyncPushResponseDto {
        val res =
            client.post("/v1/sync/push") {
                header(HttpHeaders.Authorization, jwt)
                contentType(ContentType.Application.Json)
                setBody(pushEnvelope(mutationsJson))
            }
        assertThat(res.status).isEqualTo(HttpStatusCode.OK)
        return json.decodeFromString(SyncPushResponseDto.serializer(), res.bodyAsText())
    }

    private suspend fun ApplicationTestBuilder.pull(
        jwt: String,
        cursor: String? = null,
        limit: Int = 100,
        fullResync: Boolean = false,
    ): SyncPullResponseDto {
        val query =
            buildList {
                cursor?.let { add("cursor=$it") }
                add("limit=$limit")
                if (fullResync) add("fullResync=true")
            }.joinToString("&")
        val res = client.get("/v1/sync/pull?$query") { header(HttpHeaders.Authorization, jwt) }
        assertThat(res.status).isEqualTo(HttpStatusCode.OK)
        return json.decodeFromString(SyncPullResponseDto.serializer(), res.bodyAsText())
    }

    @Test
    fun `fullResync paginates cleanly after purge and removes orphaned category memberships`() =
        testApplication {
            application { module(testDeps()) }
            val (ownerId, ownerJwt) = createIdentity()
            val (viewerId, _) = createIdentity()
            val catUid = seedSharedCategory(ownerId)
            val purgedCatUid = seedSharedCategory(ownerId, name = "Purged")
            grantMembership(viewerId, purgedCatUid, CategoryRole.VIEWER)
            val live1 = UUID.randomUUID()
            val live2 = UUID.randomUUID()
            push(ownerJwt, "${taskCreateJson(live1, catUid, "L1")},${taskCreateJson(live2, catUid, "L2")}")
            push(ownerJwt, deleteJson(purgedCatUid, "CATEGORY", baseMs + 10))

            nowRef.set(baseTime + 181.days)
            val migratorConfig = PostgresTestHarness.migratorConfig(postgres)
            HikariDataSourceFactory.createMigratorDataSource(migratorConfig).use { ds ->
                val purge = SyncPurgeMaintenance.purgeExpired(ds, nowRef.get())
                assertThat(purge.tombstonesDeleted).isEqualTo(1)
                ds.connection.use { conn ->
                    val membershipsSql =
                        "SELECT COUNT(*) FROM public.category_memberships WHERE category_uid = ?::uuid"
                    val remaining =
                        conn.prepareStatement(membershipsSql).use { ps ->
                            ps.setString(1, purgedCatUid.toString())
                            ps.executeQuery().use { rs ->
                                rs.next()
                                rs.getInt(1)
                            }
                        }
                    assertThat(remaining).isEqualTo(0)
                    val watermark =
                        conn.createStatement().use { st ->
                            st.executeQuery("SELECT min_valid_txid::text FROM public.sync_purge_watermark").use { rs ->
                                rs.next()
                                rs.getString(1)
                            }
                        }
                    assertThat(purge.advancedMinValidTxid).isEqualTo(watermark)
                }
            }

            val collected = mutableListOf<String>()
            var page = pull(ownerJwt, limit = 1, fullResync = true)
            collected += page.changes.map { it.uid }
            while (page.hasMore) {
                page = pull(ownerJwt, cursor = page.cursor, limit = 1)
                collected += page.changes.map { it.uid }
            }
            assertThat(collected).containsExactly(catUid.toString(), live1.toString(), live2.toString())
        }

    @Test
    fun `unauthorized upsert on tombstoned entities returns FORBIDDEN`() =
        testApplication {
            application { module(testDeps()) }
            val (ownerId, ownerJwt) = createIdentity()
            val (editorId, editorJwt) = createIdentity()
            val (viewerId, viewerJwt) = createIdentity()
            val catA = seedSharedCategory(ownerId, name = "CatA")
            val tombCat = seedSharedCategory(ownerId, name = "Gone")
            grantMembership(editorId, tombCat, CategoryRole.EDITOR)
            grantMembership(viewerId, catA, CategoryRole.VIEWER)

            val tombTaskUid = UUID.randomUUID()
            push(ownerJwt, taskCreateJson(tombTaskUid, catA, "ToDie"))
            push(ownerJwt, deleteJson(tombTaskUid, "TASK", baseMs + 10))
            push(ownerJwt, deleteJson(tombCat, "CATEGORY", baseMs + 15))

            val viewerUpsert =
                """{"uid":"$tombTaskUid","entityType":"TASK","operation":"UPSERT",""" +
                    """"baseVersion":1,"clientUpdatedAt":${baseMs + 20},"patch":{"title":"X"}}"""
            val editorUpsert =
                """{"uid":"$tombCat","entityType":"CATEGORY","operation":"UPSERT",""" +
                    """"baseVersion":1,"clientUpdatedAt":${baseMs + 20},"patch":{"name":"Revive"}}"""

            assertThat(
                push(viewerJwt, viewerUpsert)
                    .results
                    .single()
                    .error
                    ?.code,
            ).isEqualTo(ErrorCode.FORBIDDEN)
            assertThat(
                push(editorJwt, editorUpsert)
                    .results
                    .single()
                    .error
                    ?.code,
            ).isEqualTo(ErrorCode.FORBIDDEN)
        }

    @Test
    fun `section move rejected, missing baseVersion rejected, and minimal spawn merges`() =
        testApplication {
            application { module(testDeps()) }
            val (ownerId, ownerJwt) = createIdentity()
            val catA = seedSharedCategory(ownerId, name = "CatA")
            val catB = seedSharedCategory(ownerId, name = "CatB")
            val secUid = UUID.randomUUID()
            val secCreate =
                """{"uid":"$secUid","entityType":"TASK_SECTION","operation":"UPSERT","baseVersion":0,""" +
                    """"clientUpdatedAt":$baseMs,"patch":{"categoryUid":"$catA","name":"S","rank":"a0"}}"""
            push(ownerJwt, secCreate)

            val secMove =
                """{"uid":"$secUid","entityType":"TASK_SECTION","operation":"UPSERT",""" +
                    """"baseVersion":1,"clientUpdatedAt":${baseMs + 20},"patch":{"categoryUid":"$catB"}}"""
            val missingTask =
                """{"uid":"${UUID.randomUUID()}","entityType":"TASK","operation":"UPSERT","baseVersion":2,""" +
                    """"clientUpdatedAt":${baseMs + 20},"patch":{"categoryUid":"$catA","sectionUid":null}}"""
            val missingSec =
                """{"uid":"${UUID.randomUUID()}","entityType":"TASK_SECTION","operation":"UPSERT",""" +
                    """"baseVersion":2,"clientUpdatedAt":${baseMs + 20},"patch":{"categoryUid":"$catA","name":"S"}}"""
            val res = push(ownerJwt, "$secMove,$missingTask,$missingSec")
            assertThat(res.results.map { it.error?.code })
                .containsExactly(ErrorCode.VALIDATION_FAILED, ErrorCode.CONFLICT, ErrorCode.CONFLICT)
                .inOrder()

            val spawnUid = UUID.randomUUID()
            val minimalCreate =
                """{"uid":"$spawnUid","entityType":"TASK","operation":"UPSERT","baseVersion":0,""" +
                    """"clientUpdatedAt":${baseMs + 30},"patch":{"title":"Spawn","description":"",""" +
                    """"isCompleted":false,"categoryUid":"$catA","periodicityInterval":1,"rank":"a0","spawnEpoch":0}}"""
            push(ownerJwt, minimalCreate)
            val secondMinimal =
                minimalCreate
                    .replace("\"Spawn\"", "\"Spawn2\"")
                    .replace("${baseMs + 30}", "${baseMs + 40}")
            assertThat(push(ownerJwt, secondMinimal).results.single().status).isEqualTo(SyncPushOutcome.MERGED)
        }

    @Test
    fun `dangling create link clears, orphan persists tombstone, and subtree move cascades`() =
        testApplication {
            application { module(testDeps()) }
            val (ownerId, ownerJwt) = createIdentity()
            val (sourceId, sourceJwt) = createIdentity()
            val catA = seedSharedCategory(ownerId, name = "CatA")
            val catB = seedSharedCategory(ownerId, name = "CatB")
            grantMembership(sourceId, catA, CategoryRole.VIEWER)

            val secUid = UUID.randomUUID()
            val tombTaskUid = UUID.randomUUID()
            val parentUid = UUID.randomUUID()
            val childUid = UUID.randomUUID()
            val secCreate =
                """{"uid":"$secUid","entityType":"TASK_SECTION","operation":"UPSERT","baseVersion":0,""" +
                    """"clientUpdatedAt":$baseMs,"patch":{"categoryUid":"$catA","name":"S","rank":"a0"}}"""
            push(
                ownerJwt,
                listOf(
                    secCreate,
                    taskCreateJson(tombTaskUid, catA, "ToDie"),
                    taskCreateJson(parentUid, catA, "Parent", sectionUid = secUid),
                    taskCreateJson(childUid, catA, "Child", sectionUid = secUid, parentTaskUid = parentUid),
                ).joinToString(","),
            )
            push(ownerJwt, deleteJson(tombTaskUid, "TASK", baseMs + 10))

            val danglingUid = UUID.randomUUID()
            val orphanUid = UUID.randomUUID()
            val links =
                push(
                    ownerJwt,
                    taskCreateJson(danglingUid, catA, "Dangling", nextInstanceUid = tombTaskUid) + "," +
                        taskCreateJson(orphanUid, catA, "Orphan", parentTaskUid = tombTaskUid),
                )
            assertThat(
                links.results[0]
                    .record
                    ?.payload
                    ?.containsKey("nextInstanceUid"),
            ).isFalse()
            assertThat(links.results[1].status).isEqualTo(SyncPushOutcome.TOMBSTONED)

            val sourceBaseline = pull(sourceJwt)
            assertThat(sourceBaseline.changes.single { it.uid == orphanUid.toString() }.deleted).isTrue()

            val moveParent =
                """{"uid":"$parentUid","entityType":"TASK","operation":"UPSERT","baseVersion":1,""" +
                    """"clientUpdatedAt":${baseMs + 50},"patch":{"categoryUid":"$catB","sectionUid":null}}"""
            push(ownerJwt, moveParent)

            val sourceAfterMove = pull(sourceJwt, cursor = sourceBaseline.cursor)
            val removedUids = sourceAfterMove.changes.filter { it.deleted }.map { it.uid }
            assertThat(removedUids).containsExactly(parentUid.toString(), childUid.toString())

            val movedChild = pull(ownerJwt, fullResync = true).changes.single { it.uid == childUid.toString() }
            assertThat(movedChild.deleted).isFalse()
            assertThat(
                movedChild.payload
                    ?.get("categoryUid")
                    ?.jsonPrimitive
                    ?.content,
            ).isEqualTo(catB.toString())
            assertThat(movedChild.payload?.containsKey("sectionUid")).isFalse()
        }

    @Test
    fun `detached child survives stale parent upsert and sparse missing section returns FORBIDDEN`() =
        testApplication {
            application { module(testDeps()) }
            val (ownerId, ownerJwt) = createIdentity()
            val catUid = seedSharedCategory(ownerId, name = "CatA")
            val parentUid = UUID.randomUUID()
            val childUid = UUID.randomUUID()

            val sparseMissingSec =
                """{"uid":"${UUID.randomUUID()}","entityType":"TASK_SECTION","operation":"UPSERT",""" +
                    """"baseVersion":1,"clientUpdatedAt":$baseMs,"patch":{"name":"Missing"}}"""
            val secErr = push(ownerJwt, sparseMissingSec).results.single().error
            assertThat(secErr?.code).isEqualTo(ErrorCode.FORBIDDEN)

            push(
                ownerJwt,
                taskCreateJson(parentUid, catUid, "Parent") + "," +
                    taskCreateJson(childUid, catUid, "Child", parentTaskUid = parentUid),
            )
            val detachChild =
                """{"uid":"$childUid","entityType":"TASK","operation":"UPSERT","baseVersion":1,""" +
                    """"clientUpdatedAt":${baseMs + 100},"patch":{"parentTaskUid":null}}"""
            push(ownerJwt, detachChild)
            push(ownerJwt, deleteJson(parentUid, "TASK", baseMs + 200))

            val staleChildUpsert =
                """{"uid":"$childUid","entityType":"TASK","operation":"UPSERT","baseVersion":1,""" +
                    """"clientUpdatedAt":${baseMs + 50},"patch":{"parentTaskUid":"$parentUid",""" +
                    """"description":"Offline note"}}"""
            val merged = push(ownerJwt, staleChildUpsert).results.single()
            assertThat(merged.status).isEqualTo(SyncPushOutcome.MERGED)
            assertThat(merged.record?.deleted).isFalse()
            assertThat(merged.record?.payload?.containsKey("parentTaskUid")).isFalse()
            val desc =
                merged.record
                    ?.payload
                    ?.get("description")
                    ?.jsonPrimitive
                    ?.content
            assertThat(desc).isEqualTo("Offline note")
        }
}
