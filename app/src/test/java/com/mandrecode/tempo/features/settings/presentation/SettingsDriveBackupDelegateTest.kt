package com.mandrecode.tempo.features.settings.presentation

import android.app.PendingIntent
import android.content.Intent
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.core.domain.model.FeatureFlag
import com.mandrecode.tempo.core.domain.model.FeatureFlags
import com.mandrecode.tempo.features.backup.domain.model.BackupFrequency
import com.mandrecode.tempo.features.backup.domain.model.DriveBackupFailure
import com.mandrecode.tempo.features.backup.domain.repository.BackupPassphraseStore
import com.mandrecode.tempo.features.backup.domain.repository.CloudBackupException
import com.mandrecode.tempo.features.backup.domain.usecase.ChangeBackupPassphraseUseCase
import com.mandrecode.tempo.features.backup.domain.usecase.DisableDriveBackupUseCase
import com.mandrecode.tempo.features.backup.domain.usecase.EnableDriveBackupUseCase
import com.mandrecode.tempo.features.backup.domain.usecase.FakeAuthorization
import com.mandrecode.tempo.features.backup.domain.usecase.FakeCloudSecretTransferStore
import com.mandrecode.tempo.features.backup.domain.usecase.FakeCloudStore
import com.mandrecode.tempo.features.backup.domain.usecase.FakeDrivePreferences
import com.mandrecode.tempo.features.backup.domain.usecase.FakePassphraseStore
import com.mandrecode.tempo.features.backup.domain.usecase.FakeScheduler
import com.mandrecode.tempo.features.backup.domain.usecase.RefreshDriveBackupStatusUseCase
import com.mandrecode.tempo.features.backup.domain.usecase.RunDriveBackupNowUseCase
import com.mandrecode.tempo.features.backup.domain.usecase.SetDrivePassphraseTransferUseCase
import com.mandrecode.tempo.features.backup.domain.usecase.SteppingClock
import com.mandrecode.tempo.features.backup.domain.usecase.UpdateDriveBackupScheduleUseCase
import com.mandrecode.tempo.features.backup.presentation.driveRestoreFlow
import com.mandrecode.tempo.features.cloud.domain.model.TransferProtectionStatus
import com.mandrecode.tempo.features.cloud.domain.usecase.ObserveTransferProtectionStatusUseCase
import com.mandrecode.tempo.features.cloud.domain.usecase.RefreshTransferProtectionStatusUseCase
import com.mandrecode.tempo.infrastructure.backup.drive.GoogleDriveAuthorization
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import com.mandrecode.tempo.features.settings.presentation.SettingsContract.DriveBackupDialog as Dialog
import com.mandrecode.tempo.features.settings.presentation.SettingsContract.UiEvent.DriveBackup as Event

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsDriveBackupDelegateTest {
    private val store = FakePassphraseStore()
    private val preferences = FakeDrivePreferences()
    private val scheduler = FakeScheduler()
    private val authorization = mockk<GoogleDriveAuthorization>()
    private val delegate = driveBackupDelegate(authorization, store, preferences, scheduler)
    private var state = SettingsContract.UiState()
    private val effects = mutableListOf<SettingsContract.UiEffect>()

    private fun TestScope.host() =
        SettingsBackupDelegate.Host(
            scope = backgroundScope,
            updateState = { state = it(state) },
            sendEffect = { effects += it },
        )

    @Test
    fun `turning on with access already granted asks for the passphrase, then enables`() =
        runTest(UnconfinedTestDispatcher()) {
            coEvery { authorization.consentIntent() } returns null
            val host = host()

            delegate.onEvent(Event.TurnOnClicked, host)
            assertThat(state.driveBackupDialog).isEqualTo(Dialog.SetPassphrase(isChange = false))

            delegate.onEvent(Event.PassphraseConfirmed("pw".toCharArray(), "pw".toCharArray()), host)

            assertThat(state.driveBackupDialog).isNull()
            assertThat(store.stored).isEqualTo("pw")
            assertThat(preferences.settings.value.enabled).isTrue()
            assertThat(scheduler.runNowCalls).isEqualTo(1)
        }

    @Test
    fun `turning on shows Google's consent, and only a granted result moves on`() =
        runTest(UnconfinedTestDispatcher()) {
            val consent = mockk<PendingIntent>()
            coEvery { authorization.consentIntent() } returns consent
            val host = host()

            delegate.onEvent(Event.TurnOnClicked, host)
            assertThat(effects.single()).isEqualTo(SettingsContract.UiEffect.LaunchDriveConsent(consent))

            every { authorization.consentOutcome(null) } returns GoogleDriveAuthorization.ConsentOutcome.CANCELLED
            delegate.onEvent(Event.ConsentFinished(null), host)
            assertThat(state.driveBackupDialog).isNull()

            val granted = mockk<Intent>()
            every { authorization.consentOutcome(granted) } returns GoogleDriveAuthorization.ConsentOutcome.GRANTED
            delegate.onEvent(Event.TurnOnClicked, host)
            delegate.onEvent(Event.ConsentFinished(granted), host)
            assertThat(state.driveBackupDialog).isEqualTo(Dialog.SetPassphrase(isChange = false))
        }

    @Test
    fun `when Google refuses after an account is picked, it says so`() =
        runTest(UnconfinedTestDispatcher()) {
            coEvery { authorization.consentIntent() } returns mockk()
            val refused = mockk<Intent>()
            every { authorization.consentOutcome(refused) } returns GoogleDriveAuthorization.ConsentOutcome.FAILED
            val host = host()

            delegate.onEvent(Event.TurnOnClicked, host)
            delegate.onEvent(Event.ConsentFinished(refused), host)

            assertThat(state.driveBackupDialog).isEqualTo(Dialog.Unavailable)
        }

    @Test
    fun `when Drive cannot be authorised at all, it says so`() =
        runTest(UnconfinedTestDispatcher()) {
            coEvery { authorization.consentIntent() } throws CloudBackupException(DriveBackupFailure.UNEXPECTED)

            delegate.onEvent(Event.TurnOnClicked, host())

            assertThat(state.driveBackupDialog).isEqualTo(Dialog.Unavailable)
        }

    @Test
    fun `reconnecting clears the lost-access failure and backs up again once access is granted`() =
        runTest(UnconfinedTestDispatcher()) {
            preferences.updateSettings(preferences.settings.value.copy(enabled = true))
            preferences.recordFailure(DriveBackupFailure.AUTHORIZATION_NEEDED, atMillis = 5)
            coEvery { authorization.consentIntent() } returns null

            delegate.onEvent(Event.ReconnectClicked, host())

            assertThat(preferences.status.value.currentFailure).isNull()
            assertThat(scheduler.runNowCalls).isEqualTo(1)
            assertThat(state.driveBackupDialog).isNull()
        }

    @Test
    fun `a mismatched passphrase keeps the dialog open and stores nothing`() =
        runTest(UnconfinedTestDispatcher()) {
            coEvery { authorization.consentIntent() } returns null
            val host = host()
            delegate.onEvent(Event.TurnOnClicked, host)

            delegate.onEvent(Event.PassphraseConfirmed("a".toCharArray(), "b".toCharArray()), host)

            assertThat(state.driveBackupDialog).isEqualTo(Dialog.SetPassphrase(isChange = false))
            assertThat(store.stored).isNull()
        }

    @Test
    fun `changing the passphrase replaces it and backs up now`() =
        runTest(UnconfinedTestDispatcher()) {
            store.stored = "old"
            preferences.updateSettings(preferences.settings.value.copy(enabled = true))
            val host = host()

            delegate.onEvent(Event.ChangePassphraseClicked, host)
            delegate.onEvent(Event.PassphraseConfirmed("new".toCharArray(), "new".toCharArray()), host)

            assertThat(store.stored).isEqualTo("new")
            assertThat(scheduler.runNowCalls).isEqualTo(1)
        }

    @Test
    fun `frequency, wifi only and turning off update the settings`() =
        runTest(UnconfinedTestDispatcher()) {
            store.stored = "pw"
            preferences.updateSettings(preferences.settings.value.copy(enabled = true))
            val host = host()

            delegate.onEvent(Event.FrequencySelected(BackupFrequency.WEEKLY), host)
            delegate.onEvent(Event.WifiOnlyToggled(false), host)
            assertThat(preferences.settings.value.frequency).isEqualTo(BackupFrequency.WEEKLY)
            assertThat(preferences.settings.value.unmeteredOnly).isFalse()

            delegate.onEvent(Event.TurnOffClicked, host)
            assertThat(state.driveBackupDialog).isEqualTo(Dialog.ConfirmTurnOff)
            delegate.onEvent(Event.TurnOffConfirmed, host)
            assertThat(preferences.settings.value.enabled).isFalse()
            assertThat(store.stored).isNull()
        }

    @Test
    fun `a running backup shows as running`() =
        runTest(UnconfinedTestDispatcher()) {
            delegate.start(host())
            assertThat(state.driveBackup.running).isFalse()

            scheduler.running.value = true

            assertThat(state.driveBackup.running).isTrue()
        }

    @Test
    fun `back up now runs one, with no message on top of the page's progress`() =
        runTest(UnconfinedTestDispatcher()) {
            preferences.updateSettings(preferences.settings.value.copy(enabled = true))

            delegate.onEvent(Event.BackUpNowClicked, host())

            assertThat(scheduler.runNowCalls).isEqualTo(1)
            assertThat(effects).isEmpty()
        }

    @Test
    fun `turning backup on asks for notification permission, once`() =
        runTest(UnconfinedTestDispatcher()) {
            delegate.start(host())

            preferences.updateSettings(preferences.settings.value.copy(enabled = true))
            preferences.updateSettings(preferences.settings.value.copy(unmeteredOnly = false))

            assertThat(effects).containsExactly(SettingsContract.UiEffect.RequestNotificationPermission)
        }

    @Test
    fun `opening Settings with backup already on asks for nothing`() =
        runTest(UnconfinedTestDispatcher()) {
            preferences.updateSettings(preferences.settings.value.copy(enabled = true))

            delegate.start(host())

            assertThat(effects).isEmpty()
        }

    @Test
    fun `state mirrors the stored settings and only a failure newer than the last success`() =
        runTest(UnconfinedTestDispatcher()) {
            delegate.start(host())
            preferences.updateSettings(preferences.settings.value.copy(enabled = true))
            preferences.recordFailure(DriveBackupFailure.STORAGE_FULL, atMillis = 10)
            assertThat(state.driveBackup.failure).isEqualTo(DriveBackupFailure.STORAGE_FULL)

            preferences.recordSuccess(atMillis = 20)

            assertThat(state.driveBackup.enabled).isTrue()
            assertThat(state.driveBackup.lastSuccessAt).isEqualTo(20)
            assertThat(state.driveBackup.failure).isNull()
        }

    @Test
    fun `a passphrase the Keystore cannot store is reported instead of crashing`() =
        runTest(UnconfinedTestDispatcher()) {
            coEvery { authorization.consentIntent() } returns null
            val failingStore =
                object : BackupPassphraseStore {
                    override fun save(passphrase: CharArray) = throw java.security.ProviderException("no keystore")

                    override fun read(): CharArray? = null

                    override fun clear() = Unit
                }
            val secretTransfer = FakeCloudSecretTransferStore()
            val protectionFlow = MutableStateFlow(TransferProtectionStatus.E2EE_CLOUD_AVAILABLE)
            val failing =
                SettingsDriveBackupDelegate(
                    authorization = authorization,
                    preferences = preferences,
                    enable = EnableDriveBackupUseCase(failingStore, preferences, scheduler, secretTransfer),
                    changePassphrase =
                        ChangeBackupPassphraseUseCase(failingStore, preferences, scheduler, secretTransfer),
                    disable =
                        DisableDriveBackupUseCase(
                            failingStore,
                            preferences,
                            scheduler,
                            secretTransfer,
                            FeatureFlags.of(FeatureFlag.CLOUD_ACCOUNT to true),
                        ),
                    updateSchedule = UpdateDriveBackupScheduleUseCase(preferences, scheduler),
                    backUpNow = RunDriveBackupNowUseCase(preferences, scheduler),
                    restoreFlow = driveRestoreFlow(preferences = preferences, scheduler = scheduler),
                    refreshStatus = refreshStatus(preferences),
                    scheduler = scheduler,
                    setPassphraseTransfer =
                        SetDrivePassphraseTransferUseCase(failingStore, preferences, secretTransfer),
                    observeTransferProtectionStatus = mockk { every { this@mockk.invoke() } returns protectionFlow },
                    refreshTransferProtectionStatus = mockk(relaxed = true),
                    featureFlags = FeatureFlags.of(FeatureFlag.CLOUD_ACCOUNT to true),
                    ioDispatcher = UnconfinedTestDispatcher(testScheduler),
                )
            val host = host()
            failing.onEvent(Event.TurnOnClicked, host)

            failing.onEvent(Event.PassphraseConfirmed("pw".toCharArray(), "pw".toCharArray()), host)

            assertThat(preferences.settings.value.enabled).isFalse()
            assertThat(state.driveBackupDialog).isNull()
            assertThat((effects.last() as SettingsContract.UiEffect.ShowMessage).message)
                .isEqualTo(com.mandrecode.tempo.R.string.drive_backup_passphrase_store_failed)
        }

    @Test
    fun `a full Drive opens Google storage`() =
        runTest(UnconfinedTestDispatcher()) {
            delegate.onEvent(Event.ManageStorageClicked, host())

            assertThat(effects.single()).isEqualTo(SettingsContract.UiEffect.OpenGoogleStorage)
        }

    @Test
    fun `toggling passphrase transfer saves when E2EE available and deletes when turned off`() =
        runTest(UnconfinedTestDispatcher()) {
            val secretTransfer = FakeCloudSecretTransferStore(status = TransferProtectionStatus.E2EE_CLOUD_AVAILABLE)
            val protectionFlow = MutableStateFlow(TransferProtectionStatus.E2EE_CLOUD_AVAILABLE)
            val customDelegate =
                driveBackupDelegate(
                    store = store,
                    preferences = preferences,
                    scheduler = scheduler,
                    secretTransferStore = secretTransfer,
                    protectionFlow = protectionFlow,
                )
            store.stored = "pw"
            preferences.updateSettings(preferences.settings.value.copy(enabled = true))
            val host = host()
            customDelegate.start(host)

            customDelegate.onEvent(Event.PassphraseTransferToggled(true), host)
            assertThat(preferences.settings.value.transferPassphraseInBlockStore).isTrue()
            assertThat(secretTransfer.storedPassphrase).isEqualTo("pw")
            assertThat(state.driveBackup.transferPassphraseInBlockStore).isTrue()

            customDelegate.onEvent(Event.PassphraseTransferToggled(false), host)
            assertThat(preferences.settings.value.transferPassphraseInBlockStore).isFalse()
            assertThat(secretTransfer.storedPassphrase).isNull()
        }

    @Test
    fun `toggling passphrase transfer reports missing lock or missing passphrase`() =
        runTest(UnconfinedTestDispatcher()) {
            val secretTransfer =
                FakeCloudSecretTransferStore(status = TransferProtectionStatus.LOCAL_ONLY_NO_DEVICE_LOCK)
            val customDelegate =
                driveBackupDelegate(
                    store = store,
                    preferences = preferences,
                    scheduler = scheduler,
                    secretTransferStore = secretTransfer,
                )
            val host = host()
            store.stored = "pw"

            customDelegate.onEvent(Event.PassphraseTransferToggled(true), host)
            assertThat((effects.last() as SettingsContract.UiEffect.ShowMessage).message)
                .isEqualTo(com.mandrecode.tempo.R.string.drive_backup_transfer_passphrase_no_lock)

            secretTransfer.status = TransferProtectionStatus.E2EE_CLOUD_AVAILABLE
            store.stored = null
            customDelegate.onEvent(Event.PassphraseTransferToggled(true), host)
            assertThat((effects.last() as SettingsContract.UiEffect.ShowMessage).message)
                .isEqualTo(com.mandrecode.tempo.R.string.drive_backup_transfer_passphrase_missing)

            secretTransfer.status = TransferProtectionStatus.UNAVAILABLE
            store.stored = "pw"
            customDelegate.onEvent(Event.PassphraseTransferToggled(true), host)
            assertThat((effects.last() as SettingsContract.UiEffect.ShowMessage).message)
                .isEqualTo(com.mandrecode.tempo.R.string.drive_backup_transfer_passphrase_failed)
        }

    @Test
    fun `dismissing closes the dialog`() =
        runTest(UnconfinedTestDispatcher()) {
            val host = host()
            delegate.onEvent(Event.TurnOffClicked, host)

            delegate.onEvent(Event.DialogDismissed, host)

            assertThat(state.driveBackupDialog).isNull()
        }
}

