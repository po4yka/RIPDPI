package com.poyka.ripdpi.ui.screens.settings.customization

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.poyka.ripdpi.BuildConfig
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.components.cards.SettingsRow
import com.poyka.ripdpi.ui.components.navigation.SettingsCategoryHeader
import com.poyka.ripdpi.ui.components.scaffold.RipDpiSettingsScaffold
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.screen
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.state.RipDpiCardVariant
import com.poyka.ripdpi.ui.theme.style.ripDpiScreenBackground
import com.poyka.ripdpi.updates.AvailableAppUpdate
import com.poyka.ripdpi.updates.DistributionChannel
import com.poyka.ripdpi.updates.UpdateFailureReason
import com.poyka.ripdpi.updates.UpdateUiState
import com.poyka.ripdpi.updates.UpdateUiStatus
import com.poyka.ripdpi.updates.UpdateViewModel

@Composable
fun AboutRoute(
    onBack: () -> Unit,
    onOpenLicenses: () -> Unit,
    modifier: Modifier = Modifier,
    updateViewModel: UpdateViewModel = hiltViewModel(),
) {
    val updateUiState = updateViewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LifecycleResumeEffect(updateViewModel) {
        updateViewModel.onResume()
        onPauseOrDispose { }
    }
    AboutScreen(
        onBack = onBack,
        updateUiState = updateUiState.value,
        onCheckForUpdates = updateViewModel::checkForUpdates,
        onInstallUpdate = updateViewModel::installAvailableUpdate,
        onOpenInstallSettings = { updateViewModel.installPermissionSettings()?.let(context::openInstallSettings) },
        onOpenLicenses = onOpenLicenses,
        modifier = modifier,
    )
}

private fun Context.openInstallSettings(intent: Intent) {
    val opened =
        try {
            startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    if (!opened) Toast.makeText(this, R.string.settings_system_screen_unavailable, Toast.LENGTH_LONG).show()
}

@Composable
internal fun AboutScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    updateUiState: UpdateUiState = previewUpdateUiState(),
    onCheckForUpdates: () -> Unit = {},
    onInstallUpdate: () -> Unit = {},
    onOpenInstallSettings: () -> Unit = {},
    onOpenLicenses: () -> Unit = {},
) {
    RipDpiSettingsScaffold(
        modifier =
            modifier
                .ripDpiTestTag(RipDpiTestTags.screen(Route.About))
                .fillMaxSize()
                .ripDpiScreenBackground(),
        title = stringResource(R.string.about_category),
        navigationIcon = RipDpiIcons.Back,
        onNavigationClick = onBack,
    ) {
        item {
            AboutAppSummaryCard()
        }

        item {
            AboutBuildSection()
        }

        item {
            AboutUpdatesSection(
                updateUiState = updateUiState,
                onCheckForUpdates = onCheckForUpdates,
                onInstallUpdate = onInstallUpdate,
                onOpenInstallSettings = onOpenInstallSettings,
            )
        }

        item {
            AboutProjectSection()
        }

        item {
            AboutLinksSection(onOpenLicenses = onOpenLicenses)
        }
    }
}

@Composable
private fun AboutAppSummaryCard() {
    val colors = RipDpiThemeTokens.colors
    val type = RipDpiThemeTokens.type
    RipDpiCard {
        Image(
            painter = painterResource(R.drawable.ripdpi_wordmark),
            contentDescription = stringResource(R.string.app_name),
            colorFilter = ColorFilter.tint(colors.foreground),
        )
        Text(
            text = stringResource(R.string.splash_subtitle),
            style = type.bodyEmphasis,
            color = colors.foreground,
        )
        Text(
            text = stringResource(R.string.about_description),
            style = type.body,
            color = colors.mutedForeground,
        )
    }
}

@Composable
private fun AboutBuildSection() {
    val layout = RipDpiThemeTokens.layout
    val spacing = RipDpiThemeTokens.spacing
    Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
        SettingsCategoryHeader(title = stringResource(R.string.about_build_section))
        RipDpiCard(
            variant = RipDpiCardVariant.Tonal,
            paddingValues = PaddingValues(horizontal = layout.cardPadding, vertical = 0.dp),
        ) {
            SettingsRow(
                title = stringResource(R.string.version),
                value = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                showDivider = true,
            )
            AboutPackageRow()
        }
    }
}

