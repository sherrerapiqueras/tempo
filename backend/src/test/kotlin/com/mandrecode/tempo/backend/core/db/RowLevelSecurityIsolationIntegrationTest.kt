package com.mandrecode.tempo.backend.core.db

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresAccountRepository
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresDeviceRepository
import com.mandrecode.tempo.backend.features.accounts.data.table.AccountsTable
import com.mandrecode.tempo.backend.features.accounts.data.table.DevicesTable
import kotlinx.coroutines.test.runTest
import org.jetbrains.exposed.v1.core.statements.StatementType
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
class RowLevelSecurityIsolationIntegrationTest {
    @Container
    private val postgres: PostgreSQLContainer = PostgresTestHarness.createContainer()

    private lateinit var client: PostgresDatabaseClient
    private lateinit var accountRepository: PostgresAccountRepository
    private lateinit var deviceRepository: PostgresDeviceRepository

    private val baselineTime = Instant.parse("2026-06-01T00:00:00Z")

    @BeforeEach
    fun setUp() {
        PostgresTestHarness.provisionAndMigrate(postgres)
        // Single-connection pool also proves transaction-local `is_local = true` never leaks across
        // pooled connection reuse (matching Neon PgBouncer transaction pooling behavior).
        client = PostgresTestHarness.createAppClient(postgres, maximumPoolSize = 1)
        accountRepository = PostgresAccountRepository(client)
        deviceRepository = PostgresDeviceRepository(client)
    }

    @AfterEach
    fun tearDown() {
        if (::client.isInitialized) {
            client.close()
        }
    }

    @Test
    fun `unqualified queries without an account context return and affect zero rows under tempo_app`() =
        runTest {
            val accountA = accountRepository.create(now = baselineTime)
            val deviceA =
                deviceRepository.register(
                    accountId = accountA.id,
                    refreshTokenHash = "sha256:account-a",
                    now = baselineTime,
                )

            // Immediately after an account-scoped transaction on the same single pooled connection,
            // inSystemTransaction must observe zero tenant context and zero rows.
            client.inSystemTransaction {
                val activeAccountId =
                    transaction.exec(
                        stmt = "SELECT app_current_account_id()",
                        explicitStatementType = StatementType.SELECT,
                    ) { rs ->
                        if (rs.next()) rs.getObject(1) else "unexpected"
                    }
                assertThat(activeAccountId).isNull()
                assertThat(AccountsTable.selectAll().toList()).isEmpty()
                assertThat(DevicesTable.selectAll().toList()).isEmpty()
                assertThat(
                    DevicesTable.update { it[refreshTokenHash] = "tampered" },
                ).isEqualTo(0)
                assertThat(DevicesTable.deleteAll()).isEqualTo(0)
                assertThat(AccountsTable.deleteAll()).isEqualTo(0)
            }

            val insertFailure =
                assertThrows<Throwable> {
                    client.inSystemTransaction {
                        DevicesTable.insert { row ->
                            row[id] = UUID.randomUUID()
                            row[accountId] = accountA.id
                            row[refreshTokenHash] = "sha256:unauthorized"
                            row[lastSeenAt] = baselineTime
                            row[createdAt] = baselineTime
                            row[updatedAt] = baselineTime
                        }
                    }
                }
            assertThat(PostgresTestHarness.extractSqlState(insertFailure))
                .isEqualTo(PG_INSUFFICIENT_PRIVILEGE_STATE)

            assertThat(deviceRepository.findById(accountA.id, deviceA.id)).isEqualTo(deviceA)
        }

    @Test
    fun `Account A cannot read or insert Account B rows even with unqualified SQL`() =
        runTest {
            val accountA = accountRepository.create(now = baselineTime)
            val accountB = accountRepository.create(now = baselineTime)
            val deviceA =
                deviceRepository.register(
                    accountId = accountA.id,
                    refreshTokenHash = "sha256:device-a-original",
                    now = baselineTime,
                )
            deviceRepository.register(
                accountId = accountB.id,
                refreshTokenHash = "sha256:device-b-original",
                now = baselineTime,
            )

            // Unqualified SELECT under Account A sees ONLY Account A and Device A.
            client.inAccountTransaction(accountA.id) {
                val visibleAccounts = AccountsTable.selectAll().map { it[AccountsTable.id] }
                val visibleDevices = DevicesTable.selectAll().map { it[DevicesTable.id] }
                assertThat(visibleAccounts).containsExactly(accountA.id)
                assertThat(visibleDevices).containsExactly(deviceA.id)
            }

            // Cross-account INSERT under Account A targeting Account B is rejected by RLS WITH CHECK.
            val crossInsertError =
                assertThrows<Throwable> {
                    client.inAccountTransaction(accountA.id) {
                        DevicesTable.insert { row ->
                            row[id] = UUID.randomUUID()
                            row[accountId] = accountB.id
                            row[refreshTokenHash] = "sha256:cross-tenant-insert"
                            row[lastSeenAt] = baselineTime
                            row[createdAt] = baselineTime
                            row[updatedAt] = baselineTime
                        }
                    }
                }
            assertThat(PostgresTestHarness.extractSqlState(crossInsertError))
                .isEqualTo(PG_INSUFFICIENT_PRIVILEGE_STATE)
        }

    @Test
    fun `Account A cannot update, reassign, or delete Account B rows even with unqualified SQL`() =
        runTest {
            val accountA = accountRepository.create(now = baselineTime)
            val accountB = accountRepository.create(now = baselineTime)
            deviceRepository.register(
                accountId = accountA.id,
                refreshTokenHash = "sha256:device-a-original",
                now = baselineTime,
            )
            val deviceB =
                deviceRepository.register(
                    accountId = accountB.id,
                    refreshTokenHash = "sha256:device-b-original",
                    now = baselineTime,
                )

            // Unqualified UPDATE under Account A modifies ONLY Device A; Device B is untouched.
            val updatedCount =
                client.inAccountTransaction(accountA.id) {
                    DevicesTable.update { row ->
                        row[refreshTokenHash] = "sha256:device-a-updated"
                    }
                }
            assertThat(updatedCount).isEqualTo(1)
            assertThat(deviceRepository.findById(accountB.id, deviceB.id)?.refreshTokenHash)
                .isEqualTo("sha256:device-b-original")

            // Attempting to reassign Account A's device to Account B is rejected by RLS WITH CHECK.
            val reassignError =
                assertThrows<Throwable> {
                    client.inAccountTransaction(accountA.id) {
                        DevicesTable.update { row ->
                            row[accountId] = accountB.id
                        }
                    }
                }
            assertThat(PostgresTestHarness.extractSqlState(reassignError))
                .isEqualTo(PG_INSUFFICIENT_PRIVILEGE_STATE)

            // Unqualified DELETE on devices & accounts under Account A deletes ONLY Account A's rows.
            val deletedDevices = client.inAccountTransaction(accountA.id) { DevicesTable.deleteAll() }
            val deletedAccounts = client.inAccountTransaction(accountA.id) { AccountsTable.deleteAll() }
            assertThat(deletedDevices).isEqualTo(1)
            assertThat(deletedAccounts).isEqualTo(1)

            // Account B and Device B survive completely intact.
            assertThat(accountRepository.findById(accountB.id)).isEqualTo(accountB)
            assertThat(deviceRepository.findById(accountB.id, deviceB.id)).isEqualTo(deviceB)
            assertThat(accountRepository.findById(accountA.id)).isNull()
        }
}
