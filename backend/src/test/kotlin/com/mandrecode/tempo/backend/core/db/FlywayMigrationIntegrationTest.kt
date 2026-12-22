package com.mandrecode.tempo.backend.core.db

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresAccountRepository
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresDeviceRepository
import kotlinx.coroutines.test.runTest
import org.jetbrains.exposed.v1.core.statements.StatementType
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.sql.Connection
import java.util.UUID

@Tag("integration")
@Testcontainers
class FlywayMigrationIntegrationTest {
    @Container
    private val postgres: PostgreSQLContainer = PostgresTestHarness.createContainer()

    @Test
    fun `Flyway migrates empty database, enforces RLS flags, and is idempotent on re-run`() =
        runTest {
            PostgresTestHarness.provisionRestrictedAppRole(postgres)
            val migrator = DatabaseMigrator()
            val config = PostgresTestHarness.migratorConfig(postgres)

            val firstRun = migrator.migrate(config)
            assertThat(firstRun.migrationsExecuted).isEqualTo(2)
            assertThat(firstRun.targetSchemaVersion).isEqualTo("2")

            val secondRun = migrator.migrate(config)
            assertThat(secondRun.migrationsExecuted).isEqualTo(0)
            assertThat(secondRun.targetSchemaVersion).isEqualTo("2")

            val rlsFlags = queryRlsFlags(config)
            assertThat(rlsFlags).containsEntry("accounts", true to true)
            assertThat(rlsFlags).containsEntry("devices", true to true)

            val deviceRotationColumns = queryDeviceRotationColumns(config)
            assertThat(deviceRotationColumns).containsEntry("previous_refresh_token_hash", "text" to "YES")
            assertThat(deviceRotationColumns).containsEntry(
                "previous_refresh_token_expires_at",
                "timestamp with time zone" to "YES",
            )
        }

    @Test
    fun `tempo_app role has NOBYPASSRLS and cannot execute DDL or read flyway_schema_history`() =
        runTest {
            PostgresTestHarness.provisionAndMigrate(postgres)
            val config = PostgresTestHarness.migratorConfig(postgres)

            HikariDataSourceFactory.createMigratorDataSource(config).use { ds ->
                ds.connection.use { connection ->
                    connection.createStatement().use { stmt ->
                        stmt
                            .executeQuery(
                                "SELECT rolsuper, rolbypassrls FROM pg_roles WHERE rolname = '$TEST_APP_USER'",
                            ).use { rs ->
                                assertThat(rs.next()).isTrue()
                                assertThat(rs.getBoolean("rolsuper")).isFalse()
                                assertThat(rs.getBoolean("rolbypassrls")).isFalse()
                            }
                    }
                }
            }

            PostgresTestHarness.createAppClient(postgres).use { appClient ->
                val ddlFailure =
                    assertThrows<Throwable> {
                        appClient.inSystemTransaction {
                            transaction.exec("DROP TABLE devices")
                        }
                    }
                assertThat(PostgresTestHarness.extractSqlState(ddlFailure))
                    .isEqualTo(PG_INSUFFICIENT_PRIVILEGE_STATE)

                val flywayTableFailure =
                    assertThrows<Throwable> {
                        appClient.inSystemTransaction {
                            transaction.exec(
                                stmt = "SELECT count(*) FROM flyway_schema_history",
                                explicitStatementType = StatementType.SELECT,
                            ) { rs ->
                                rs.next()
                            }
                        }
                    }
                assertThat(PostgresTestHarness.extractSqlState(flywayTableFailure))
                    .isEqualTo(PG_INSUFFICIENT_PRIVILEGE_STATE)
            }
        }

    @Test
    fun `DatabaseBootstrap auto-migrates and seeds idempotently in LOCAL only`() =
        runTest {
            PostgresTestHarness.provisionRestrictedAppRole(postgres)
            val localConfig =
                PostgresTestHarness.appDatabaseConfig(
                    container = postgres,
                    environment = DatabaseEnvironment.LOCAL,
                    seedLocalData = true,
                )

            DatabaseBootstrap.initialize(localConfig).use { resources ->
                assertThat(resources.migrationSummary?.migrationsExecuted).isEqualTo(2)
                assertThat(resources.seededLocalData).isTrue()
                assertThat(resources.healthCheck.isReady()).isTrue()

                val aliceId = UUID.fromString("00000000-0000-4000-8000-000000000001")
                val bobId = UUID.fromString("00000000-0000-4000-8000-000000000002")
                val accountRepo = PostgresAccountRepository(resources.client)
                val deviceRepo = PostgresDeviceRepository(resources.client)

                assertThat(accountRepo.findById(aliceId)?.id).isEqualTo(aliceId)
                assertThat(accountRepo.findById(bobId)?.id).isEqualTo(bobId)
                assertThat(deviceRepo.listForAccount(aliceId)).hasSize(1)
                assertThat(deviceRepo.listForAccount(bobId)).hasSize(1)
            }

            // Re-running bootstrap in LOCAL is completely idempotent.
            DatabaseBootstrap.initialize(localConfig).use { resources ->
                assertThat(resources.migrationSummary?.migrationsExecuted).isEqualTo(0)
                assertThat(resources.seededLocalData).isTrue()

                val aliceId = UUID.fromString("00000000-0000-4000-8000-000000000001")
                val deviceRepo = PostgresDeviceRepository(resources.client)
                assertThat(deviceRepo.listForAccount(aliceId)).hasSize(1)
            }
        }

    private fun queryRlsFlags(config: MigrationConfig): Map<String, Pair<Boolean, Boolean>> =
        HikariDataSourceFactory.createMigratorDataSource(config).use { ds ->
            ds.connection.use { connection ->
                readRlsFlags(connection)
            }
        }

    private fun queryDeviceRotationColumns(config: MigrationConfig): Map<String, Pair<String, String>> =
        HikariDataSourceFactory.createMigratorDataSource(config).use { ds ->
            ds.connection.use(::readDeviceRotationColumns)
        }

    private fun readDeviceRotationColumns(connection: Connection): Map<String, Pair<String, String>> {
        val columns = mutableMapOf<String, Pair<String, String>>()
        val sql =
            """
            SELECT column_name, data_type, is_nullable
            FROM information_schema.columns
            WHERE table_name = 'devices'
              AND column_name IN ('previous_refresh_token_hash', 'previous_refresh_token_expires_at')
            """.trimIndent()
        connection.createStatement().use { stmt ->
            stmt.executeQuery(sql).use { rs ->
                while (rs.next()) {
                    columns[rs.getString("column_name")] =
                        rs.getString("data_type") to rs.getString("is_nullable")
                }
            }
        }
        return columns
    }

    private fun readRlsFlags(connection: Connection): Map<String, Pair<Boolean, Boolean>> {
        val flags = mutableMapOf<String, Pair<Boolean, Boolean>>()
        val sql =
            """
            SELECT relname, relrowsecurity, relforcerowsecurity
            FROM pg_class
            WHERE relname IN ('accounts', 'devices')
            """.trimIndent()
        connection.createStatement().use { stmt ->
            stmt.executeQuery(sql).use { rs ->
                while (rs.next()) {
                    flags[rs.getString("relname")] =
                        rs.getBoolean("relrowsecurity") to rs.getBoolean("relforcerowsecurity")
                }
            }
        }
        return flags
    }
}
