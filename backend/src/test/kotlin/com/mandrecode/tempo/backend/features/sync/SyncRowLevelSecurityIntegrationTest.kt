package com.mandrecode.tempo.backend.features.sync

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.core.db.PG_INSUFFICIENT_PRIVILEGE_STATE
import com.mandrecode.tempo.backend.core.db.PostgresDatabaseClient
import com.mandrecode.tempo.backend.core.db.PostgresTestHarness
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresAccountRepository
import com.mandrecode.tempo.backend.features.sync.data.table.CategoryMembershipsTable
import com.mandrecode.tempo.backend.features.sync.data.table.SyncCategoriesTable
import com.mandrecode.tempo.backend.features.sync.data.table.SyncPushIdempotencyTable
import com.mandrecode.tempo.backend.features.sync.data.table.SyncScopeRemovalsTable
import com.mandrecode.tempo.backend.features.sync.data.table.SyncTaskSectionsTable
import com.mandrecode.tempo.backend.features.sync.data.table.SyncTasksTable
import com.mandrecode.tempo.backend.features.sync.data.table.SyncTombstonesTable
import kotlinx.coroutines.test.runTest
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteAll
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.util.UUID
import kotlin.time.Instant

@Tag("integration")
@Testcontainers
class SyncRowLevelSecurityIntegrationTest {
    @Container
    private val postgres: PostgreSQLContainer = PostgresTestHarness.createContainer()

    private lateinit var client: PostgresDatabaseClient
    private lateinit var accountRepository: PostgresAccountRepository

    private val baselineTime = Instant.parse("2026-07-01T00:00:00Z")
    private val baselineMs = baselineTime.toEpochMilliseconds()

    @BeforeEach
    fun setUp() {
        PostgresTestHarness.provisionAndMigrate(postgres)
        // Single-connection pool verifies transaction-local RLS never leaks across pooled reuse.
        client = PostgresTestHarness.createAppClient(postgres, maximumPoolSize = 1)
        accountRepository = PostgresAccountRepository(client)
    }

    @AfterEach
    fun tearDown() {
        if (::client.isInitialized) {
            client.close()
        }
    }

    @Test
    fun `unauthenticated queries return and affect zero rows across all sync tables`() =
        runTest {
            val owner = accountRepository.create(now = baselineTime)
            val categoryUid = UUID.randomUUID()
            seedSharedCategoryGraph(owner.id, categoryUid)

            client.inSystemTransaction {
                assertThat(CategoryMembershipsTable.selectAll().toList()).isEmpty()
                assertThat(SyncCategoriesTable.selectAll().toList()).isEmpty()
                assertThat(SyncTaskSectionsTable.selectAll().toList()).isEmpty()
                assertThat(SyncTasksTable.selectAll().toList()).isEmpty()
                assertThat(SyncTombstonesTable.selectAll().toList()).isEmpty()
                assertThat(SyncScopeRemovalsTable.selectAll().toList()).isEmpty()
                assertThat(SyncPushIdempotencyTable.selectAll().toList()).isEmpty()
                assertThat(SyncTasksTable.update { it[title] = "tampered" }).isEqualTo(0)
                assertThat(SyncTasksTable.deleteAll()).isEqualTo(0)
            }
        }

    @Test
    fun `non-member observes zero rows and viewer cannot write`() =
        runTest {
            val owner = accountRepository.create(now = baselineTime)
            val viewer = accountRepository.create(now = baselineTime)
            val outsider = accountRepository.create(now = baselineTime)
            val categoryUid = UUID.randomUUID()
            seedSharedCategoryGraph(owner.id, categoryUid)
            addMembership(viewer.id, categoryUid, "VIEWER")

            // Outsider observes zero rows and cannot insert.
            client.inAccountTransaction(outsider.id) {
                assertThat(SyncCategoriesTable.selectAll().toList()).isEmpty()
                assertThat(SyncTaskSectionsTable.selectAll().toList()).isEmpty()
                assertThat(SyncTasksTable.selectAll().toList()).isEmpty()
                assertThat(SyncTombstonesTable.selectAll().toList()).isEmpty()
                assertThat(SyncScopeRemovalsTable.selectAll().toList()).isEmpty()
            }
            val outsiderInsert =
                assertThrows<Throwable> {
                    client.inAccountTransaction(outsider.id) {
                        insertTask(UUID.randomUUID(), categoryUid, "hijack")
                    }
                }
            assertThat(PostgresTestHarness.extractSqlState(outsiderInsert))
                .isEqualTo(PG_INSUFFICIENT_PRIVILEGE_STATE)

            // Viewer reads rows but cannot insert, update, or delete.
            client.inAccountTransaction(viewer.id) {
                assertThat(SyncCategoriesTable.selectAll().toList()).hasSize(1)
                assertThat(SyncTasksTable.selectAll().toList()).hasSize(1)
                assertThat(SyncTasksTable.update { it[title] = "viewer-edit" }).isEqualTo(0)
                assertThat(SyncTasksTable.deleteAll()).isEqualTo(0)
                assertThat(SyncCategoriesTable.update { it[name] = "viewer-rename" }).isEqualTo(0)
                assertThat(SyncCategoriesTable.deleteAll()).isEqualTo(0)
            }
            val viewerInsert =
                assertThrows<Throwable> {
                    client.inAccountTransaction(viewer.id) {
                        insertTask(UUID.randomUUID(), categoryUid, "viewer-task")
                    }
                }
            assertThat(PostgresTestHarness.extractSqlState(viewerInsert))
                .isEqualTo(PG_INSUFFICIENT_PRIVILEGE_STATE)
        }

