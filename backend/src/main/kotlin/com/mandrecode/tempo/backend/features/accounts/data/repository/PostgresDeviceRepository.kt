package com.mandrecode.tempo.backend.features.accounts.data.repository

import com.mandrecode.tempo.backend.core.db.DatabaseClient
import com.mandrecode.tempo.backend.features.accounts.data.table.DevicesTable
import com.mandrecode.tempo.backend.features.accounts.domain.model.Device
import com.mandrecode.tempo.backend.features.accounts.domain.repository.DeviceRepository
import com.mandrecode.tempo.backend.features.accounts.domain.repository.RefreshRotationCommand
import com.mandrecode.tempo.backend.features.accounts.domain.repository.RefreshRotationResult
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.util.UUID
import kotlin.time.Instant

/**
 * PostgreSQL + Exposed implementation of [DeviceRepository].
 *
 * Every operation executes inside [DatabaseClient.inAccountTransaction] under the restricted
 * `tempo_app` role so PostgreSQL RLS structurally prevents cross-account reads or writes.
 */
class PostgresDeviceRepository(
    private val databaseClient: DatabaseClient,
) : DeviceRepository {
    override suspend fun register(
        accountId: UUID,
        refreshTokenHash: String,
        deviceId: UUID,
        now: Instant,
    ): Device {
        require(refreshTokenHash.isNotBlank()) {
            "Device refreshTokenHash must not be blank"
        }
        return databaseClient.inAccountTransaction(accountId) {
            DevicesTable.insert { row ->
                row[id] = deviceId
                row[DevicesTable.accountId] = accountId
                row[DevicesTable.refreshTokenHash] = refreshTokenHash
                row[lastSeenAt] = now
                row[createdAt] = now
                row[updatedAt] = now
            }
            selectDevice(accountId, deviceId)
                ?: error("Inserted device row was unexpectedly missing")
        }
    }

    override suspend fun findById(
        accountId: UUID,
        deviceId: UUID,
    ): Device? =
        databaseClient.inAccountTransaction(accountId) {
            selectDevice(accountId, deviceId)
        }

    override suspend fun listForAccount(accountId: UUID): List<Device> =
        databaseClient.inAccountTransaction(accountId) {
            DevicesTable
                .selectAll()
                .where { DevicesTable.accountId eq accountId }
                .orderBy(DevicesTable.createdAt to SortOrder.ASC, DevicesTable.id to SortOrder.ASC)
                .map { it.toDevice() }
        }

    override suspend fun updateRefreshTokenAndLastSeen(
        accountId: UUID,
        deviceId: UUID,
        refreshTokenHash: String,
        lastSeenAt: Instant,
    ): Device? {
        require(refreshTokenHash.isNotBlank()) {
            "Device refreshTokenHash must not be blank"
        }
        return databaseClient.inAccountTransaction(accountId) {
            val updatedRows =
                DevicesTable.update(
                    where = { (DevicesTable.accountId eq accountId) and (DevicesTable.id eq deviceId) },
                ) { row ->
                    row[DevicesTable.refreshTokenHash] = refreshTokenHash
                    row[DevicesTable.lastSeenAt] = lastSeenAt
                    row[updatedAt] = lastSeenAt
                }
            if (updatedRows == 0) null else selectDevice(accountId, deviceId)
        }
    }

    override suspend fun rotateRefreshToken(command: RefreshRotationCommand): RefreshRotationResult {
        require(command.newRefreshTokenHash.isNotBlank()) {
            "Device refreshTokenHash must not be blank"
        }
        return databaseClient.inAccountTransaction(command.accountId) {
            val existing =
                DevicesTable
                    .selectAll()
                    .where {
                        (DevicesTable.accountId eq command.accountId) and
                            (DevicesTable.id eq command.deviceId)
                    }.forUpdate()
                    .singleOrNull()
                    ?.toDevice()
                    ?: return@inAccountTransaction RefreshRotationResult.NotFoundOrMismatch

            applyRotation(existing, command)
        }
    }

    override suspend fun delete(
        accountId: UUID,
        deviceId: UUID,
    ): Boolean =
        databaseClient.inAccountTransaction(accountId) {
            DevicesTable.deleteWhere {
                (DevicesTable.accountId eq accountId) and (DevicesTable.id eq deviceId)
            } > 0
        }

    private fun applyRotation(
        existing: Device,
        command: RefreshRotationCommand,
    ): RefreshRotationResult {
        val previousHash = existing.previousRefreshTokenHash
        return when {
            command.matchesPresentedHash(existing.refreshTokenHash) -> {
                rotateAndRecordGrace(existing, command)
            }

            previousHash != null && command.matchesPresentedHash(previousHash) -> {
                handlePreviousHashMatch(existing, command)
            }

            else -> {
                RefreshRotationResult.NotFoundOrMismatch
            }
        }
    }

    private fun handlePreviousHashMatch(
        existing: Device,
        command: RefreshRotationCommand,
    ): RefreshRotationResult {
        val previousExpiresAt = existing.previousRefreshTokenExpiresAt
        return if (previousExpiresAt != null && command.now < previousExpiresAt) {
            rotateWithinGrace(command)
        } else {
            DevicesTable.deleteWhere {
                (DevicesTable.accountId eq command.accountId) and (DevicesTable.id eq command.deviceId)
            }
            RefreshRotationResult.ReusedRevoked
        }
    }

    private fun rotateAndRecordGrace(
        existing: Device,
        command: RefreshRotationCommand,
    ): RefreshRotationResult {
        DevicesTable.update(
            where = {
                (DevicesTable.accountId eq command.accountId) and (DevicesTable.id eq command.deviceId)
            },
        ) { row ->
            row[refreshTokenHash] = command.newRefreshTokenHash
            row[previousRefreshTokenHash] = existing.refreshTokenHash
            row[previousRefreshTokenExpiresAt] = command.graceWindowExpiresAt
            row[lastSeenAt] = command.now
            row[updatedAt] = command.now
        }
        val updated =
            selectDevice(command.accountId, command.deviceId)
                ?: return RefreshRotationResult.NotFoundOrMismatch
        return RefreshRotationResult.Rotated(updated)
    }

    private fun rotateWithinGrace(command: RefreshRotationCommand): RefreshRotationResult {
        // Keep the original previous_refresh_token_hash and expiry intact so retries cannot
        // extend the replay grace window indefinitely.
        DevicesTable.update(
            where = {
                (DevicesTable.accountId eq command.accountId) and (DevicesTable.id eq command.deviceId)
            },
        ) { row ->
            row[refreshTokenHash] = command.newRefreshTokenHash
            row[lastSeenAt] = command.now
            row[updatedAt] = command.now
        }
        val updated =
            selectDevice(command.accountId, command.deviceId)
                ?: return RefreshRotationResult.NotFoundOrMismatch
        return RefreshRotationResult.Rotated(updated)
    }

    private fun selectDevice(
        accountId: UUID,
        deviceId: UUID,
    ): Device? =
        DevicesTable
            .selectAll()
            .where { (DevicesTable.accountId eq accountId) and (DevicesTable.id eq deviceId) }
            .singleOrNull()
            ?.toDevice()
}

internal fun ResultRow.toDevice(): Device =
    Device(
        id = this[DevicesTable.id],
        accountId = this[DevicesTable.accountId],
        refreshTokenHash = this[DevicesTable.refreshTokenHash],
        previousRefreshTokenHash = this[DevicesTable.previousRefreshTokenHash],
        previousRefreshTokenExpiresAt = this[DevicesTable.previousRefreshTokenExpiresAt],
        lastSeenAt = this[DevicesTable.lastSeenAt],
        createdAt = this[DevicesTable.createdAt],
        updatedAt = this[DevicesTable.updatedAt],
    )
