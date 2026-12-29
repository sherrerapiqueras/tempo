package com.mandrecode.tempo.backend.features.sync.data.repository

import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.features.sync.data.table.CategoryMembershipsTable
import com.mandrecode.tempo.backend.features.sync.domain.model.CategoryMembership
import com.mandrecode.tempo.backend.features.sync.domain.model.CategoryRole
import com.mandrecode.tempo.backend.features.sync.domain.repository.CategoryMembershipRepository
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.VarCharColumnType
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.statements.StatementType
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.upsert
import java.util.UUID
import kotlin.time.Instant

/**
 * Exposed PostgreSQL implementation of [CategoryMembershipRepository].
 */
class PostgresCategoryMembershipRepository : CategoryMembershipRepository {
    override fun listForAccount(scope: AccountTransactionScope): List<CategoryMembership> =
        CategoryMembershipsTable
            .selectAll()
            .where { CategoryMembershipsTable.accountId eq scope.accountId }
            .orderBy(
                CategoryMembershipsTable.joinedAt to SortOrder.ASC,
                CategoryMembershipsTable.categoryUid to SortOrder.ASC,
            ).map { it.toDomain() }

    override fun findRole(
        scope: AccountTransactionScope,
        categoryUid: UUID,
    ): CategoryRole? =
        CategoryMembershipsTable
            .selectAll()
            .where {
                (CategoryMembershipsTable.accountId eq scope.accountId) and
                    (CategoryMembershipsTable.categoryUid eq categoryUid)
            }.singleOrNull()
            ?.let { row -> CategoryRole.parse(row[CategoryMembershipsTable.role]) }

    override fun upsertMembership(
        scope: AccountTransactionScope,
        categoryUid: UUID,
        role: CategoryRole,
        joinedAt: Instant,
    ): CategoryMembership {
        val stamp = allocateStamp(scope)
        CategoryMembershipsTable.upsert(
            CategoryMembershipsTable.accountId,
            CategoryMembershipsTable.categoryUid,
        ) { row ->
            row[CategoryMembershipsTable.categoryUid] = categoryUid
            row[accountId] = scope.accountId
            row[CategoryMembershipsTable.role] = role.name
            row[CategoryMembershipsTable.joinedAt] = joinedAt
            row[joinedTxid] = stamp.first
            row[joinedSeq] = stamp.second
        }
        return CategoryMembership(
            categoryUid = categoryUid,
            accountId = scope.accountId,
            role = role,
            joinedAt = joinedAt,
            joinedTxid = stamp.first,
            joinedSeq = stamp.second,
        )
    }

    private fun allocateStamp(scope: AccountTransactionScope): Pair<String, Long> =
        checkNotNull(
            scope.transaction.exec(
                stmt = "SELECT pg_catalog.pg_current_xact_id()::text, nextval('public.sync_change_seq')",
                args = listOf<Pair<VarCharColumnType, Any?>>(),
                explicitStatementType = StatementType.SELECT,
            ) { rs ->
                if (rs.next()) rs.getString(1) to rs.getLong(2) else null
            },
        ) { "Failed to allocate sync change stamp for membership" }

    private fun ResultRow.toDomain(): CategoryMembership =
        CategoryMembership(
            categoryUid = this[CategoryMembershipsTable.categoryUid],
            accountId = this[CategoryMembershipsTable.accountId],
            role =
                CategoryRole.parse(this[CategoryMembershipsTable.role])
                    ?: error("Unknown category role persisted: ${this[CategoryMembershipsTable.role]}"),
            joinedAt = this[CategoryMembershipsTable.joinedAt],
            joinedTxid = this[CategoryMembershipsTable.joinedTxid],
            joinedSeq = this[CategoryMembershipsTable.joinedSeq],
        )
}
