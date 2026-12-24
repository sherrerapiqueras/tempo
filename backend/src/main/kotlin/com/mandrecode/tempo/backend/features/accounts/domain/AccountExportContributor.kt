package com.mandrecode.tempo.backend.features.accounts.domain

import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import kotlinx.serialization.json.JsonObject

/**
 * Mutable collector matching the `backup` envelope (`schemaVersion = 2`) specified in
 * `docs/BACKUP_FORMAT.md`.
 *
 * Future feature slices (for example Phase 4/5 shared lists) populate their records here without
 * coupling account export orchestration to feature-specific tables.
 */
class AccountExportBackupBuilder {
    val categories: MutableList<JsonObject> = mutableListOf()
    val taskSections: MutableList<JsonObject> = mutableListOf()
    val tasks: MutableList<JsonObject> = mutableListOf()
    val habits: MutableList<JsonObject> = mutableListOf()
    val habitChains: MutableList<JsonObject> = mutableListOf()
    val habitChainMembers: MutableList<JsonObject> = mutableListOf()
    var settings: JsonObject? = null
    val focusSessions: MutableList<JsonObject> = mutableListOf()
}

/**
 * Extension seam allowing future feature slices to contribute `BACKUP_FORMAT.md`-compatible
 * records to `GET /v1/account/export` inside the export's single RLS-scoped snapshot transaction.
 */
fun interface AccountExportContributor {
    fun contribute(
        scope: AccountTransactionScope,
        builder: AccountExportBackupBuilder,
    )
}
