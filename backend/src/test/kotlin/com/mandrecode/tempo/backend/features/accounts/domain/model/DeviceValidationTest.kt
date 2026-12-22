package com.mandrecode.tempo.backend.features.accounts.domain.model

import com.mandrecode.tempo.backend.core.db.DatabaseClient
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresDeviceRepository
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID
import kotlin.time.Instant

class DeviceValidationTest {
    private val fixedInstant = Instant.parse("2026-01-01T00:00:00Z")

    @Test
    fun `Device rejects blank refreshTokenHash`() {
        assertThrows<IllegalArgumentException> {
            Device(
                id = UUID.randomUUID(),
                accountId = UUID.randomUUID(),
                refreshTokenHash = "",
                lastSeenAt = fixedInstant,
                createdAt = fixedInstant,
                updatedAt = fixedInstant,
            )
        }
        assertThrows<IllegalArgumentException> {
            Device(
                id = UUID.randomUUID(),
                accountId = UUID.randomUUID(),
                refreshTokenHash = "   ",
                lastSeenAt = fixedInstant,
                createdAt = fixedInstant,
                updatedAt = fixedInstant,
            )
        }
    }

    @Test
    fun `PostgresDeviceRepository rejects blank refreshTokenHash before opening a transaction`() =
        runTest {
            val client = mockk<DatabaseClient>(relaxed = true)
            val repository = PostgresDeviceRepository(client)
            val accountId = UUID.randomUUID()
            val deviceId = UUID.randomUUID()

            assertThrows<IllegalArgumentException> {
                repository.register(
                    accountId = accountId,
                    refreshTokenHash = "  ",
                    deviceId = deviceId,
                    now = fixedInstant,
                )
            }
            assertThrows<IllegalArgumentException> {
                repository.updateRefreshTokenAndLastSeen(
                    accountId = accountId,
                    deviceId = deviceId,
                    refreshTokenHash = "",
                    lastSeenAt = fixedInstant,
                )
            }

            coVerify(exactly = 0) { client.inAccountTransaction<Any?>(any(), any()) }
        }
}
