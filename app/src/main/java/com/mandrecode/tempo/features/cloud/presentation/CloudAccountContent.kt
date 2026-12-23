package com.mandrecode.tempo.features.cloud.presentation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mandrecode.tempo.R
import com.mandrecode.tempo.features.cloud.domain.model.CloudAccount
import com.mandrecode.tempo.features.cloud.domain.model.CloudRestoreState
import com.mandrecode.tempo.features.cloud.domain.model.TransferProtectionStatus
import com.mandrecode.tempo.features.settings.presentation.SettingsGroupScope
import com.mandrecode.tempo.features.settings.presentation.SettingsIcon
import com.mandrecode.tempo.features.settings.presentation.SettingsItem
import com.mandrecode.tempo.features.settings.presentation.SettingsItemPadding
import com.mandrecode.tempo.features.settings.presentation.SettingsRowMinHeight
import com.mandrecode.tempo.features.settings.presentation.SettingsSection

internal const val CLOUD_ACCOUNT_ENTRY_TEST_TAG = "cloud_account_entry"
internal const val CLOUD_ACCOUNT_CREATE_BUTTON_TEST_TAG = "cloud_account_create_button"
internal const val CLOUD_ACCOUNT_SIGN_IN_GOOGLE_BUTTON_TEST_TAG = "cloud_account_sign_in_google_button"
internal const val CLOUD_ACCOUNT_DEVICES_LIST_TEST_TAG = "cloud_account_devices_list"
internal const val CLOUD_ACCOUNT_ID_ROW_TEST_TAG = "cloud_account_id_row"
private const val DISABLED_ROW_ALPHA = 0.38f

/**
 * Row shown inside the unified Accounts & Sync Settings section when `FeatureFlag.CLOUD_ACCOUNT`
 * is enabled (#290).
 */
internal fun SettingsGroupScope.cloudAccountEntry(
    isActive: Boolean,
    onOpenCloudAccount: () -> Unit,
) {
    item {
        SettingsItem(
            icon = R.drawable.ic_cloud,
            title = stringResource(R.string.cloud_account_title),
            subtitle =
                stringResource(
                    if (isActive) R.string.cloud_account_entry_active else R.string.cloud_account_entry_inactive,
                ),
            trailingIcon = R.drawable.ic_chevron_right,
            onClick = onOpenCloudAccount,
            modifier = Modifier.testTag(CLOUD_ACCOUNT_ENTRY_TEST_TAG),
        )
    }
}

/**
 * Pure Compose layout for the Anonymous Cloud Account page (#290).
 *
 * Adaptive layout: single-column scrollable list rendered inside `SettingsPageScaffold`, which
 * applies the app's floating-rail clearance and content-width constraints across compact, medium,
 * and expanded window size classes.
 */
@Composable
fun CloudAccountContent(
    uiState: CloudAccountContract.UiState,
    onEvent: (CloudAccountContract.UiEvent) -> Unit,
    modifier: Modifier = Modifier,
    onOpenDevices: () -> Unit = {},
) {
    val scrollState = rememberScrollState()
    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(uiState.account == null) {
        scrollState.scrollTo(0)
    }
    CloudErrorSnackbarEffect(
        errorMessageRes = uiState.errorMessageRes,
        snackbarHostState = snackbarHostState,
        onDismiss = { onEvent(CloudAccountContract.UiEvent.DismissError) },
    )

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(WindowInsets.navigationBars.asPaddingValues())
                    .padding(horizontal = 16.dp)
                    .padding(top = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            if (uiState.restoreState is CloudRestoreState.RestoredWithoutLocalData) {
                CloudRestoredWithoutLocalDataCard()
            }

            val account = uiState.account
            if (account == null) {
                CloudAccountOptInCard(
                    isBusy = uiState.isBusy,
                    onCreateClick = { onEvent(CloudAccountContract.UiEvent.CreateAccountClicked) },
                    onSignInWithGoogleClick = { onEvent(CloudAccountContract.UiEvent.SignInWithGoogleClicked) },
                )
            } else {
                CloudAccountSignedInSections(
                    account = account,
                    uiState = uiState,
                    onEvent = onEvent,
                    onOpenDevices = onOpenDevices,
                )
            }
        }
        SnackbarHost(
            hostState = snackbarHostState,
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding(),
        )
    }

    CloudAccountDialogs(uiState = uiState, onEvent = onEvent)
}

