package com.mandrecode.tempo.backend.features.accounts

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.core.db.DatabaseHealthCheck
import com.mandrecode.tempo.backend.core.db.PostgresDatabaseClient
import com.mandrecode.tempo.backend.core.db.PostgresTestHarness
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresAccountRepository
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresDeviceRepository
import kotlinx.coroutines.test.runTest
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
class AccountsAndDevicesCrudIntegrationTest {
    @Container
    private val postgres: PostgreSQLContainer = PostgresTestHarness.createContainer()

    private lateinit var client: PostgresDatabaseClient
    private lateinit var accountRepository: PostgresAccountRepository
    private lateinit var deviceRepository: PostgresDeviceRepository

    @BeforeEach
    fun setUp() {
        PostgresTestHarness.provisionAndMigrate(postgres)
        client = PostgresTestHarness.createAppClient(postgres)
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
    fun `DatabaseHealthCheck reports ready against live PostgreSQL 17`() =
        runTest {
            val healthCheck = DatabaseHealthCheck(client)
            assertThat(healthCheck.isReady()).isTrue()
        }

    @Test
    fun `accounts and devices CRUD works end-to-end and cascades on account deletion`() =
        runTest {
            val createdAt = Instant.parse("2026-06-01T10:15:30.123456Z")
            val rotatedAt = Instant.parse("2026-06-02T12:00:00.654321Z")

            val account = accountRepository.create(now = createdAt)
            assertThat(accountRepository.findById(account.id)).isEqualTo(account)

            val device1 =
                deviceRepository.register(
                    accountId = account.id,
                    refreshTokenHash = "sha256:token-hash-1",
                    now = createdAt,
                )
            val device2 =
                deviceRepository.register(
                    accountId = account.id,
                    refreshTokenHash = "sha256:token-hash-2",
                    now = rotatedAt,
                )

            assertThat(deviceRepository.findById(account.id, device1.id)).isEqualTo(device1)
            assertThat(deviceRepository.listForAccount(account.id)).containsExactly(device1, device2).inOrder()

            val updatedDevice1 =
                deviceRepository.updateRefreshTokenAndLastSeen(
                    accountId = account.id,
                    deviceId = device1.id,
                    refreshTokenHash = "sha256:token-hash-1-rotated",
                    lastSeenAt = rotatedAt,
                )
            assertThat(updatedDevice1).isNotNull()
            assertThat(updatedDevice1?.refreshTokenHash).isEqualTo("sha256:token-hash-1-rotated")
            assertThat(updatedDevice1?.lastSeenAt).isEqualTo(rotatedAt)
            assertThat(updatedDevice1?.updatedAt).isEqualTo(rotatedAt)

            assertThat(
                deviceRepository.updateRefreshTokenAndLastSeen(
                    accountId = account.id,
                    deviceId = UUID.randomUUID(),
                    refreshTokenHash = "sha256:missing",
                    lastSeenAt = rotatedAt,
                ),
            ).isNull()

            assertThat(deviceRepository.delete(account.id, device1.id)).isTrue()
            assertThat(deviceRepository.delete(account.id, device1.id)).isFalse()
            assertThat(deviceRepository.listForAccount(account.id)).containsExactly(device2)

            assertThat(accountRepository.delete(account.id)).isTrue()
            assertThat(accountRepository.findById(account.id)).isNull()
            assertThat(deviceRepository.listForAccount(account.id)).isEmpty()
        }
}
