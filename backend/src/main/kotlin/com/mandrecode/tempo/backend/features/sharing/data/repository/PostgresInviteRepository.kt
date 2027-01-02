package com.mandrecode.tempo.backend.features.sharing.data.repository

import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.core.db.SystemTransactionScope
import com.mandrecode.tempo.backend.features.sharing.domain.model.CategoryInvite
import com.mandrecode.tempo.backend.features.sharing.domain.model.CreateInviteOutcome
import com.mandrecode.tempo.backend.features.sharing.domain.model.CreateInviteParams
import com.mandrecode.tempo.backend.features.sharing.domain.model.InvitePreview
import com.mandrecode.tempo.backend.features.sharing.domain.model.ListInvitesResult
import com.mandrecode.tempo.backend.features.sharing.domain.model.RedeemInviteResult
import com.mandrecode.tempo.backend.features.sharing.domain.model.RedeemedCategoryInvite
import com.mandrecode.tempo.backend.features.sharing.domain.model.RevokeInviteOutcome
import com.mandrecode.tempo.backend.features.sharing.domain.model.ShareableRole
import com.mandrecode.tempo.backend.features.sharing.domain.repository.InviteRepository
import com.mandrecode.tempo.backend.features.sync.domain.model.CategoryRole
import org.jetbrains.exposed.v1.core.IntegerColumnType
import org.jetbrains.exposed.v1.core.VarCharColumnType
import org.jetbrains.exposed.v1.core.statements.StatementType
import org.jetbrains.exposed.v1.exceptions.ExposedSQLException
import java.sql.SQLException
import java.util.UUID
import kotlin.time.Instant

private const val UTC_ISO_FORMAT = """'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'"""
private const val PG_NO_DATA_FOUND = "P0002"
private const val PG_INSUFFICIENT_PRIVILEGE = "42501"
private const val STATUS_REDEEMED = "REDEEMED"
private const val STATUS_ALREADY_MEMBER = "ALREADY_MEMBER"

/**
 * Exposed PostgreSQL implementation of [InviteRepository] backed by V7 `SECURITY DEFINER` helpers
 * and RLS-protected `category_invites`.
 */
class PostgresInviteRepository : InviteRepository {
    override fun createInvite(
        scope: AccountTransactionScope,
        params: CreateInviteParams,
    ): CreateInviteOutcome =
        CreateInviteOutcome.valueOf(
            execSingleString(
                scope = scope,
                stmt =
                    "SELECT public.create_category_invite(" +
                        "?::uuid, ?::uuid, ?, ?, ?::timestamptz, ?::timestamptz, ?::integer)",
                args =
                    listOf(
                        VarCharColumnType() to params.inviteId.toString(),
                        VarCharColumnType() to params.categoryUid.toString(),
                        VarCharColumnType() to params.tokenHash,
                        VarCharColumnType() to params.role.name,
                        VarCharColumnType() to params.createdAt.toString(),
                        VarCharColumnType() to params.expiresAt.toString(),
                        IntegerColumnType().apply { nullable = true } to params.maxUses,
                    ),
            ),
        )

    override fun listActiveInvites(
        scope: AccountTransactionScope,
        categoryUid: UUID,
        now: Instant,
    ): ListInvitesResult =
        try {
            val invites =
                scope.transaction.exec(
                    stmt =
                        "SELECT invite_id::text AS invite_id, category_uid::text AS category_uid, role, " +
                            "to_char(created_at AT TIME ZONE 'UTC', $UTC_ISO_FORMAT) AS created_at_iso, " +
                            "to_char(expires_at AT TIME ZONE 'UTC', $UTC_ISO_FORMAT) AS expires_at_iso, " +
                            "max_uses, use_count " +
                            "FROM public.list_category_invites(?::uuid, ?::timestamptz)",
                    args =
                        listOf(
                            VarCharColumnType() to categoryUid.toString(),
                            VarCharColumnType() to now.toString(),
                        ),
                    explicitStatementType = StatementType.SELECT,
                ) { rs ->
                    buildList {
                        while (rs.next()) {
                            val roleRaw = rs.getString("role")
                            val maxUsesRaw = rs.getInt("max_uses")
                            val maxUses = if (rs.wasNull()) null else maxUsesRaw
                            add(
                                CategoryInvite(
                                    inviteId = UUID.fromString(rs.getString("invite_id")),
                                    categoryUid = UUID.fromString(rs.getString("category_uid")),
                                    role =
                                        ShareableRole.parse(roleRaw)
                                            ?: error("Unknown shareable role: $roleRaw"),
                                    createdAt = Instant.parse(rs.getString("created_at_iso")),
                                    expiresAt = Instant.parse(rs.getString("expires_at_iso")),
                                    maxUses = maxUses,
                                    useCount = rs.getInt("use_count"),
                                ),
                            )
                        }
                    }
                } ?: emptyList()
            ListInvitesResult.Success(invites)
        } catch (ex: ExposedSQLException) {
            mapListException(ex)
        } catch (ex: SQLException) {
            mapListException(ex)
        }

