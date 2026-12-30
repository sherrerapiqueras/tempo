package com.mandrecode.tempo.backend.features.sharing.data.repository

import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.features.sharing.domain.model.CategoryMember
import com.mandrecode.tempo.backend.features.sharing.domain.model.ClaimOwnerOutcome
import com.mandrecode.tempo.backend.features.sharing.domain.model.LeaveOutcome
import com.mandrecode.tempo.backend.features.sharing.domain.model.MemberUpdateResult
import com.mandrecode.tempo.backend.features.sharing.domain.model.RemoveMemberOutcome
import com.mandrecode.tempo.backend.features.sharing.domain.model.ShareableRole
import com.mandrecode.tempo.backend.features.sharing.domain.model.UnshareOutcome
import com.mandrecode.tempo.backend.features.sharing.domain.repository.SharingLifecycleRepository
import com.mandrecode.tempo.backend.features.sharing.domain.repository.SharingRepository
import com.mandrecode.tempo.backend.features.sync.data.repository.SyncRowMappers.encodeFieldMeta
import com.mandrecode.tempo.backend.features.sync.data.repository.SyncRowMappers.toCategory
import com.mandrecode.tempo.backend.features.sync.data.repository.SyncRowMappers.toSection
import com.mandrecode.tempo.backend.features.sync.data.repository.SyncRowMappers.toTask
import com.mandrecode.tempo.backend.features.sync.data.table.SyncCategoriesTable
import com.mandrecode.tempo.backend.features.sync.data.table.SyncTaskSectionsTable
import com.mandrecode.tempo.backend.features.sync.data.table.SyncTasksTable
import com.mandrecode.tempo.backend.features.sync.domain.model.CategoryRole
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncCategory
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTask
import com.mandrecode.tempo.backend.features.sync.domain.model.SyncTaskSection
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.VarCharColumnType
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.statements.StatementType
import org.jetbrains.exposed.v1.exceptions.ExposedSQLException
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import java.sql.SQLException
import java.util.UUID
import kotlin.time.Instant

private const val UTC_ISO_FORMAT = """'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'"""
private const val PG_NO_DATA_FOUND = "P0002"

/**
 * Exposed PostgreSQL implementation of [SharingRepository] backed by V6 `SECURITY DEFINER` helpers
 * and RLS-protected `sync_*` tables.
 */
class PostgresSharingRepository : SharingRepository {
    override fun claimOwnerIfUnowned(
        scope: AccountTransactionScope,
        categoryUid: UUID,
        joinedAt: Instant,
    ): ClaimOwnerOutcome =
        ClaimOwnerOutcome.valueOf(
            execSingleString(
                scope = scope,
                stmt = "SELECT public.claim_category_owner_if_unowned(?::uuid, ?::timestamptz)",
                args =
                    listOf(
                        VarCharColumnType() to categoryUid.toString(),
                        VarCharColumnType() to joinedAt.toString(),
                    ),
            ),
        )

    override fun insertSharedCategory(
        scope: AccountTransactionScope,
        category: SyncCategory,
    ) {
        SyncCategoriesTable.insert { row ->
            row[uid] = category.uid
            row[name] = category.name
            row[color] = category.color
            row[icon] = category.icon
            row[sectionsEnabled] = category.sectionsEnabled
            row[rank] = category.rank
            row[createdAtMs] = category.sync.createdAtMs
            row[updatedAtMs] = category.sync.updatedAtMs
            row[version] = category.sync.version
            row[fieldMeta] = encodeFieldMeta(category.sync.fieldMeta)
            row[changeTxid] = category.sync.change.txid
            row[changeSeq] = category.sync.change.seq
        }
    }

    override fun findSharedCategory(
        scope: AccountTransactionScope,
        categoryUid: UUID,
    ): SyncCategory? =
        SyncCategoriesTable
            .selectAll()
            .where { SyncCategoriesTable.uid eq categoryUid }
            .singleOrNull()
            ?.toCategory()

    override fun listMembers(
        scope: AccountTransactionScope,
        categoryUid: UUID,
    ): List<CategoryMember>? =
        runCatchingNotFound {
            scope.transaction.exec(
                stmt =
                    "SELECT account_id::text AS account_id, role, " +
                        "to_char(joined_at AT TIME ZONE 'UTC', $UTC_ISO_FORMAT) AS joined_at_iso " +
                        "FROM public.list_category_members(?::uuid)",
                args = listOf(VarCharColumnType() to categoryUid.toString()),
                explicitStatementType = StatementType.SELECT,
            ) { rs ->
                buildList {
                    while (rs.next()) {
                        val roleRaw = rs.getString("role")
                        add(
                            CategoryMember(
                                accountId = UUID.fromString(rs.getString("account_id")),
                                role =
                                    CategoryRole.parse(roleRaw)
                                        ?: error("Unknown category role: $roleRaw"),
                                joinedAt = Instant.parse(rs.getString("joined_at_iso")),
                            ),
                        )
                    }
                }
            } ?: emptyList()
        }