@Composable
private fun CloudAccountSignedInSections(
    account: CloudAccount,
    uiState: CloudAccountContract.UiState,
    onEvent: (CloudAccountContract.UiEvent) -> Unit,
    onOpenDevices: () -> Unit,
) {
    CloudAccountDetailsSection(
        account = account,
        deviceCount = uiState.devices.size,
        isLoadingDevices = uiState.isLoading,
        transferProtectionStatus = uiState.transferProtectionStatus,
        onOpenDevices = onOpenDevices,
    )
    CloudAccountLinkingSection(
        isGoogleLinked = uiState.isGoogleLinked,
        localDisplayLabel = uiState.localDisplayLabel,
        isBusy = uiState.isBusy,
        onLinkGoogleClick = { onEvent(CloudAccountContract.UiEvent.LinkGoogleClicked) },
    )
    CloudAccountDataSection(
        isBusy = uiState.isBusy,
        isExportingData = uiState.isExportingData,
        isDeletingAccount = uiState.isDeletingAccount,
        onExportClick = { onEvent(CloudAccountContract.UiEvent.ExportCloudDataClicked) },
        onDeleteClick = { onEvent(CloudAccountContract.UiEvent.DeleteAccountClicked) },
    )
}

@Composable
private fun CloudAccountOptInCard(
    isBusy: Boolean,
    onCreateClick: () -> Unit,
    onSignInWithGoogleClick: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Text(
            text = stringResource(R.string.cloud_account_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        SettingsSection(title = stringResource(R.string.cloud_account_get_started_section)) {
            item {
                CreateAccountActionRow(
                    isBusy = isBusy,
                    onClick = onCreateClick,
                )
            }
            item {
                SettingsItem(
                    icon = R.drawable.ic_sync,
                    title = stringResource(R.string.cloud_account_sign_in_google_action),
                    subtitle = stringResource(R.string.cloud_account_sign_in_google_hint),
                    trailingIcon = R.drawable.ic_chevron_right,
                    onClick = onSignInWithGoogleClick,
                    enabled = !isBusy,
                    modifier = Modifier.testTag(CLOUD_ACCOUNT_SIGN_IN_GOOGLE_BUTTON_TEST_TAG),
                )
            }
        }
    }
}

@Composable
private fun CreateAccountActionRow(
    isBusy: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .heightIn(min = SettingsRowMinHeight)
                .clickable(enabled = !isBusy, onClick = onClick)
                .alpha(if (isBusy) DISABLED_ROW_ALPHA else 1f)
                .padding(SettingsItemPadding)
                .testTag(CLOUD_ACCOUNT_CREATE_BUTTON_TEST_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsIcon(icon = R.drawable.ic_cloud)
        Spacer(modifier = Modifier.width(16.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text =
                    stringResource(
                        if (isBusy) R.string.cloud_account_creating else R.string.cloud_account_create_action,
                    ),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.cloud_account_create_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        if (isBusy) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
            )
        } else {
            Icon(
                painter = painterResource(id = R.drawable.ic_chevron_right),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun CloudAccountDetailsSection(
    account: CloudAccount,
    deviceCount: Int,
    isLoadingDevices: Boolean,
    transferProtectionStatus: TransferProtectionStatus,
    onOpenDevices: () -> Unit,
) {
    val context = LocalContext.current
    val accountIdLabel = stringResource(R.string.cloud_account_id_label)
    val accountCopiedMessage = stringResource(R.string.cloud_account_id_copied)
    val devicesSubtitle =
        when {
            deviceCount == 0 && isLoadingDevices -> stringResource(R.string.cloud_account_devices_loading)
            deviceCount == 0 -> stringResource(R.string.cloud_account_no_devices)
            else -> pluralStringResource(R.plurals.cloud_account_devices_count, deviceCount, deviceCount)
        }

    SettingsSection(title = stringResource(R.string.cloud_account_details_section)) {
        item {
            CopyableIdRow(
                iconRes = R.drawable.ic_cloud,
                label = accountIdLabel,
                displayValue = account.accountId.shortenedId(),
                onClick = {
                    copyTextToClipboard(
                        context = context,
                        label = accountIdLabel,
                        value = account.accountId,
                        copiedToastMessage = accountCopiedMessage,
                    )
                },
                modifier = Modifier.testTag(CLOUD_ACCOUNT_ID_ROW_TEST_TAG),
            )
        }
        item {
            SettingsItem(
                icon = R.drawable.ic_smartphone,
                title = stringResource(R.string.cloud_account_devices_title),
                subtitle = devicesSubtitle,
                trailingIcon = R.drawable.ic_chevron_right,
                onClick = onOpenDevices,
                modifier = Modifier.testTag(CLOUD_ACCOUNT_DEVICES_LIST_TEST_TAG),
            )
        }
        item {
            CloudTransferProtectionRow(status = transferProtectionStatus)
        }
    }
}

@Composable
private fun CopyableIdRow(
    iconRes: Int,
    label: String,
    displayValue: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = SettingsRowMinHeight)
                .clickable(onClick = onClick)
                .padding(SettingsItemPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsIcon(icon = iconRes)
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = displayValue,
            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
