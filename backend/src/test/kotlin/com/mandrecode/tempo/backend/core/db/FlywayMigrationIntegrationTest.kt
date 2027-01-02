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
            assertThat(firstRun.migrationsExecuted).isEqualTo(7)
            assertThat(firstRun.targetSchemaVersion).isEqualTo("7")

            val secondRun = migrator.migrate(config)
            assertThat(secondRun.migrationsExecuted).isEqualTo(0)
            assertThat(secondRun.targetSchemaVersion).isEqualTo("7")

            val rlsFlags = queryRlsFlags(config)
            assertThat(rlsFlags).containsEntry("accounts", true to true)
            assertThat(rlsFlags).containsEntry("devices", true to true)
            assertThat(rlsFlags).containsEntry("linked_identities", true to true)
            assertThat(rlsFlags).containsEntry("category_memberships", true to true)
            assertThat(rlsFlags).containsEntry("category_invites", true to true)
            assertThat(rlsFlags).containsEntry("sync_categories", true to true)
            assertThat(rlsFlags).containsEntry("sync_task_sections", true to true)
            assertThat(rlsFlags).containsEntry("sync_tasks", true to true)
            assertThat(rlsFlags).containsEntry("sync_tombstones", true to true)
            assertThat(rlsFlags).containsEntry("sync_scope_removals", true to true)
            assertThat(rlsFlags).containsEntry("sync_push_idempotency", true to true)
            assertThat(querySyncWatermarkRow(config)).isEqualTo(180)

            val linkedIdentityColumns = queryLinkedIdentityColumns(config)
            assertThat(linkedIdentityColumns).containsExactly(
                "id",
                "account_id",
                "provider",
                "provider_subject",
                "created_at",
            )

            val securityDefinerFunctions = querySecurityDefinerFunctions(config)
            assertThat(securityDefinerFunctions.keys).containsAtLeastElementsIn(EXPECTED_SECURITY_DEFINER_FUNCTIONS)
            securityDefinerFunctions.values.forEach { (isSecurityDefiner, configArray) ->
                assertThat(isSecurityDefiner).isTrue()
                assertThat(configArray).contains("search_path=pg_catalog, public, pg_temp")
            }

            assertThat(queryTableIndexes(config, "category_memberships"))
                .contains("uq_category_memberships_single_owner")

            assertThat(hasTempPrivilege(config, TEST_APP_USER)).isFalse()

            val linkedIdentityIndexes = queryTableIndexes(config, "linked_identities")
            assertThat(linkedIdentityIndexes).doesNotContain("idx_linked_identities_account_id")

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

                val tempTableFailure =
                    assertThrows<Throwable> {
                        appClient.inSystemTransaction {
                            transaction.exec("CREATE TEMP TABLE attacker_accounts (id UUID)")
                        }
                    }
                assertThat(PostgresTestHarness.extractSqlState(tempTableFailure))
                    .isEqualTo(PG_INSUFFICIENT_PRIVILEGE_STATE)

                val watermarkWriteFailure =
                    assertThrows<Throwable> {
                        appClient.inSystemTransaction {
                            transaction.exec("UPDATE sync_purge_watermark SET tombstone_retention_days = 1")
                        }
                    }
                assertThat(PostgresTestHarness.extractSqlState(watermarkWriteFailure))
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
                assertThat(resources.migrationSummary?.migrationsExecuted).isEqualTo(7)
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
            WHERE relname IN (
                'accounts',
                'devices',
                'linked_identities',
                'category_memberships',
                'category_invites',
                'sync_categories',
                'sync_task_sections',
                'sync_tasks',
                'sync_tombstones',
                'sync_scope_removals',
                'sync_push_idempotency'
            )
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

    private fun querySyncWatermarkRow(config: MigrationConfig): Int =
        HikariDataSourceFactory.createMigratorDataSource(config).use { ds ->
            ds.connection.use { connection ->
                connection.createStatement().use { stmt ->
                    stmt
                        .executeQuery("SELECT tombstone_retention_days FROM sync_purge_watermark WHERE id = 1")
                        .use { rs ->
                            assertThat(rs.next()).isTrue()
                            rs.getInt(1)
                        }
                }
            }
        }

    private fun queryLinkedIdentityColumns(config: MigrationConfig): List<String> =
        HikariDataSourceFactory.createMigratorDataSource(config).use { ds ->
            ds.connection.use(::readLinkedIdentityColumns)
        }

    private fun readLinkedIdentityColumns(connection: Connection): List<String> {
        val cols = mutableListOf<String>()
        val sql = "SELECT column_name FROM information_schema.columns WHERE table_name = 'linked_identities'"
        connection.createStatement().use { stmt ->
            stmt.executeQuery(sql).use { rs ->
                while (rs.next()) {
                    cols += rs.getString("column_name")
                }
            }
        }
        return cols
    }

    private fun querySecurityDefinerFunctions(config: MigrationConfig): Map<String, Pair<Boolean, List<String>>> =
        HikariDataSourceFactory.createMigratorDataSource(config).use { ds ->
            ds.connection.use(::readSecurityDefinerFunctions)
        }

    private fun readSecurityDefinerFunctions(connection: Connection): Map<String, Pair<Boolean, List<String>>> {
        val functions = mutableMapOf<String, Pair<Boolean, List<String>>>()
        val sql =
            """
            SELECT proname, prosecdef, proconfig
            FROM pg_proc
            WHERE proname IN (
                'resolve_account_by_linked_identity',
                'merge_account_core',
                'claim_category_owner_if_unowned',
                'list_category_members',
                'update_category_member_role',
                'remove_category_member',
                'leave_shared_category',
                'unshare_category_purge',
                'cleanup_shared_categories_for_deleting_account',
                'merge_category_memberships',
                'create_category_invite',
                'list_category_invites',
                'revoke_category_invite',
                'preview_category_invite',
                'redeem_category_invite'
            )
            """.trimIndent()
        connection.createStatement().use { stmt ->
            stmt.executeQuery(sql).use { rs ->
                while (rs.next()) {
                    val proconfig =
                        (rs.getArray("proconfig")?.array as? Array<*>)
                            ?.map { it.toString() }
                            .orEmpty()
                    functions[rs.getString("proname")] = rs.getBoolean("prosecdef") to proconfig
                }
            }
        }
        return functions
    }

    private fun hasTempPrivilege(
        config: MigrationConfig,
        roleName: String,
    ): Boolean =
        HikariDataSourceFactory.createMigratorDataSource(config).use { ds ->
            ds.connection.use { connection ->
                connection
                    .prepareStatement("SELECT has_database_privilege(?, current_database(), 'TEMPORARY')")
                    .use { stmt ->
                        stmt.setString(1, roleName)
                        stmt.executeQuery().use { rs ->
                            assertThat(rs.next()).isTrue()
                            rs.getBoolean(1)
                        }
                    }
            }
        }

    private fun queryTableIndexes(
        config: MigrationConfig,
        tableName: String,
    ): List<String> =
        HikariDataSourceFactory.createMigratorDataSource(config).use { ds ->
            ds.connection.use { connection ->
                readTableIndexes(connection, tableName)
            }
        }

    private fun readTableIndexes(
        connection: Connection,
        tableName: String,
    ): List<String> =
        connection
            .prepareStatement("SELECT indexname FROM pg_indexes WHERE tablename = ?")
            .use { stmt ->
                stmt.setString(1, tableName)
                stmt.executeQuery().use { rs ->
                    buildList {
                        while (rs.next()) {
                            add(rs.getString("indexname"))
                        }
                    }
                }
            }

    private companion object {
        val EXPECTED_SECURITY_DEFINER_FUNCTIONS =
            listOf(
                "resolve_account_by_linked_identity",
                "merge_account_core",
                "claim_category_owner_if_unowned",
                "list_category_members",
                "update_category_member_role",
                "remove_category_member",
                "leave_shared_category",
                "unshare_category_purge",
                "cleanup_shared_categories_for_deleting_account",
                "merge_category_memberships",
                "create_category_invite",
                "list_category_invites",
                "revoke_category_invite",
                "preview_category_invite",
                "redeem_category_invite",
            )
    }
}
