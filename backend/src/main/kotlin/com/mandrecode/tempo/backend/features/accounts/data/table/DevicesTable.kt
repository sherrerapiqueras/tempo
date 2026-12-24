package com.mandrecode.tempo.backend.features.accounts.data.table

import com.mandrecode.tempo.backend.core.db.timestamptz
import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.java.javaUUID

/**
 * Exposed SQL table definition matching Flyway migrations `V1__create_accounts_and_devices.sql`
 * and `V2__add_device_token_rotation.sql`.
 */
object DevicesTable : Table("devices") {
    val id = javaUUID("id")
    val accountId = javaUUID("account_id").references(AccountsTable.id, onDelete = ReferenceOption.CASCADE)
    val refreshTokenHash = text("refresh_token_hash")
    val previousRefreshTokenHash = text("previous_refresh_token_hash").nullable()
    val previousRefreshTokenExpiresAt = timestamptz("previous_refresh_token_expires_at").nullable()
    val lastSeenAt = timestamptz("last_seen_at")
    val createdAt = timestamptz("created_at")
    val updatedAt = timestamptz("updated_at")

    override val primaryKey = PrimaryKey(id)
}