    @Test
    fun `editor can mutate children and non-category tombstones but not category row`() =
        runTest {
            val owner = accountRepository.create(now = baselineTime)
            val editor = accountRepository.create(now = baselineTime)
            val categoryUid = UUID.randomUUID()
            seedSharedCategoryGraph(owner.id, categoryUid)
            addMembership(editor.id, categoryUid, "EDITOR")

            client.inAccountTransaction(editor.id) {
                assertThat(SyncCategoriesTable.selectAll().toList()).hasSize(1)
                assertThat(SyncCategoriesTable.update { it[name] = "editor-rename" }).isEqualTo(0)
                assertThat(SyncCategoriesTable.deleteAll()).isEqualTo(0)

                val newTaskUid = UUID.randomUUID()
                insertTask(newTaskUid, categoryUid, "editor-task")
                assertThat(SyncTasksTable.selectAll().toList()).hasSize(2)

                SyncTombstonesTable.insert { row ->
                    row[uid] = UUID.randomUUID()
                    row[entityType] = "TASK"
                    row[SyncTombstonesTable.categoryUid] = categoryUid
                    row[version] = 1
                    row[deletedAtMs] = baselineMs
                    row[purgedAfter] = baselineTime
                    row[changeTxid] = "1"
                    row[changeSeq] = 99
                }
            }

            val categoryTombstoneError =
                assertThrows<Throwable> {
                    client.inAccountTransaction(editor.id) {
                        SyncTombstonesTable.insert { row ->
                            row[uid] = categoryUid
                            row[entityType] = "CATEGORY"
                            row[SyncTombstonesTable.categoryUid] = categoryUid
                            row[version] = 2
                            row[deletedAtMs] = baselineMs
                            row[purgedAfter] = baselineTime
                            row[changeTxid] = "1"
                            row[changeSeq] = 100
                        }
                    }
                }
            assertThat(PostgresTestHarness.extractSqlState(categoryTombstoneError))
                .isEqualTo(PG_INSUFFICIENT_PRIVILEGE_STATE)
        }

    @Test
    fun `cross-category task move requires write membership in both source and destination`() =
        runTest {
            val ownerA = accountRepository.create(now = baselineTime)
            val ownerB = accountRepository.create(now = baselineTime)
            val catA = UUID.randomUUID()
            val catB = UUID.randomUUID()
            val taskUid = UUID.randomUUID()
            seedSharedCategoryGraph(ownerA.id, catA, taskUid)
            seedSharedCategoryGraph(ownerB.id, catB)

            // ownerA lacks membership in catB -> moving task A -> B is blocked by RLS WITH CHECK.
            val forbiddenMove =
                assertThrows<Throwable> {
                    client.inAccountTransaction(ownerA.id) {
                        SyncTasksTable.update({ SyncTasksTable.uid eq taskUid }) { row ->
                            row[categoryUid] = catB
                        }
                    }
                }
            assertThat(PostgresTestHarness.extractSqlState(forbiddenMove))
                .isEqualTo(PG_INSUFFICIENT_PRIVILEGE_STATE)

            // Grant ownerA EDITOR in catB -> move succeeds.
            addMembership(ownerA.id, catB, "EDITOR")
            val moved =
                client.inAccountTransaction(ownerA.id) {
                    SyncTasksTable.update({ SyncTasksTable.uid eq taskUid }) { row ->
                        row[categoryUid] = catB
                    }
                }
            assertThat(moved).isEqualTo(1)
        }

