package com.mandrecode.tempo.backend.features.accounts.domain.model

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.backend.core.db.DatabaseClient
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresAccountRepository
import com.mandrecode.tempo.backend.features.accounts.data.repository.PostgresDeviceRepository
import com.mandrecode.tempo.backend.features.accounts.domain.repository.RefreshRotationCommand
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.UUID
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class DeviceValidationTest {
    private val fixedInstant = Instant.parse("2026-01-01T00:00:00Z")

    @Test
    fun `Device rejects blank refreshTokenHash and previousRefreshTokenHash`() {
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
        assertThrows<IllegalArgumentException> {
            Device(
                id = UUID.randomUUID(),
                accountId = UUID.randomUUID(),
                refreshTokenHash = "valid-hash",
                previousRefreshTokenHash = "   ",
                lastSeenAt = fixedInstant,
                createdAt = fixedInstant,
                updatedAt = fixedInstant,
            )
        }
    }

    @Test
    fun `Device toString redacts refresh token hashes`() {
        val device =
            Device(
                id = UUID.randomUUID(),
                accountId = UUID.randomUUID(),
                refreshTokenHash = "current-secret-hash",
                previousRefreshTokenHash = "previous-secret-hash",
                previousRefreshTokenExpiresAt = fixedInstant + 5.minutes,
                lastSeenAt = fixedInstant,
                createdAt = fixedInstant,
                updatedAt = fixedInstant,
            )

        val rendered = device.toString()
        assertThat(rendered).contains("[REDACTED]")
        assertThat(rendered).doesNotContain("current-secret-hash")
        assertThat(rendered).doesNotContain("previous-secret-hash")
    }

    @Test
    fun `repositories reject blank refreshTokenHash before opening a transaction`() =
        runTest {
            val client = mockk<DatabaseClient>(relaxed = true)
            val deviceRepository = PostgresDeviceRepository(client)
            val accountRepository = PostgresAccountRepository(client)
            val accountId = UUID.randomUUID()
            val deviceId = UUID.randomUUID()

            assertThrows<IllegalArgumentException> {
                accountRepository.createWithInitialDevice(
                    accountId = accountId,
                    deviceId = deviceId,
                    refreshTokenHash = "   ",
                    now = fixedInstant,
                )
            }
            assertThrows<IllegalArgumentException> {
                deviceRepository.register(
                    accountId = accountId,
                    refreshTokenHash = "  ",
                    deviceId = deviceId,
                    now = fixedInstant,
                )
            }
            assertThrows<IllegalArgumentException> {
                deviceRepository.updateRefreshTokenAndLastSeen(
                    accountId = accountId,
                    deviceId = deviceId,
                    refreshTokenHash = "",
                    lastSeenAt = fixedInstant,
                )
            }
            assertThrows<IllegalArgumentException> {
                deviceRepository.rotateRefreshToken(
                    RefreshRotationCommand(
                        accountId = accountId,
                        deviceId = deviceId,
                        newRefreshTokenHash = "   ",
                        graceWindowExpiresAt = fixedInstant + 5.minutes,
                        now = fixedInstant,
                        matchesPresentedHash = { true },
                    ),
                )
            }

            coVerify(exactly = 0) { client.inAccountTransaction<Any?>(any(), any()) }
            coVerify(exactly = 0) { client.inSystemTransaction<Any?>(any()) }
        }
}