    override fun revokeInvite(
        scope: AccountTransactionScope,
        categoryUid: UUID,
        inviteId: UUID,
        now: Instant,
    ): RevokeInviteOutcome =
        RevokeInviteOutcome.valueOf(
            execSingleString(
                scope = scope,
                stmt = "SELECT public.revoke_category_invite(?::uuid, ?::uuid, ?::timestamptz)",
                args =
                    listOf(
                        VarCharColumnType() to categoryUid.toString(),
                        VarCharColumnType() to inviteId.toString(),
                        VarCharColumnType() to now.toString(),
                    ),
            ),
        )

    override fun previewInvite(
        scope: SystemTransactionScope,
        tokenHash: String,
        now: Instant,
    ): InvitePreview? =
        scope.transaction.exec(
            stmt =
                "SELECT category_name, category_color, category_icon, role, " +
                    "to_char(expires_at AT TIME ZONE 'UTC', $UTC_ISO_FORMAT) AS expires_at_iso " +
                    "FROM public.preview_category_invite(?, ?::timestamptz)",
            args =
                listOf(
                    VarCharColumnType() to tokenHash,
                    VarCharColumnType() to now.toString(),
                ),
            explicitStatementType = StatementType.SELECT,
        ) { rs ->
            if (!rs.next()) {
                null
            } else {
                val roleRaw = rs.getString("role")
                InvitePreview(
                    categoryName = rs.getString("category_name"),
                    categoryColor = rs.getString("category_color"),
                    categoryIcon = rs.getString("category_icon"),
                    role = ShareableRole.parse(roleRaw) ?: error("Unknown shareable role: $roleRaw"),
                    expiresAt = Instant.parse(rs.getString("expires_at_iso")),
                )
            }
        }

    override fun redeemInvite(
        scope: AccountTransactionScope,
        tokenHash: String,
        now: Instant,
    ): RedeemInviteResult =
        scope.transaction.exec(
            stmt =
                "SELECT status, category_uid::text AS category_uid, category_name, role, " +
                    "to_char(joined_at AT TIME ZONE 'UTC', $UTC_ISO_FORMAT) AS joined_at_iso " +
                    "FROM public.redeem_category_invite(?, ?::timestamptz)",
            args =
                listOf(
                    VarCharColumnType() to tokenHash,
                    VarCharColumnType() to now.toString(),
                ),
            explicitStatementType = StatementType.SELECT,
        ) { rs ->
            if (!rs.next()) {
                return@exec RedeemInviteResult.InvalidOrInactive
            }
            when (val status = rs.getString("status")) {
                STATUS_REDEEMED -> {
                    val roleRaw = rs.getString("role")
                    RedeemInviteResult.Redeemed(
                        RedeemedCategoryInvite(
                            categoryUid = UUID.fromString(rs.getString("category_uid")),
                            categoryName = rs.getString("category_name"),
                            role = CategoryRole.parse(roleRaw) ?: error("Unknown category role: $roleRaw"),
                            joinedAt = Instant.parse(rs.getString("joined_at_iso")),
                        ),
                    )
                }

                STATUS_ALREADY_MEMBER -> {
                    RedeemInviteResult.AlreadyMember
                }

                else -> {
                    if (status == "INVALID_OR_INACTIVE") {
                        RedeemInviteResult.InvalidOrInactive
                    } else {
                        error("Unexpected redeem status: $status")
                    }
                }
            }
        } ?: RedeemInviteResult.InvalidOrInactive

    private fun execSingleString(
        scope: AccountTransactionScope,
        stmt: String,
        args: List<Pair<org.jetbrains.exposed.v1.core.IColumnType<*>, Any?>>,
    ): String =
        checkNotNull(
            scope.transaction.exec(
                stmt = stmt,
                args = args,
                explicitStatementType = StatementType.SELECT,
            ) { rs ->
                if (rs.next()) rs.getString(1) else null
            },
        ) { "Expected scalar result from SQL helper" }

    private fun mapListException(ex: Exception): ListInvitesResult {
        val sqlState =
            when (ex) {
                is ExposedSQLException -> ex.sqlState
                is SQLException -> ex.sqlState
                else -> null
            }
        return when (sqlState) {
            PG_NO_DATA_FOUND -> ListInvitesResult.NotFound
            PG_INSUFFICIENT_PRIVILEGE -> ListInvitesResult.Forbidden
            else -> throw ex
        }
    }
}