@Composable
internal fun AboutPackageRow() {
    val components = RipDpiThemeTokens.components
    val colors = RipDpiThemeTokens.colors
    val type = RipDpiThemeTokens.type
    val title = stringResource(R.string.about_package_name)
    val value = BuildConfig.APPLICATION_ID
    val displayValue = value.replace(".", ".\u200B")
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) { contentDescription = "$title, $value" }
                .heightIn(min = components.rows.settingsRowMinHeight)
                .padding(vertical = components.rows.settingsRowVerticalPadding),
        verticalArrangement = Arrangement.spacedBy(components.rows.compactPillVerticalPadding),
    ) {
        Text(text = title, style = type.body, color = colors.foreground)
        Text(
            text = displayValue,
            modifier = Modifier.width(IntrinsicSize.Max),
            style = type.monoValue,
            color = colors.mutedForeground,
            softWrap = true,
        )
    }
}

@Composable
private fun AboutProjectSection() {
    val colors = RipDpiThemeTokens.colors
    val spacing = RipDpiThemeTokens.spacing
    val type = RipDpiThemeTokens.type
    Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
        SettingsCategoryHeader(title = stringResource(R.string.about_project_section))
        RipDpiCard {
            Text(
                text = stringResource(R.string.about_license_title),
                style = type.bodyEmphasis,
                color = colors.foreground,
            )
            Text(
                text = stringResource(R.string.about_license_body),
                style = type.body,
                color = colors.mutedForeground,
            )
        }
    }
}

@Composable
private fun AboutLinksSection(onOpenLicenses: () -> Unit) {
    val spacing = RipDpiThemeTokens.spacing
    val uriHandler = LocalUriHandler.current
    val sourceUrl = stringResource(R.string.ripdpi_source)
    val docsUrl = stringResource(R.string.ripdpi_docs)
    Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
        SettingsCategoryHeader(title = stringResource(R.string.about_links_section))
        RipDpiCard {
            RipDpiButton(
                text = stringResource(R.string.source_code_link),
                onClick = { uriHandler.openUri(sourceUrl) },
                variant = RipDpiButtonVariant.Outline,
                leadingIcon = RipDpiIcons.Share,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .ripDpiTestTag(RipDpiTestTags.AboutSourceCode),
            )
            RipDpiButton(
                text = stringResource(R.string.ripdpi_readme_link),
                onClick = { uriHandler.openUri(docsUrl) },
                variant = RipDpiButtonVariant.Ghost,
                leadingIcon = RipDpiIcons.Info,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .ripDpiTestTag(RipDpiTestTags.AboutReadme),
            )
            RipDpiButton(
                text = stringResource(R.string.open_source_licenses),
                onClick = onOpenLicenses,
                variant = RipDpiButtonVariant.Ghost,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .ripDpiTestTag(RipDpiTestTags.AboutLicenses),
            )
        }
    }
}

