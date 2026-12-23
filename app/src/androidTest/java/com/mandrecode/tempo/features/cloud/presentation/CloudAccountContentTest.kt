package com.mandrecode.tempo.features.cloud.presentation

import androidx.compose.ui.test.assertIsDisplayed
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
import kotlinx.collections.immutable.persistentListOf
import org.junit.Rule
import org.junit.Test
import kotlin.time.Instant

class CloudAccountContentTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private fun localizedString(
        id: Int,
        vararg args: Any,
    ): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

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
    fun givenSignedInAccount_whenClickingDevicesEntry_thenInvokesOnOpenDevices() {
        val now = Instant.parse("2026-12-22T20:00:00Z")
        var openedDevices = false

        composeTestRule.setContent {
            TempoTheme {
                CloudAccountContent(
                    uiState =
                        CloudAccountContract.UiState(
                            account = CloudAccount(accountId = "11111111-2222", deviceId = "dev-current"),
                            devices =
                                persistentListOf(
                                    CloudDevice(id = "dev-current", createdAt = now, lastSeenAt = now, isCurrent = true),
                                ),
                        ),
                    onEvent = {},
                    onOpenDevices = { openedDevices = true },
                )
            }
        }

        composeTestRule.onNodeWithTag(CLOUD_ACCOUNT_ID_ROW_TEST_TAG).assertIsDisplayed()
        composeTestRule
            .onNodeWithTag(CLOUD_ACCOUNT_DEVICES_LIST_TEST_TAG)
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertThat(openedDevices).isTrue()
    }

    @Test
    fun givenConnectedDevices_whenRevokingOtherDevice_thenEmitsRevokeEvent() {
        val now = Instant.parse("2026-12-22T20:00:00Z")
        var revokedId: String? = null
        val otherId = "99999999-8888-7777-6666-555555555555"

        composeTestRule.setContent {
            TempoTheme {
                CloudDevicesContent(
                    uiState =
                        CloudAccountContract.UiState(
                            account = CloudAccount(accountId = "11111111-2222", deviceId = "dev-current"),
                            devices =
                                persistentListOf(
                                    CloudDevice(id = "dev-current", createdAt = now, lastSeenAt = now, isCurrent = true),
                                    CloudDevice(id = otherId, createdAt = now, lastSeenAt = now, isCurrent = false),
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
    fun givenDeleteConfirmDialog_whenDisplayed_thenShowsAllRequiredDisclosuresAndEmitsConfirm() {
        var confirmed = false

        composeTestRule.setContent {
            TempoTheme {
                CloudAccountContent(
                    uiState =
                        CloudAccountContract.UiState(
                            account = CloudAccount(accountId = "11111111-2222", deviceId = "dev-current"),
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
