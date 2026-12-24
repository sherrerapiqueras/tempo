package com.mandrecode.tempo.features.cloud.data.repository

import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.features.backup.domain.repository.BackupRepository
import com.mandrecode.tempo.features.cloud.domain.model.CloudCredential
import com.mandrecode.tempo.features.cloud.domain.model.CloudError
import com.mandrecode.tempo.features.cloud.domain.model.CloudRestoreState
import com.mandrecode.tempo.features.cloud.domain.model.CloudResult
import com.mandrecode.tempo.features.cloud.domain.model.TransferProtectionStatus
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Instant

/** Unit tests for Stage 2 Block Store restore concurrency, delete-retry, and cross-account mirror fixes (#291). */
class CloudAccountRepositoryRestoreSecurityTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
    private val sampleExpiry = Instant.parse("2026-12-22T21:00:00Z")

    private val initialCredential =
        CloudCredential(
            accountId = "acc-1",
            deviceId = "dev-1",
            accessToken = "stale-access",
            refreshToken = "refresh-1",
            expiresAt = sampleExpiry,
        )

    private val account2 =
        CloudCredential(
            accountId = "acc-2",
            deviceId = "dev-2",
            accessToken = "acc2-access",
            refreshToken = "acc2-refresh",
            expiresAt = sampleExpiry,
        )

    @Test
    fun givenBlockStoreDeleteFailsOnClear_whenCheckingRestore_thenSuppressesResurrectionUntilRetrySucceeds() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.OK) }
            val store = FakeCredentialStore(stored = initialCredential)
            val transferStore =
                FakeCloudSecretTransferStore(storedCredential = initialCredential).apply {
                    deleteCredentialResult = false
                }
            val prefs = InMemorySharedPreferences()
            val repository =
                testCloudAccountRepository(engine, store, transferStore, testBackupRepo(hasData = true), prefs = prefs)

            repository.clearCloudAccount()

            assertThat(store.stored).isNull()
            assertThat(transferStore.storedCredential).isEqualTo(initialCredential)
            assertThat(prefs.getBoolean(CloudAccountRepositoryImpl.KEY_PENDING_BLOCK_STORE_DELETE, false)).isTrue()

            val firstRestore = repository.checkSecretRestore()
            assertThat(firstRestore).isEqualTo(CloudRestoreState.LocalOnly)
            assertThat(store.stored).isNull()
            assertThat(repository.currentAccount.value).isNull()
            assertThat(transferStore.deleteCredentialCalls).isEqualTo(2)
            assertThat(transferStore.readCredentialCalls).isEqualTo(0)
            assertThat(prefs.getBoolean(CloudAccountRepositoryImpl.KEY_PENDING_BLOCK_STORE_DELETE, false)).isTrue()

            transferStore.deleteCredentialResult = true
            val secondRestore = repository.checkSecretRestore()
            assertThat(secondRestore).isEqualTo(CloudRestoreState.LocalOnly)
            assertThat(store.stored).isNull()
            assertThat(transferStore.storedCredential).isNull()
            assertThat(transferStore.deleteCredentialCalls).isEqualTo(3)
            assertThat(prefs.getBoolean(CloudAccountRepositoryImpl.KEY_PENDING_BLOCK_STORE_DELETE, false)).isFalse()
        }

    @Test
    fun givenBlockStoreDeleteThrowsOnRevokeCurrent_whenCheckingRestore_thenPersistsFlagAndSuppressesResurrection() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.NoContent) }
            val store = FakeCredentialStore(stored = initialCredential)
            val transferStore =
                FakeCloudSecretTransferStore(storedCredential = initialCredential).apply {
                    failDeleteCredentialWith = IllegalStateException("Play Services down")
                }
            val prefs = InMemorySharedPreferences()
            val repository =
                testCloudAccountRepository(engine, store, transferStore, testBackupRepo(hasData = false), prefs = prefs)

            val result = repository.revokeDevice("dev-1")

            assertThat(result).isEqualTo(CloudResult.Success(Unit))
            assertThat(store.stored).isNull()
            assertThat(prefs.getBoolean(CloudAccountRepositoryImpl.KEY_PENDING_BLOCK_STORE_DELETE, false)).isTrue()

            val restoreState = repository.checkSecretRestore()
            assertThat(restoreState).isEqualTo(CloudRestoreState.LocalOnly)
            assertThat(store.stored).isNull()
            assertThat(repository.currentAccount.value).isNull()
        }

    @Test
    fun givenBlockStoreDeleteFailsOnRefresh401_whenCheckingRestore_thenPersistsFlagAndSuppressesResurrection() =
        runTest {
            val engine =
                MockEngine {
                    respond(
                        content = """{"code":"UNAUTHORIZED","retryable":false}""",
                        status = HttpStatusCode.Unauthorized,
                        headers = jsonHeaders,
                    )
                }
            val store = FakeCredentialStore(stored = initialCredential)
            val transferStore =
                FakeCloudSecretTransferStore(storedCredential = initialCredential).apply {
                    deleteCredentialResult = false
                }
            val prefs = InMemorySharedPreferences()
            val repository =
                testCloudAccountRepository(engine, store, transferStore, testBackupRepo(hasData = false), prefs = prefs)

            val result = repository.listDevices()

            assertThat(result).isEqualTo(CloudResult.Failure(CloudError.SessionRevoked))
            assertThat(prefs.getBoolean(CloudAccountRepositoryImpl.KEY_PENDING_BLOCK_STORE_DELETE, false)).isTrue()
            assertThat(repository.checkSecretRestore()).isEqualTo(CloudRestoreState.LocalOnly)
            assertThat(store.stored).isNull()
        }

    @Test
    fun givenPendingDeleteFlag_whenUserCreatesNewAccount_thenClearsFlag() =
        runTest {
            val engine =
                MockEngine {
                    respond(
                        content =
                            """
                            {
                              "accountId": "acc-new",
                              "deviceId": "dev-new",
                              "accessToken": "acc-new-access",
                              "refreshToken": "acc-new-refresh",
                              "tokenType": "Bearer",
                              "expiresAt": "2026-12-22T21:30:00Z"
                            }
                            """.trimIndent(),
                        status = HttpStatusCode.Created,
                        headers = jsonHeaders,
                    )
                }
            val store = FakeCredentialStore(stored = null)
            val transferStore =
                FakeCloudSecretTransferStore(
                    status = TransferProtectionStatus.UNAVAILABLE,
                    storedCredential = initialCredential,
                )
            val prefs =
                InMemorySharedPreferences().apply {
                    values[CloudAccountRepositoryImpl.KEY_PENDING_BLOCK_STORE_DELETE] = true
                }
            val repository = testCloudAccountRepository(engine, store, transferStore, prefs = prefs)

            val result = repository.createAnonymousAccount()

            assertThat(result).isInstanceOf(CloudResult.Success::class.java)
            assertThat(prefs.getBoolean(CloudAccountRepositoryImpl.KEY_PENDING_BLOCK_STORE_DELETE, false)).isFalse()
            assertThat(repository.currentAccount.value?.accountId).isEqualTo("acc-new")
        }

    @Test
    fun givenPendingDeleteFlagAndUnavailableStatus_whenCheckingRestore_thenStillRetriesDelete() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.OK) }
            val store = FakeCredentialStore(stored = null)
            val transferStore =
                FakeCloudSecretTransferStore(
                    status = TransferProtectionStatus.UNAVAILABLE,
                    storedCredential = initialCredential,
                )
            val prefs =
                InMemorySharedPreferences().apply {
                    values[CloudAccountRepositoryImpl.KEY_PENDING_BLOCK_STORE_DELETE] = true
                }
            val repository = testCloudAccountRepository(engine, store, transferStore, prefs = prefs)

            val state = repository.checkSecretRestore()

            assertThat(state).isEqualTo(CloudRestoreState.LocalOnly)
            assertThat(transferStore.deleteCredentialCalls).isEqualTo(1)
            assertThat(transferStore.storedCredential).isNull()
            assertThat(prefs.getBoolean(CloudAccountRepositoryImpl.KEY_PENDING_BLOCK_STORE_DELETE, false)).isFalse()
        }

    @Test
    fun givenDifferentAccountLocalCredential_whenPendingDeleteFalse_thenMirrorsLocalToBlockStore() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.OK) }
            val store = FakeCredentialStore(stored = account2)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = initialCredential)
            val repository = testCloudAccountRepository(engine, store, transferStore, testBackupRepo(hasData = true))

            val state = repository.checkSecretRestore()

            assertThat(state).isEqualTo(CloudRestoreState.Active)
            assertThat(transferStore.storedCredential).isEqualTo(account2)
            assertThat(transferStore.saveCredentialCalls).isEqualTo(1)
        }

    @Test
    fun givenDifferentAccountLocalCredentialAndPendingDeleteTrue_whenDeleteStillFails_thenDoesNotMirror() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.OK) }
            val store = FakeCredentialStore(stored = account2)
            val transferStore =
                FakeCloudSecretTransferStore(storedCredential = initialCredential).apply {
                    deleteCredentialResult = false
                }
            val prefs =
                InMemorySharedPreferences().apply {
                    values[CloudAccountRepositoryImpl.KEY_PENDING_BLOCK_STORE_DELETE] = true
                }
            val repository =
                testCloudAccountRepository(engine, store, transferStore, testBackupRepo(hasData = true), prefs = prefs)

            val state = repository.checkSecretRestore()

            assertThat(state).isEqualTo(CloudRestoreState.Active)
            assertThat(transferStore.saveCredentialCalls).isEqualTo(0)
            assertThat(transferStore.deleteCredentialCalls).isEqualTo(1)
        }

    @Test
    fun givenClearRunsDuringCheckSecretRestoreRead_whenRestoreFinishes_thenDoesNotResurrectOrRevert() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.OK) }
            val store = FakeCredentialStore(stored = null)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = initialCredential)
            val prefs = InMemorySharedPreferences()
            val repository =
                testCloudAccountRepository(engine, store, transferStore, testBackupRepo(hasData = true), prefs = prefs)
            transferStore.onReadCredential = {
                transferStore.deleteCredentialResult = false
                repository.clearCloudAccount()
            }

            val state = repository.checkSecretRestore()

            assertThat(state).isEqualTo(CloudRestoreState.LocalOnly)
            assertThat(store.stored).isNull()
            assertThat(repository.currentAccount.value).isNull()
            assertThat(repository.restoreState.value).isEqualTo(CloudRestoreState.LocalOnly)
        }

    @Test
    fun givenAccountSwitchedDuringCheckSecretRestoreRead_whenRestoreFinishes_thenKeepsAccount2() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.OK) }
            val store = FakeCredentialStore(stored = initialCredential)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = initialCredential)
            val repository = testCloudAccountRepository(engine, store, transferStore, testBackupRepo(hasData = true))
            transferStore.onReadCredential = {
                repository.saveCredential(account2)
            }

            val state = repository.checkSecretRestore()

            assertThat(state).isEqualTo(CloudRestoreState.Active)
            assertThat(store.stored).isEqualTo(account2)
            assertThat(repository.currentAccount.value).isEqualTo(account2.toAccount())
            assertThat(transferStore.storedCredential).isEqualTo(account2)
        }

    @Test
    fun givenClearRunsDuringCheckSecretRestoreMirror_whenMirrorFinishes_thenCompensatingDeleteRemovesStaleCopy() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.OK) }
            val store = FakeCredentialStore(stored = initialCredential)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = null)
            val prefs = InMemorySharedPreferences()
            val repository =
                testCloudAccountRepository(engine, store, transferStore, testBackupRepo(hasData = true), prefs = prefs)
            var clearedOnce = false
            transferStore.onSaveCredential = {
                if (!clearedOnce) {
                    clearedOnce = true
                    repository.clearCloudAccount()
                }
            }

            val state = repository.checkSecretRestore()

            assertThat(state).isEqualTo(CloudRestoreState.LocalOnly)
            assertThat(store.stored).isNull()
            assertThat(repository.currentAccount.value).isNull()
            assertThat(repository.restoreState.value).isEqualTo(CloudRestoreState.LocalOnly)
            assertThat(transferStore.storedCredential).isNull()
            assertThat(transferStore.deleteCredentialCalls).isEqualTo(2)
            assertThat(prefs.getBoolean(CloudAccountRepositoryImpl.KEY_PENDING_BLOCK_STORE_DELETE, false)).isFalse()
        }

    @Test
    fun givenAccountSwitchedDuringCheckSecretRestoreMirror_whenMirrorFinishes_thenReMirrorsAccount2() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.OK) }
            val store = FakeCredentialStore(stored = initialCredential)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = null)
            val repository = testCloudAccountRepository(engine, store, transferStore, testBackupRepo(hasData = true))
            var switchedOnce = false
            transferStore.onSaveCredential = {
                if (!switchedOnce) {
                    switchedOnce = true
                    repository.saveCredential(account2)
                }
            }

            val state = repository.checkSecretRestore()

            assertThat(state).isEqualTo(CloudRestoreState.Active)
            assertThat(store.stored).isEqualTo(account2)
            assertThat(repository.currentAccount.value).isEqualTo(account2.toAccount())
            assertThat(transferStore.storedCredential).isEqualTo(account2)
        }

    @Test
    fun givenClearRunsDuringHasLocalDataAfterHydration_whenRestoreFinishes_thenDoesNotRevertRestoreState() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.OK) }
            val store = FakeCredentialStore(stored = null)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = initialCredential)
            lateinit var repository: CloudAccountRepositoryImpl
            val backupRepository =
                mockk<BackupRepository> {
                    coEvery { hasUserData() } coAnswers {
                        repository.clearCloudAccount()
                        false
                    }
                }
            repository = testCloudAccountRepository(engine, store, transferStore, backupRepository)

            val state = repository.checkSecretRestore()

            assertThat(state).isEqualTo(CloudRestoreState.LocalOnly)
            assertThat(store.stored).isNull()
            assertThat(repository.currentAccount.value).isNull()
            assertThat(repository.restoreState.value).isEqualTo(CloudRestoreState.LocalOnly)
        }

    @Test
    fun givenRestoredWithoutLocalData_whenCheckSecretRestoreRunsAgain_thenKeepsBannerUntilLocalDataExists() =
        runTest {
            val engine = MockEngine { respond("", HttpStatusCode.OK) }
            val store = FakeCredentialStore(stored = null)
            val transferStore = FakeCloudSecretTransferStore(storedCredential = initialCredential)
            var hasData = false
            val backupRepository =
                mockk<BackupRepository> {
                    coEvery { hasUserData() } coAnswers { hasData }
                }
            val repository = testCloudAccountRepository(engine, store, transferStore, backupRepository)

            val firstState = repository.checkSecretRestore()
            assertThat(firstState).isEqualTo(CloudRestoreState.RestoredWithoutLocalData(initialCredential.toAccount()))

            val secondState = repository.checkSecretRestore()
            assertThat(secondState).isEqualTo(CloudRestoreState.RestoredWithoutLocalData(initialCredential.toAccount()))
            assertThat(repository.restoreState.value)
                .isEqualTo(CloudRestoreState.RestoredWithoutLocalData(initialCredential.toAccount()))

            hasData = true
            val thirdState = repository.checkSecretRestore()
            assertThat(thirdState).isEqualTo(CloudRestoreState.Active)
            assertThat(repository.restoreState.value).isEqualTo(CloudRestoreState.Active)
        }
}