@Composable
private fun AboutUpdatesSection(
    updateUiState: UpdateUiState,
    onCheckForUpdates: () -> Unit,
    onInstallUpdate: () -> Unit,
    onOpenInstallSettings: () -> Unit,
) {
    val layout = RipDpiThemeTokens.layout
    val spacing = RipDpiThemeTokens.spacing
    val colors = RipDpiThemeTokens.colors
    val type = RipDpiThemeTokens.type
    val update = updateUiState.availableUpdate

    Column(verticalArrangement = Arrangement.spacedBy(spacing.md)) {
        SettingsCategoryHeader(title = stringResource(R.string.updates_section_title))
        // The first row brings its own top padding; the closing button needs the card's bottom padding.
        RipDpiCard(
            variant = RipDpiCardVariant.Tonal,
            paddingValues =
                PaddingValues(start = layout.cardPadding, end = layout.cardPadding, bottom = layout.cardPadding),
        ) {
            SettingsRow(
                title = stringResource(R.string.update_channel_title),
                subtitle = stringResource(updateUiState.channelBodyRes()),
                value = stringResource(updateUiState.channelLabelRes()),
                showDivider = true,
            )
            Text(
                text = updateUiState.statusText(),
                style = type.body,
                color = colors.mutedForeground,
            )
            update?.let {
                AvailableUpdateDetails(update = it)
            }
            RipDpiButton(
                text = stringResource(R.string.update_check_action),
                onClick = onCheckForUpdates,
                enabled = updateUiState.channelInfo.canCheckInApp && updateUiState.status != UpdateUiStatus.Checking,
                modifier = Modifier.fillMaxWidth(),
                variant = RipDpiButtonVariant.Outline,
            )
            if (update != null && updateUiState.channelInfo.canInstallInApp) {
                val permissionRequired = updateUiState.status == UpdateUiStatus.PermissionRequired
                RipDpiButton(
                    text =
                        stringResource(
                            if (permissionRequired) {
                                R.string.settings_permission_action_open_settings
                            } else {
                                R.string.update_install_action
                            },
                        ),
                    onClick = if (permissionRequired) onOpenInstallSettings else onInstallUpdate,
                    enabled = updateUiState.status != UpdateUiStatus.Downloading,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun AvailableUpdateDetails(update: AvailableAppUpdate) {
    val colors = RipDpiThemeTokens.colors
    val type = RipDpiThemeTokens.type
    Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.xs)) {
        Text(
            text =
                stringResource(
                    R.string.update_available_title_format,
                    update.versionName,
                    update.versionCode,
                ),
            style = type.bodyEmphasis,
            color = colors.foreground,
        )
        update.sizeBytes?.let { sizeBytes ->
            Text(
                text =
                    stringResource(
                        R.string.update_size_format,
                        Formatter.formatShortFileSize(LocalContext.current, sizeBytes),
                    ),
                style = type.caption,
                color = colors.mutedForeground,
            )
        }
        if (update.changelog.isNotBlank()) {
            Text(
                text = stringResource(R.string.update_changelog_title),
                style = type.bodyEmphasis,
                color = colors.foreground,
            )
            Text(
                text = update.changelog,
                style = type.caption,
                color = colors.mutedForeground,
            )
        }
    }
}

@Composable
private fun UpdateUiState.statusText(): String =
    when (val currentStatus = status) {
        UpdateUiStatus.Checking -> stringResource(R.string.update_checking)
        UpdateUiStatus.Downloading -> stringResource(R.string.update_downloading_action)
        UpdateUiStatus.ExternalAuthority -> stringResource(channelBodyRes())
        is UpdateUiStatus.Failed -> failedStatusText(currentStatus.reason)
        UpdateUiStatus.Idle -> stringResource(R.string.update_idle)
        UpdateUiStatus.InstallerStarted -> stringResource(R.string.update_install_started)
        UpdateUiStatus.NoUpdate -> stringResource(R.string.update_no_update)
        UpdateUiStatus.PermissionRequired -> stringResource(R.string.update_permission_required)
    }

@Composable
private fun failedStatusText(reason: UpdateFailureReason): String =
    stringResource(
        R.string.update_error_format,
        stringResource(reason.labelRes()),
    )

private fun UpdateUiState.channelLabelRes(): Int =
    when (channelInfo.channel) {
        DistributionChannel.Play -> R.string.update_channel_play
        DistributionChannel.Fdroid -> R.string.update_channel_fdroid
        DistributionChannel.Github -> R.string.update_channel_github
    }

private fun UpdateUiState.channelBodyRes(): Int =
    when (channelInfo.channel) {
        DistributionChannel.Play -> R.string.update_channel_play_body
        DistributionChannel.Fdroid -> R.string.update_channel_fdroid_body
        DistributionChannel.Github -> R.string.update_channel_github_body
    }

private fun UpdateFailureReason.labelRes(): Int =
    when (this) {
        UpdateFailureReason.ChecksumMismatch -> R.string.update_error_checksum
        UpdateFailureReason.InstallerUnavailable -> R.string.update_error_installer_unavailable
        UpdateFailureReason.InvalidMetadata -> R.string.update_error_invalid_metadata
        UpdateFailureReason.InvalidPackageName -> R.string.update_error_invalid_package_name
        UpdateFailureReason.InvalidRepositoryAsset -> R.string.update_error_invalid_repository_asset
        UpdateFailureReason.InvalidVersionCode -> R.string.update_error_invalid_version
        UpdateFailureReason.Network -> R.string.update_error_network
        UpdateFailureReason.NotAvailable -> R.string.update_error_not_available
        UpdateFailureReason.PackageReadFailed -> R.string.update_error_package_read
        UpdateFailureReason.UnsupportedSdk -> R.string.update_error_unsupported_sdk
        UpdateFailureReason.Unknown -> R.string.update_error_unknown
    }

private fun previewUpdateUiState(): UpdateUiState =
    UpdateUiState(
        channelInfo =
            com.poyka.ripdpi.updates.UpdateChannelInfo(
                channel = DistributionChannel.Github,
                canCheckInApp = true,
                canInstallInApp = true,
            ),
    )

@Preview(showBackground = true)
@Composable
private fun AboutScreenPreview() {
    RipDpiTheme(themePreference = "light") {
        AboutScreen(onBack = {})
    }
}

@Preview(showBackground = true)
@Composable
private fun AboutScreenDarkPreview() {
    RipDpiTheme(themePreference = "dark") {
        AboutScreen(onBack = {})
    }
}
