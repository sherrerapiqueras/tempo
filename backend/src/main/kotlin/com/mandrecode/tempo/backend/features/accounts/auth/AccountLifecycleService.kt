package com.mandrecode.tempo.backend.features.accounts.auth

import com.mandrecode.tempo.backend.core.http.ServiceUnavailableException
import com.mandrecode.tempo.backend.core.http.UnauthorizedException
import com.mandrecode.tempo.backend.features.accounts.domain.AccountDeletionParticipant
import com.mandrecode.tempo.backend.features.accounts.domain.AccountExportBackupBuilder
import com.mandrecode.tempo.backend.features.accounts.domain.AccountExportContributor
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

/**
 * Orchestrates GDPR cloud data export (`GET /v1/account/export`), transactional hard-deletion
 * (`DELETE /v1/account`), and verified browser-based deletion (`POST /account/delete`).
 */
class AccountLifecycleService(
    private val accountRepository: AccountRepository,
    private val deviceRepository: DeviceRepository,
    private val linkedIdentityRepository: LinkedIdentityRepository,
    private val verifiers: Map<IdentityProvider, OidcTokenVerifier>,
    private val hooks: AccountLifecycleHooks = AccountLifecycleHooks(),
    private val clock: () -> Instant = { Clock.System.now() },
) {
    suspend fun exportAccount(principal: DevicePrincipal): AccountExportResponse {
        requireActiveCallerDevice(principal)
        val account =
            accountRepository.findById(principal.accountId)
                ?: throw UnauthorizedException(detail = SESSION_REVOKED_DETAIL)
        val linkedProviders =
            linkedIdentityRepository
                .listProvidersForAccount(principal.accountId)
                .map { it.wireName }
        val devices =
            deviceRepository.listForAccount(principal.accountId).map { device ->
                AccountExportDeviceDto(
                    id = device.id.toString(),
                    createdAt = device.createdAt.toString(),
                    lastSeenAt = device.lastSeenAt.toString(),
                )
            }
        val builder = AccountExportBackupBuilder()
        hooks.exportContributors.forEach { contributor ->
            contributor.contribute(principal.accountId, builder)
        }
        val now = clock()
        return AccountExportResponse(
            exportVersion = AccountExportResponse.EXPORT_VERSION,
            exportedAt = now.toString(),
            account =
                AccountExportAccountDto(
                    accountId = account.id.toString(),
                    createdAt = account.createdAt.toString(),
                    linkedProviders = linkedProviders,
                ),
            devices = devices,
            backup =
                AccountExportBackupDto(
                    schemaVersion = AccountExportResponse.BACKUP_SCHEMA_VERSION,
                    appVersion = AccountExportResponse.BACKEND_APP_VERSION,
                    exportedAt = formatLocalDateTime(now),
                    categories = builder.categories.toList(),
                    taskSections = builder.taskSections.toList(),
                    tasks = builder.tasks.toList(),
                    habits = builder.habits.toList(),
                    habitChains = builder.habitChains.toList(),
                    habitChainMembers = builder.habitChainMembers.toList(),
                    settings = builder.settings ?: JsonNull,
                    focusSessions = builder.focusSessions.toList(),
                ),
        )
    }

    suspend fun deleteAccount(principal: DevicePrincipal) {
        requireActiveCallerDevice(principal)
        val deleted = deleteAccountById(principal.accountId)
        if (!deleted) {
            throw UnauthorizedException(detail = SESSION_REVOKED_DETAIL)
        }
    }

    suspend fun deleteLinkedAccountByIdentity(
        providerRaw: String,
        idToken: String,
    ): WebAccountDeletionOutcome {
        val provider = IdentityProvider.parse(providerRaw)
        val verifier = provider?.let { verifiers[it] }
        return when {
            provider == null || idToken.isBlank() -> WebAccountDeletionOutcome.InvalidToken
            verifier == null -> WebAccountDeletionOutcome.ProviderUnavailable
            else -> verifyAndDeleteByIdentity(verifier, idToken)
        }
    }

    private suspend fun verifyAndDeleteByIdentity(
        verifier: OidcTokenVerifier,
        idToken: String,
    ): WebAccountDeletionOutcome =
        try {
            val verified = verifier.verify(idToken)
            val accountId =
                linkedIdentityRepository.resolveAccountByLinkedIdentity(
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
        accountRepository.deleteWithCleanup(accountId) { scope ->
            hooks.deletionParticipants.forEach { participant ->
                participant.onAccountDeleting(scope)
            }
        }

    private suspend fun requireActiveCallerDevice(principal: DevicePrincipal) {
        deviceRepository.findById(
            accountId = principal.accountId,
            deviceId = principal.deviceId,
        ) ?: throw UnauthorizedException(detail = SESSION_REVOKED_DETAIL)
    }

    private fun formatLocalDateTime(instant: Instant): String = instant.toLocalDateTime(TimeZone.UTC).toString()

    companion object {
        private const val SESSION_REVOKED_DETAIL = "Device session is no longer active."
    }
}
