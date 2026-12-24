package com.mandrecode.tempo.backend.features.accounts.data.table

import com.mandrecode.tempo.backend.core.db.timestamptz
import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.java.javaUUID

/**
 * Exposed SQL table definition matching Flyway migration `V3__create_linked_identities.sql`.
 *
 * Stores zero email or personal profile columns.
 */
object LinkedIdentitiesTable : Table("linked_identities") {
    val id = javaUUID("id")
    val accountId = javaUUID("account_id").references(AccountsTable.id, onDelete = ReferenceOption.CASCADE)
    val provider = text("provider")
    val providerSubject = text("provider_subject")
    val createdAt = timestamptz("created_at")

    override val primaryKey = PrimaryKey(id)
}