    override fun updateMemberRole(
        scope: AccountTransactionScope,
        categoryUid: UUID,
        targetAccountId: UUID,
        newRole: ShareableRole,
    ): MemberUpdateResult =
        scope.transaction.exec(
            stmt =
                "SELECT status, account_id::text AS account_id, role, " +
                    "to_char(joined_at AT TIME ZONE 'UTC', $UTC_ISO_FORMAT) AS joined_at_iso " +
                    "FROM public.update_category_member_role(?::uuid, ?::uuid, ?)",
            args =
                listOf(
                    VarCharColumnType() to categoryUid.toString(),
                    VarCharColumnType() to targetAccountId.toString(),
                    VarCharColumnType() to newRole.name,
                ),
            explicitStatementType = StatementType.SELECT,
        ) { rs ->
            check(rs.next()) { "update_category_member_role returned no row" }
            when (val status = rs.getString("status")) {
                "UPDATED" -> {
                    val roleRaw = rs.getString("role")
                    MemberUpdateResult.Updated(
                        CategoryMember(
                            accountId = UUID.fromString(rs.getString("account_id")),
                            role =
                                CategoryRole.parse(roleRaw)
                                    ?: error("Unknown role returned: $roleRaw"),
                            joinedAt = Instant.parse(rs.getString("joined_at_iso")),
                        ),
                    )
                }

                "NOT_FOUND" -> {
                    MemberUpdateResult.NotFound
                }

                "FORBIDDEN" -> {
                    MemberUpdateResult.Forbidden
                }

                "TARGET_NOT_FOUND" -> {
                    MemberUpdateResult.TargetNotFound
                }

                "CANNOT_MODIFY_OWNER" -> {
                    MemberUpdateResult.CannotModifyOwner
                }

                else -> {
                    error("Unexpected update_category_member_role status: $status")
                }
            }
        } ?: error("update_category_member_role returned null")

    override fun removeMember(
        scope: AccountTransactionScope,
        categoryUid: UUID,
        targetAccountId: UUID,
    ): RemoveMemberOutcome =
        RemoveMemberOutcome.valueOf(
            execSingleString(
                scope = scope,
                stmt = "SELECT public.remove_category_member(?::uuid, ?::uuid)",
                args =
                    listOf(
                        VarCharColumnType() to categoryUid.toString(),
                        VarCharColumnType() to targetAccountId.toString(),
                    ),
            ),
        )

    override fun leaveCategory(
        scope: AccountTransactionScope,
        categoryUid: UUID,
    ): LeaveOutcome =
        LeaveOutcome.valueOf(
            execSingleString(
                scope = scope,
                stmt = "SELECT public.leave_shared_category(?::uuid)",
                args = listOf(VarCharColumnType() to categoryUid.toString()),
            ),
        )

    override fun unshareCategory(
        scope: AccountTransactionScope,
        categoryUid: UUID,
    ): UnshareOutcome =
        UnshareOutcome.valueOf(
            execSingleString(
                scope = scope,
                stmt = "SELECT public.unshare_category_purge(?::uuid)",
                args = listOf(VarCharColumnType() to categoryUid.toString()),
            ),
        )
}

private fun execSingleString(
    scope: AccountTransactionScope,
    stmt: String,
    args: List<Pair<VarCharColumnType, Any?>>,
): String =
    scope.transaction.exec(
        stmt = stmt,
        args = args,
        explicitStatementType = StatementType.SELECT,
    ) { rs ->
        if (rs.next()) rs.getString(1) else null
    } ?: error("SQL helper returned no row: $stmt")

private fun <T> runCatchingNotFound(block: () -> T): T? =
    try {
        block()
    } catch (ex: ExposedSQLException) {
        if (isNoDataFound(ex)) null else throw ex
    } catch (ex: SQLException) {
        if (isNoDataFound(ex)) null else throw ex
    }

private fun isNoDataFound(ex: Throwable): Boolean {
    var current: Throwable? = ex
    while (current != null) {
        if (current is SQLException && current.sqlState == PG_NO_DATA_FOUND) return true
        current = current.cause
    }
    return false
}

/**
 * Exposed PostgreSQL implementation of [SharingLifecycleRepository] for account deletion,
 * account merge, and data export snapshot transactions.
 */
class PostgresSharingLifecycleRepository : SharingLifecycleRepository {
    override fun cleanupForDeletingAccount(scope: AccountTransactionScope) {
        scope.transaction.exec(
            stmt = "SELECT public.cleanup_shared_categories_for_deleting_account()",
            args = emptyList<Pair<VarCharColumnType, Any?>>(),
            explicitStatementType = StatementType.SELECT,
        ) { rs ->
            rs.next()
        }
    }

    override fun mergeMemberships(
        scope: AccountTransactionScope,
        sourceAccountId: UUID,
        targetAccountId: UUID,
    ) {
        scope.transaction.exec(
            stmt = "SELECT public.merge_category_memberships(?::uuid, ?::uuid)",
            args =
                listOf(
                    VarCharColumnType() to sourceAccountId.toString(),
                    VarCharColumnType() to targetAccountId.toString(),
                ),
            explicitStatementType = StatementType.SELECT,
        ) { rs ->
            rs.next()
        }
    }

    override fun listExportCategories(scope: AccountTransactionScope): List<SyncCategory> =
        SyncCategoriesTable
            .selectAll()
            .orderBy(SyncCategoriesTable.rank to SortOrder.ASC, SyncCategoriesTable.uid to SortOrder.ASC)
            .map { it.toCategory() }

    override fun listExportSections(scope: AccountTransactionScope): List<SyncTaskSection> =
        SyncTaskSectionsTable
            .selectAll()
            .orderBy(
                SyncTaskSectionsTable.categoryUid to SortOrder.ASC,
                SyncTaskSectionsTable.rank to SortOrder.ASC,
                SyncTaskSectionsTable.uid to SortOrder.ASC,
            ).map { it.toSection() }

    override fun listExportTasks(scope: AccountTransactionScope): List<SyncTask> =
        SyncTasksTable
            .selectAll()
            .orderBy(
                SyncTasksTable.categoryUid to SortOrder.ASC,
                SyncTasksTable.rank to SortOrder.ASC,
                SyncTasksTable.uid to SortOrder.ASC,
            ).map { it.toTask() }
}
