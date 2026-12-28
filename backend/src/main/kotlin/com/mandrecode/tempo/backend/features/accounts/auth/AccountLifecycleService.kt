package com.mandrecode.tempo.backend.features.accounts.auth

import com.mandrecode.tempo.backend.core.db.AccountTransactionScope
import com.mandrecode.tempo.backend.core.db.DatabaseClient
import com.mandrecode.tempo.backend.core.http.ServiceUnavailableException
import com.mandrecode.tempo.backend.core.http.UnauthorizedException
import com.mandrecode.tempo.backend.features.accounts.domain.AccountDeletionParticipant
import com.mandrecode.tempo.backend.features.accounts.domain.AccountExportBackupBuilder
import com.mandrecode.tempo.backend.features.accounts.domain.AccountExportContributor
import com.mandrecode.tempo.backend.features.accounts.domain.model.Account
import com.mandrecode.tempo.backend.features.accounts.domain.model.IdentityProvider
import com.mandrecode.tempo.backend.features.accounts.domain.repository.AccountRepository
import com.mandrecode.tempo.backend.features.accounts.domain.repository.DeviceRepository
import com.mandrecode.tempo.backend.features.accounts.domain.repository.LinkedIdentityRepository
import com.mandrecode.tempo.backend.features.accounts.dto.AccountExportAccountDto
import com.mandrecode.tempo.backend.features.accounts.dto.AccountExportBackupDto
import com.mandrecode.tempo.backend.features.accounts.dto.AccountExportDeviceDto
import com.mandrecode.tempo.backend.features.accounts.dto.AccountExportResponse
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonNull
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Persistence and transaction collaborators required by [AccountLifecycleService].
 */
data class AccountLifecycleStores(
    val databaseClient: DatabaseClient,
    val accounts: AccountRepository,
    val devices: DeviceRepository,
    val linkedIdentities: LinkedIdentityRepository,
)

/**
 * Grouped Phase 4/5 extension hooks invoked during account export and hard-deletion.
 */
data class AccountLifecycleHooks(
    val deletionParticipants: List<AccountDeletionParticipant> = emptyList(),
    val exportContributors: List<AccountExportContributor> = emptyList(),
)

/**
 * Privacy-safe outcome returned by [AccountLifecycleService.deleteLinkedAccountByIdentity] for the
 * public web deletion flow. Never carries emails, subjects, account IDs, or tokens.
 */
sealed interface WebAccountDeletionOutcome {
    data object Deleted : WebAccountDeletionOutcome

    data object AccountNotFound : WebAccountDeletionOutcome

    data object InvalidToken : WebAccountDeletionOutcome

    data object ProviderUnavailable : WebAccountDeletionOutcome
}

private data class ExportSnapshot(
    val account: Account,
    val linkedProviders: List<String>,
    val devices: List<AccountExportDeviceDto>,
    val builder: AccountExportBackupBuilder,
)

/**
 * Orchestrates GDPR cloud data export (`GET /v1/account/export`), transactional hard-deletion
 * (`DELETE /v1/account`), and verified browser-based deletion (`POST /account/delete`).
 *
 * [webVerifiers] must contain only web-client-pinned verifiers (never mobile OAuth client IDs).
 */