    @Test
    fun `sync_push_idempotency isolates accounts completely`() =
        runTest {
            val accountA = accountRepository.create(now = baselineTime)
            val accountB = accountRepository.create(now = baselineTime)
            val sharedKey = UUID.randomUUID()

            client.inAccountTransaction(accountA.id) {
                SyncPushIdempotencyTable.insert { row ->
                    row[accountId] = accountA.id
                    row[idempotencyKey] = sharedKey
                    row[requestHash] = "a".repeat(64)
                    row[responseJson] = """{"ok":true}"""
                    row[createdAt] = baselineTime
                    row[expiresAt] = baselineTime
                }
            }

            client.inAccountTransaction(accountB.id) {
                assertThat(SyncPushIdempotencyTable.selectAll().toList()).isEmpty()
                assertThat(SyncPushIdempotencyTable.update { it[requestHash] = "b".repeat(64) }).isEqualTo(0)
                assertThat(SyncPushIdempotencyTable.deleteAll()).isEqualTo(0)
            }

            client.inAccountTransaction(accountA.id) {
                val rows = SyncPushIdempotencyTable.selectAll().toList()
                assertThat(rows).hasSize(1)
                assertThat(rows.single()[SyncPushIdempotencyTable.requestHash]).isEqualTo("a".repeat(64))
            }
        }

    private suspend fun seedSharedCategoryGraph(
        ownerAccountId: UUID,
        categoryUid: UUID,
        taskUid: UUID = UUID.randomUUID(),
    ) {
        addMembership(ownerAccountId, categoryUid, "OWNER")
        client.inAccountTransaction(ownerAccountId) {
            SyncCategoriesTable.insert { row ->
                row[uid] = categoryUid
                row[name] = "Shared"
                row[color] = "#4CAF50"
                row[icon] = "list"
                row[sectionsEnabled] = true
                row[rank] = "a0"
                row[createdAtMs] = baselineMs
                row[updatedAtMs] = baselineMs
                row[version] = 1
                row[fieldMeta] = "{}"
                row[changeTxid] = "1"
                row[changeSeq] = 1
            }
            SyncTaskSectionsTable.insert { row ->
                row[uid] = UUID.randomUUID()
                row[SyncTaskSectionsTable.categoryUid] = categoryUid
                row[name] = "Section"
                row[rank] = "a0"
                row[createdAtMs] = baselineMs
                row[updatedAtMs] = baselineMs
                row[version] = 1
                row[fieldMeta] = "{}"
                row[changeTxid] = "1"
                row[changeSeq] = 2
            }
            insertTask(taskUid, categoryUid, "Initial task")
            SyncTombstonesTable.insert { row ->
                row[uid] = UUID.randomUUID()
                row[entityType] = "TASK_SECTION"
                row[SyncTombstonesTable.categoryUid] = categoryUid
                row[version] = 2
                row[deletedAtMs] = baselineMs
                row[purgedAfter] = baselineTime
                row[changeTxid] = "1"
                row[changeSeq] = 4
            }
            SyncScopeRemovalsTable.insert { row ->
                row[SyncScopeRemovalsTable.categoryUid] = categoryUid
                row[uid] = UUID.randomUUID()
                row[entityType] = "TASK"
                row[version] = 2
                row[removedAtMs] = baselineMs
                row[changeTxid] = "1"
                row[changeSeq] = 5
            }
            SyncPushIdempotencyTable.insert { row ->
                row[accountId] = ownerAccountId
                row[idempotencyKey] = UUID.randomUUID()
                row[requestHash] = "0".repeat(64)
                row[responseJson] = "{}"
                row[createdAt] = baselineTime
                row[expiresAt] = baselineTime
            }
        }
    }

    private suspend fun addMembership(
        accountId: UUID,
        categoryUid: UUID,
        role: String,
    ) {
        client.inAccountTransaction(accountId) {
            CategoryMembershipsTable.insert { row ->
                row[CategoryMembershipsTable.categoryUid] = categoryUid
                row[CategoryMembershipsTable.accountId] = accountId
                row[CategoryMembershipsTable.role] = role
                row[joinedAt] = baselineTime
                row[joinedTxid] = "1"
                row[joinedSeq] = 1
            }
        }
    }

    private fun insertTask(
        taskUid: UUID,
        categoryUid: UUID,
        title: String,
    ) {
        SyncTasksTable.insert { row ->
            row[uid] = taskUid
            row[SyncTasksTable.categoryUid] = categoryUid
            row[SyncTasksTable.title] = title
            row[description] = ""
            row[isCompleted] = false
            row[periodicityInterval] = 1
            row[rank] = "a0"
            row[spawnEpoch] = 0
            row[createdAtMs] = baselineMs
            row[updatedAtMs] = baselineMs
            row[version] = 1
            row[fieldMeta] = "{}"
            row[changeTxid] = "1"
            row[changeSeq] = 3
        }
    }
}
