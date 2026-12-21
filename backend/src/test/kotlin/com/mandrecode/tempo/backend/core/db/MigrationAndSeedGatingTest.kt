package com.mandrecode.tempo.backend.core.db

import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.sql.Connection
import java.sql.SQLException
import java.sql.Statement
import javax.sql.DataSource

class MigrationAndSeedGatingTest {
    @Test
    fun `migrateOnStartupIfDevelopment runs migrations only in DEVELOPMENT`() {
        var invocations = 0
        val migrator =
            DatabaseMigrator {
                invocations += 1
                MigrationSummary(migrationsExecuted = 1, targetSchemaVersion = "1")
            }
        val migrationConfig =
            MigrationConfig(
                jdbcUrl = "jdbc:postgresql://localhost:5432/tempo",
                username = "tempo_migrator",
                password = "secret",
            )

        assertThat(migrator.migrateOnStartupIfDevelopment(DatabaseEnvironment.STAGING, migrationConfig)).isNull()
        assertThat(migrator.migrateOnStartupIfDevelopment(DatabaseEnvironment.PRODUCTION, migrationConfig)).isNull()
        assertThat(invocations).isEqualTo(0)

        val devResult = migrator.migrateOnStartupIfDevelopment(DatabaseEnvironment.DEVELOPMENT, migrationConfig)
        assertThat(devResult).isEqualTo(MigrationSummary(migrationsExecuted = 1, targetSchemaVersion = "1"))
        assertThat(invocations).isEqualTo(1)
    }

    @Test
    fun `migrateOnStartupIfDevelopment throws in DEVELOPMENT when MigrationConfig is null`() {
        val migrator = DatabaseMigrator { MigrationSummary(0, null) }

        assertThrows<IllegalArgumentException> {
            migrator.migrateOnStartupIfDevelopment(DatabaseEnvironment.DEVELOPMENT, config = null)
        }
    }

    @Test
    fun `DevSeedLoader refuses to seed in STAGING and PRODUCTION without touching DataSource`() {
        val dataSource = mockk<DataSource>(relaxed = true)
        val loader = DevSeedLoader()

        assertThrows<IllegalStateException> {
            loader.seedForDevelopment(DatabaseEnvironment.STAGING, dataSource)
        }
        assertThrows<IllegalStateException> {
            loader.seedForDevelopment(DatabaseEnvironment.PRODUCTION, dataSource)
        }

        assertThat(loader.seedOnStartupIfDevelopment(DatabaseEnvironment.STAGING, true, dataSource)).isFalse()
        assertThat(loader.seedOnStartupIfDevelopment(DatabaseEnvironment.PRODUCTION, true, dataSource)).isFalse()
        assertThat(loader.seedOnStartupIfDevelopment(DatabaseEnvironment.DEVELOPMENT, false, dataSource)).isFalse()

        verify(exactly = 0) { dataSource.connection }
    }

    @Test
    fun `DevSeedLoader commits seed SQL in DEVELOPMENT and rolls back on SQLException`() {
        val loader = DevSeedLoader()
        val sql = loader.loadSeedSql()
        assertThat(sql).contains("ON CONFLICT (id) DO NOTHING")
        assertThat(sql).contains("app.current_account_id")

        val dataSource = mockk<DataSource>()
        val connection = mockk<Connection>(relaxed = true)
        val statement = mockk<Statement>(relaxed = true)
        every { dataSource.connection } returns connection
        every { connection.autoCommit } returns true
        every { connection.createStatement() } returns statement
        every { statement.execute(any<String>()) } returns false

        val seeded = loader.seedOnStartupIfDevelopment(DatabaseEnvironment.DEVELOPMENT, true, dataSource)
        assertThat(seeded).isTrue()
        verify(exactly = 1) { connection.autoCommit = false }
        verify(exactly = 1) { connection.commit() }
        verify(exactly = 1) { connection.autoCommit = true }

        every { statement.execute(any<String>()) } throws SQLException("boom")
        assertThrows<SQLException> {
            loader.seedForDevelopment(DatabaseEnvironment.DEVELOPMENT, dataSource)
        }
        verify(exactly = 1) { connection.rollback() }

        every { connection.rollback() } throws SQLException("rollback failed")
        val failure =
            assertThrows<SQLException> {
                loader.seedForDevelopment(DatabaseEnvironment.DEVELOPMENT, dataSource)
            }
        assertThat(failure.message).isEqualTo("boom")
        assertThat(failure.suppressed).hasLength(1)
        assertThat(failure.suppressed[0].message).isEqualTo("rollback failed")
    }
}