class AccountLifecycleService(
    private val stores: AccountLifecycleStores,
    private val webVerifiers: Map<IdentityProvider, OidcTokenVerifier>,
    private val hooks: AccountLifecycleHooks = AccountLifecycleHooks(),
    private val clock: () -> Instant = { Clock.System.now() },
) {
    suspend fun exportAccount(principal: DevicePrincipal): AccountExportResponse {
        val snapshot =
            stores.databaseClient.inAccountTransaction(
                accountId = principal.accountId,
                readOnlySnapshot = true,
            ) {
                readExportSnapshot(this, principal.deviceId)
            }
        return buildExportResponse(snapshot, clock())
    }

    private fun readExportSnapshot(
        scope: AccountTransactionScope,
        callerDeviceId: UUID,
    ): ExportSnapshot {
        stores.devices.findById(
            scope = scope,
            deviceId = callerDeviceId,
        ) ?: throw UnauthorizedException(detail = SESSION_REVOKED_DETAIL)
        val account =
            stores.accounts.findById(scope)
                ?: throw UnauthorizedException(detail = SESSION_REVOKED_DETAIL)
        val linkedProviders =
            stores.linkedIdentities
                .listProvidersForAccount(scope)
                .map { it.wireName }
        val devices =
            stores.devices.listForAccount(scope).map { device ->
                AccountExportDeviceDto(
                    id = device.id.toString(),
                    createdAt = device.createdAt.toString(),
                    lastSeenAt = device.lastSeenAt.toString(),
                )
            }
        val builder = AccountExportBackupBuilder()
        hooks.exportContributors.forEach { contributor ->
            contributor.contribute(scope, builder)
        }
        return ExportSnapshot(
            account = account,
            linkedProviders = linkedProviders,
            devices = devices,
            builder = builder,
        )
    }

    private fun buildExportResponse(
        snapshot: ExportSnapshot,
        now: Instant,
    ): AccountExportResponse =
        AccountExportResponse(
            exportVersion = AccountExportResponse.EXPORT_VERSION,
            exportedAt = now.toString(),
            account =
                AccountExportAccountDto(
                    accountId = snapshot.account.id.toString(),
                    createdAt = snapshot.account.createdAt.toString(),
                    linkedProviders = snapshot.linkedProviders,
                ),
            devices = snapshot.devices,
            backup =
                AccountExportBackupDto(
                    schemaVersion = AccountExportResponse.BACKUP_SCHEMA_VERSION,
                    appVersion = AccountExportResponse.BACKEND_APP_VERSION,
                    exportedAt = formatLocalDateTime(now),
                    categories = snapshot.builder.categories.toList(),
                    taskSections = snapshot.builder.taskSections.toList(),
                    tasks = snapshot.builder.tasks.toList(),
                    habits = snapshot.builder.habits.toList(),
                    habitChains = snapshot.builder.habitChains.toList(),
                    habitChainMembers = snapshot.builder.habitChainMembers.toList(),
                    settings = snapshot.builder.settings ?: JsonNull,
                    focusSessions = snapshot.builder.focusSessions.toList(),
                ),
        )

    suspend fun deleteAccount(principal: DevicePrincipal) {
        val deleted =
            stores.databaseClient.inAccountTransaction(principal.accountId) {
                stores.devices.findById(
                    scope = this,
                    deviceId = principal.deviceId,
                ) ?: throw UnauthorizedException(detail = SESSION_REVOKED_DETAIL)
                stores.accounts.deleteWithCleanup(this) { scope ->
                    hooks.deletionParticipants.forEach { participant ->
                        participant.onAccountDeleting(scope)
                    }
                }
            }
        if (!deleted) {
            throw UnauthorizedException(detail = SESSION_REVOKED_DETAIL)
        }
    }

    suspend fun deleteLinkedAccountByIdentity(
        providerRaw: String,
        idToken: String,
        expectedNonce: String,
    ): WebAccountDeletionOutcome {
        val provider = IdentityProvider.parse(providerRaw)
        val verifier = provider?.let { webVerifiers[it] }
        return when {
            provider == null || idToken.isBlank() || expectedNonce.isBlank() -> WebAccountDeletionOutcome.InvalidToken
            verifier == null -> WebAccountDeletionOutcome.ProviderUnavailable
            else -> verifyAndDeleteByIdentity(verifier, idToken, expectedNonce)
        }
    }

    private suspend fun verifyAndDeleteByIdentity(
        verifier: OidcTokenVerifier,
        idToken: String,
        rawNonce: String,
    ): WebAccountDeletionOutcome =
        try {
            val expectedNonceHash = AccountLinkingService.sha256Hex(rawNonce)
            val verified = verifier.verify(idToken = idToken, expectedNonce = expectedNonceHash)
            val accountId =
                stores.linkedIdentities.resolveAccountByLinkedIdentity(
                    provider = verified.provider,
                    providerSubject = verified.subject,
                )
            if (accountId != null && deleteAccountById(accountId)) {
                WebAccountDeletionOutcome.Deleted
            } else {
                WebAccountDeletionOutcome.AccountNotFound
            }
        } catch (_: UnauthorizedException) {
            WebAccountDeletionOutcome.InvalidToken
        } catch (_: ServiceUnavailableException) {
            WebAccountDeletionOutcome.ProviderUnavailable
        }

    internal suspend fun deleteAccountById(accountId: UUID): Boolean =
        stores.accounts.deleteWithCleanup(accountId) { scope ->
            hooks.deletionParticipants.forEach { participant ->
                participant.onAccountDeleting(scope)
            }
        }

    private fun formatLocalDateTime(instant: Instant): String = instant.toLocalDateTime(TimeZone.UTC).toString()

    companion object {
        private const val SESSION_REVOKED_DETAIL = "Device session is no longer active."
    }
}