/** A delegate on fakes, also used by the ViewModel tests that build Settings whole. */
internal fun driveBackupDelegate(
    authorization: GoogleDriveAuthorization = mockk(relaxed = true),
    store: FakePassphraseStore = FakePassphraseStore(),
    preferences: FakeDrivePreferences = FakeDrivePreferences(),
    scheduler: FakeScheduler = FakeScheduler(),
    secretTransferStore: FakeCloudSecretTransferStore = FakeCloudSecretTransferStore(),
    protectionFlow: MutableStateFlow<TransferProtectionStatus> =
        MutableStateFlow(TransferProtectionStatus.E2EE_CLOUD_AVAILABLE),
    cloudAccountEnabled: Boolean = true,
) = SettingsDriveBackupDelegate(
    authorization = authorization,
    preferences = preferences,
    enable = EnableDriveBackupUseCase(store, preferences, scheduler, secretTransferStore),
    changePassphrase = ChangeBackupPassphraseUseCase(store, preferences, scheduler, secretTransferStore),
    disable =
        DisableDriveBackupUseCase(
            store,
            preferences,
            scheduler,
            secretTransferStore,
            FeatureFlags.of(FeatureFlag.CLOUD_ACCOUNT to cloudAccountEnabled),
        ),
    updateSchedule = UpdateDriveBackupScheduleUseCase(preferences, scheduler),
    backUpNow = RunDriveBackupNowUseCase(preferences, scheduler),
    restoreFlow = driveRestoreFlow(store = store, preferences = preferences, scheduler = scheduler),
    refreshStatus = refreshStatus(preferences),
    scheduler = scheduler,
    setPassphraseTransfer = SetDrivePassphraseTransferUseCase(store, preferences, secretTransferStore),
    observeTransferProtectionStatus =
        mockk<ObserveTransferProtectionStatusUseCase> {
            every { this@mockk.invoke() } returns protectionFlow
        },
    refreshTransferProtectionStatus = mockk<RefreshTransferProtectionStatusUseCase>(relaxed = true),
    featureFlags = FeatureFlags.of(FeatureFlag.CLOUD_ACCOUNT to cloudAccountEnabled),
    ioDispatcher = UnconfinedTestDispatcher(),
)

private fun refreshStatus(preferences: FakeDrivePreferences) =
    RefreshDriveBackupStatusUseCase(preferences, FakeAuthorization(), FakeCloudStore(), SteppingClock())
