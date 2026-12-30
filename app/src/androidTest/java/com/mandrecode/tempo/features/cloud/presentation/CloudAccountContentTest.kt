package com.mandrecode.tempo.features.cloud.presentation

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.mandrecode.tempo.R
import com.mandrecode.tempo.core.ui.theme.TempoTheme
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudDevice
import com.mandrecode.tempo.features.cloud.domain.model.IdentityProvider
import com.mandrecode.tempo.features.sync.domain.model.SyncFailureInfo
import com.mandrecode.tempo.features.sync.domain.model.SyncFailureKind
import com.mandrecode.tempo.features.sync.domain.model.SyncStatus
import com.mandrecode.tempo.features.sync.domain.model.SyncStatusSnapshot
import kotlinx.collections.immutable.persistentListOf
import org.junit.Rule
import org.junit.Test
import kotlin.time.Instant

class CloudAccountContentTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val sampleAccount = CloudAccount(accountId = "11111111-2222", deviceId = "dev-current")
    private val sampleTime = Instant.parse("2026-12-22T20:00:00Z")

    private fun localizedString(
        id: Int,
        vararg args: Any,
    ): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

    private fun localizedPlural(
        id: Int,
        count: Int,
        vararg args: Any,
    ): String =
        InstrumentationRegistry
            .getInstrumentation()
            .targetContext.resources
            .getQuantityString(id, count, *args)

    @Test
    fun givenNoAccount_whenCreateClicked_thenEmitsCreateEvent() {
        var createClicked = false

        composeTestRule.setContent {
            TempoTheme {
                CloudAccountContent(
                    uiState = CloudAccountContract.UiState(),
                    onEvent = { event ->
                        if (event == CloudAccountContract.UiEvent.CreateAccountClicked) {
                            createClicked = true
                        }
                    },
                )
            }
        }

        composeTestRule.onNodeWithTag(CLOUD_ACCOUNT_CREATE_BUTTON_TEST_TAG).assertIsDisplayed().performClick()
        assertThat(createClicked).isTrue()
    }

    @Test
    fun givenPreActivationDialog_whenDisplayed_thenShowsDisclosuresAndActions() {
        val events = mutableListOf<CloudAccountContract.UiEvent>()

        composeTestRule.setContent {
            TempoTheme {
                CloudAccountContent(
                    uiState =
                        CloudAccountContract.UiState(
                            pendingActivationAction = PendingActivationAction.CREATE_ANONYMOUS,
                        ),
                    onEvent = events::add,
                )
            }
        }

        composeTestRule.onNodeWithTag(CLOUD_PRE_ACTIVATION_DIALOG_TEST_TAG).assertIsDisplayed()
        composeTestRule.onNodeWithText(localizedString(R.string.cloud_pre_activation_bullet_shared)).assertIsDisplayed()
        composeTestRule.onNodeWithText(localizedString(R.string.cloud_pre_activation_bullet_local)).assertIsDisplayed()
        composeTestRule
            .onNodeWithText(localizedString(R.string.cloud_pre_activation_bullet_encryption))
            .assertIsDisplayed()
        composeTestRule.onNodeWithTag(CLOUD_PRE_ACTIVATION_PRIVACY_BUTTON_TEST_TAG).performClick()
        composeTestRule.onNodeWithTag(CLOUD_PRE_ACTIVATION_CONFIRM_BUTTON_TEST_TAG).performClick()
        assertThat(events)
            .containsExactly(
                CloudAccountContract.UiEvent.PrivacyPolicyClicked,
                CloudAccountContract.UiEvent.ActivationConfirmed,
            ).inOrder()
    }

    @Test
    fun givenSignedInAccount_whenClickingDevicesEntry_thenInvokesOnOpenDevices() {
        var openedDevices = false

        composeTestRule.setContent {
            TempoTheme {
                CloudAccountContent(
                    uiState =
                        CloudAccountContract.UiState(
                            account = sampleAccount,
                            devices =
                                persistentListOf(
                                    CloudDevice(
                                        id = "dev-current",
                                        createdAt = sampleTime,
                                        lastSeenAt = sampleTime,
                                        isCurrent = true,
                                    ),
                                ),
                        ),
                    onEvent = {},
                    onOpenDevices = { openedDevices = true },
                )
            }
        }

        composeTestRule.onNodeWithTag(CLOUD_ACCOUNT_ID_ROW_TEST_TAG).performScrollTo().assertIsDisplayed()
        composeTestRule
            .onNodeWithTag(CLOUD_ACCOUNT_DEVICES_LIST_TEST_TAG)
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertThat(openedDevices).isTrue()
    }

    @Test
    fun givenSyncFailure_whenDisplayed_thenShowsActionableMessagePendingCountLastSuccessAndAllowsRetry() {
        var syncClicked = false

        composeTestRule.setContent {
            TempoTheme {
                CloudAccountContent(
                    uiState =
                        CloudAccountContract.UiState(
                            account = sampleAccount,
                            syncStatus =
                                SyncStatusSnapshot(
                                    status = SyncStatus.FAILED,
                                    lastSuccessfulSyncAt = sampleTime,
                                    pendingChangeCount = 3,
                                    consecutiveFailures = 2,
                                    lastFailure = SyncFailureInfo(SyncFailureKind.NETWORK),
                                ),
                        ),
                    onEvent = { event ->
                        if (event == CloudAccountContract.UiEvent.SyncNowClicked) syncClicked = true
                    },
                )
            }
        }

        composeTestRule.onNodeWithTag(CLOUD_SYNC_STATUS_SECTION_TEST_TAG).assertIsDisplayed()
        composeTestRule.onNodeWithText(localizedString(R.string.cloud_sync_status_failed)).assertIsDisplayed()
        composeTestRule.onNodeWithTag(CLOUD_SYNC_FAILURE_MESSAGE_TEST_TAG).assertIsDisplayed()
        composeTestRule.onNodeWithText(localizedString(R.string.cloud_sync_error_network)).assertIsDisplayed()
        composeTestRule
            .onNodeWithText(localizedPlural(R.plurals.cloud_sync_pending_changes, 3, 3))
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText(localizedString(R.string.cloud_sync_last_synced, ""), substring = true)
            .assertIsDisplayed()
        composeTestRule.onNodeWithTag(CLOUD_SYNC_NOW_BUTTON_TEST_TAG).performClick()
        assertThat(syncClicked).isTrue()
    }

    @Test
    fun givenSyncingOrUnconfiguredServer_whenDisplayed_thenDisablesSyncNow() {
        composeTestRule.setContent {
            TempoTheme {
                CloudAccountContent(
                    uiState =
                        CloudAccountContract.UiState(
                            account = sampleAccount,
                            syncStatus = SyncStatusSnapshot(status = SyncStatus.SYNCING),
                        ),
                    onEvent = {},
                )
            }
        }

        composeTestRule.onNodeWithTag(CLOUD_SYNC_NOW_BUTTON_TEST_TAG).assertIsNotEnabled()
    }

    @Test
    fun givenUnconfiguredServer_whenDisplayed_thenShowsNoticeAndDisablesSyncNow() {
        composeTestRule.setContent {
            TempoTheme {
                CloudAccountContent(
                    uiState =
                        CloudAccountContract.UiState(
                            account = sampleAccount,
                            isServerConfigured = false,
                        ),
                    onEvent = {},
                )
            }
        }

        composeTestRule.onNodeWithText(localizedString(R.string.cloud_sync_status_unavailable)).assertIsDisplayed()
        composeTestRule.onNodeWithText(localizedString(R.string.cloud_sync_status_idle)).assertDoesNotExist()
        composeTestRule.onNodeWithText(localizedString(R.string.cloud_sync_server_not_configured)).assertIsDisplayed()
        composeTestRule.onNodeWithTag(CLOUD_SYNC_NOW_BUTTON_TEST_TAG).assertIsNotEnabled()
    }

    @Test
    fun givenAnonymousAccount_whenDisplayed_thenShowsAnonymousAccountType() {
        composeTestRule.setContent {
            TempoTheme {
                CloudAccountContent(
                    uiState = CloudAccountContract.UiState(account = sampleAccount),
                    onEvent = {},
                )
            }
        }

        composeTestRule.onNodeWithTag(CLOUD_ACCOUNT_TYPE_ROW_TEST_TAG).performScrollTo().assertIsDisplayed()
        composeTestRule
            .onNode(
                hasText(localizedString(R.string.cloud_account_type_anonymous)) and
                    hasAnyAncestor(hasTestTag(CLOUD_ACCOUNT_TYPE_ROW_TEST_TAG)),
            ).assertIsDisplayed()
        composeTestRule
            .onNode(
                hasText(localizedString(R.string.cloud_account_type_anonymous_description)) and
                    hasAnyAncestor(hasTestTag(CLOUD_ACCOUNT_TYPE_ROW_TEST_TAG)),
            ).assertIsDisplayed()
    }

    @Test
    fun givenAnonymousAndLinkedAccounts_whenDisplayed_thenShowsAccountType() {
        composeTestRule.setContent {
            TempoTheme {
                CloudAccountContent(
                    uiState =
                        CloudAccountContract.UiState(
                            account = sampleAccount.copy(localDisplayLabel = "Sergio"),
                            linkedProviders = persistentListOf(IdentityProvider.GOOGLE),
                        ),
                    onEvent = {},
                )
            }
        }

        composeTestRule.onNodeWithTag(CLOUD_ACCOUNT_TYPE_ROW_TEST_TAG).performScrollTo().assertIsDisplayed()
        composeTestRule
            .onNode(
                hasText(localizedString(R.string.cloud_account_type_linked_google)) and
                    hasAnyAncestor(hasTestTag(CLOUD_ACCOUNT_TYPE_ROW_TEST_TAG)),
            ).assertIsDisplayed()
        composeTestRule
            .onNode(
                hasText(localizedString(R.string.cloud_account_linked_google_local_label, "Sergio")) and
                    hasAnyAncestor(hasTestTag(CLOUD_ACCOUNT_TYPE_ROW_TEST_TAG)),
            ).assertIsDisplayed()
    }

    @Test
    fun givenAnonymousSignOutDialog_whenDisplayed_thenShowsLocalDataDisclosuresAndAnonymousWarning() {
        var confirmed = false

        composeTestRule.setContent {
            TempoTheme {
                CloudAccountContent(
                    uiState =
                        CloudAccountContract.UiState(
                            account = sampleAccount,
                            showSignOutConfirmDialog = true,
                        ),
                    onEvent = { event ->
                        if (event == CloudAccountContract.UiEvent.SignOutConfirmed) confirmed = true
                    },
                )
            }
        }

        composeTestRule.onNodeWithTag(CLOUD_SIGN_OUT_DIALOG_TEST_TAG).assertIsDisplayed()
        composeTestRule
            .onNodeWithText(localizedString(R.string.cloud_account_sign_out_disclosure_local))
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText(localizedString(R.string.cloud_account_sign_out_disclosure_sync_stops))
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText(localizedString(R.string.cloud_account_sign_out_disclosure_server_kept))
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText(localizedString(R.string.cloud_account_sign_out_disclosure_anonymous_warning))
            .assertIsDisplayed()
        composeTestRule.onNodeWithTag(CLOUD_SIGN_OUT_CONFIRM_BUTTON_TEST_TAG).performClick()
        assertThat(confirmed).isTrue()
    }

    @Test
    fun givenLinkedSignOutDialog_whenDisplayed_thenOmitsAnonymousWarning() {
        composeTestRule.setContent {
            TempoTheme {
                CloudAccountContent(
                    uiState =
                        CloudAccountContract.UiState(
                            account = sampleAccount,
                            linkedProviders = persistentListOf(IdentityProvider.GOOGLE),
                            showSignOutConfirmDialog = true,
                        ),
                    onEvent = {},
                )
            }
        }

        composeTestRule
            .onNodeWithText(localizedString(R.string.cloud_account_sign_out_disclosure_local))
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText(localizedString(R.string.cloud_account_sign_out_disclosure_anonymous_warning))
            .assertDoesNotExist()
    }

    @Test
    fun givenConnectedDevices_whenRevokingOtherDevice_thenEmitsRevokeEvent() {
        var revokedId: String? = null
        val otherId = "99999999-8888-7777-6666-555555555555"

        composeTestRule.setContent {
            TempoTheme {
                CloudDevicesContent(
                    uiState =
                        CloudAccountContract.UiState(
                            account = sampleAccount,
                            devices =
                                persistentListOf(
                                    CloudDevice(
                                        id = "dev-current",
                                        createdAt = sampleTime,
                                        lastSeenAt = sampleTime,
                                        isCurrent = true,
                                    ),
                                    CloudDevice(
                                        id = otherId,
                                        createdAt = sampleTime,
                                        lastSeenAt = sampleTime,
                                        isCurrent = false,
                                    ),
                                ),
                        ),
                    onEvent = { event ->
                        if (event is CloudAccountContract.UiEvent.RevokeDeviceClicked) {
                            revokedId = event.deviceId
                        }
                    },
                )
            }
        }

        composeTestRule
            .onNodeWithText(localizedString(R.string.cloud_account_device_current))
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithContentDescription(localizedString(R.string.cloud_account_device_revoke_description, "99999999"))
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertThat(revokedId).isEqualTo(otherId)
    }

    @Test
    fun givenNoConnectedDevices_whenNotLoading_thenShowsTempoEmptyStateWithoutSectionHeader() {
        composeTestRule.setContent {
            TempoTheme {
                CloudDevicesContent(
                    uiState = CloudAccountContract.UiState(account = sampleAccount),
                    onEvent = {},
                )
            }
        }

        composeTestRule
            .onNodeWithText(localizedString(R.string.cloud_account_no_devices))
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText(localizedString(R.string.cloud_account_no_devices_subtitle))
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText(localizedString(R.string.cloud_account_devices_section))
            .assertDoesNotExist()
    }

    @Test
    fun givenCachedDevicesAndOfflineRefresh_whenDisplayed_thenShowsOfflineBannerAndCachedDevices() {
        composeTestRule.setContent {
            TempoTheme {
                CloudDevicesContent(
                    uiState =
                        CloudAccountContract.UiState(
                            account = sampleAccount,
                            devices =
                                persistentListOf(
                                    CloudDevice(
                                        id = "dev-current",
                                        createdAt = sampleTime,
                                        lastSeenAt = sampleTime,
                                        isCurrent = true,
                                    ),
                                ),
                            devicesUpdatedAt = sampleTime,
                            isDevicesRefreshOffline = true,
                        ),
                    onEvent = {},
                )
            }
        }

        composeTestRule
            .onNodeWithTag(CLOUD_DEVICES_OFFLINE_CARD_TEST_TAG)
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText(localizedString(R.string.cloud_account_devices_offline_title))
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText(localizedString(R.string.cloud_account_device_current))
            .assertIsDisplayed()
    }

    @Test
    fun givenDeleteConfirmDialog_whenDisplayed_thenShowsAllRequiredDisclosuresAndEmitsConfirm() {
        var confirmed = false

        composeTestRule.setContent {
            TempoTheme {
                CloudAccountContent(
                    uiState =
                        CloudAccountContract.UiState(
                            account = sampleAccount,
                            showDeleteConfirmDialog = true,
                        ),
                    onEvent = { event ->
                        if (event == CloudAccountContract.UiEvent.DeleteAccountConfirmed) {
                            confirmed = true
                        }
                    },
                )
            }
        }

        composeTestRule.onNodeWithTag(CLOUD_ACCOUNT_DELETE_DIALOG_TEST_TAG).assertIsDisplayed()
        composeTestRule.onNodeWithText(localizedString(R.string.cloud_account_delete_disclosure_local)).assertIsDisplayed()
        composeTestRule
            .onNodeWithText(localizedString(R.string.cloud_account_delete_disclosure_sole_lists))
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText(localizedString(R.string.cloud_account_delete_disclosure_shared_lists))
            .assertIsDisplayed()
        composeTestRule
            .onNodeWithText(localizedString(R.string.cloud_account_delete_disclosure_contributed_tasks))
            .assertIsDisplayed()
        composeTestRule.onNodeWithTag(CLOUD_ACCOUNT_DELETE_CONFIRM_BUTTON_TEST_TAG).performClick()
        assertThat(confirmed).isTrue()
    }
}
