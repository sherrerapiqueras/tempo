package com.mandrecode.tempo.backend.features.accounts.data.table

import com.mandrecode.tempo.backend.core.db.timestamptz
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.java.javaUUID

/**
 * Exposed SQL table definition matching Flyway migration `V1__create_accounts_and_devices.sql`.
 */
object AccountsTable : Table("accounts") {
    val id = javaUUID("id")
    val createdAt = timestamptz("created_at")
    val updatedAt = timestamptz("updated_at")

    override val primaryKey = PrimaryKey(id)
}
