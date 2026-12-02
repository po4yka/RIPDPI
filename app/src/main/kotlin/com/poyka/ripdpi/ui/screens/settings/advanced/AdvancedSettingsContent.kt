package com.poyka.ripdpi.ui.screens.settings.advanced

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.HostPackPreset
import com.poyka.ripdpi.ui.components.feedback.WarningBanner
import com.poyka.ripdpi.ui.components.scaffold.RipDpiSettingsScaffold
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.feature.settings.hosts.HostPackCatalogUiState
import com.poyka.ripdpi.ui.feature.settings.hosts.StrategyPackCatalogUiState
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.navigation.screen
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.AdvancedNotice
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.AdvancedSettingsActions
import com.poyka.ripdpi.ui.screens.settings.providers.WarpEnrollmentUiState
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.testing.ripDpiTestTag
import com.poyka.ripdpi.ui.theme.RipDpiIcons
import com.poyka.ripdpi.ui.theme.state.WarningBannerTone
import com.poyka.ripdpi.ui.theme.style.ripDpiScreenBackground

@Composable
internal fun AdvancedSettingsContent(
    uiState: SettingsUiState,
    warpEnrollment: WarpEnrollmentUiState,
    hostPackCatalog: HostPackCatalogUiState,
    strategyPackCatalog: StrategyPackCatalogUiState,
    notice: AdvancedNotice?,
    savedChanges: (@Composable () -> Unit)?,
    actions: AdvancedSettingsActions,
    contentState: AdvancedSettingsContentState,
    pendingHostPack: HostPackPreset?,
    onPresetSelected: (HostPackPreset) -> Unit,
    modifier: Modifier = Modifier,
) {
    RipDpiSettingsScaffold(
        modifier =
            modifier
                .ripDpiTestTag(RipDpiTestTags.screen(Route.AdvancedSettings))
                .fillMaxSize()
                .ripDpiScreenBackground(),
        title = stringResource(R.string.title_advanced_settings),
        navigationIcon = RipDpiIcons.Back,
        onNavigationClick = actions.onBack,
    ) {
        advancedSettingsBannerItems(uiState, notice, savedChanges)
        advancedSettingsPrimarySections(uiState, actions, contentState)
        advancedSettingsSecondarySections(
            uiState = uiState,
            warpEnrollment = warpEnrollment,
            hostPackCatalog = hostPackCatalog,
            strategyPackCatalog = strategyPackCatalog,
            actions = actions,
            contentState = contentState,
            pendingHostPack = pendingHostPack,
            onPresetSelected = onPresetSelected,
        )
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.advancedSettingsBannerItems(
    uiState: SettingsUiState,
    notice: AdvancedNotice?,
    savedChanges: (@Composable () -> Unit)?,
) {
    savedChanges?.let { content ->
        item(key = "advanced_settings_saved_changes") { content() }
    }
    if (uiState.enableCmdSettings) {
        item(key = "advanced_settings_warning") {
            WarningBanner(
                title = stringResource(R.string.config_cli_banner_title),
                message = stringResource(R.string.config_cli_banner_body),
                tone = WarningBannerTone.Restricted,
                testTag = RipDpiTestTags.AdvancedCommandLineWarning,
            )
        }
    }
    notice?.let {
        item(key = "advanced_settings_notice") {
            AdvancedSettingsNoticeBanner(it)
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.advancedSettingsSecondarySections(
    uiState: SettingsUiState,
    warpEnrollment: WarpEnrollmentUiState,
    hostPackCatalog: HostPackCatalogUiState,
    strategyPackCatalog: StrategyPackCatalogUiState,
    actions: AdvancedSettingsActions,
    contentState: AdvancedSettingsContentState,
    pendingHostPack: HostPackPreset?,
    onPresetSelected: (HostPackPreset) -> Unit,
) {
    advancedSettingsProtectionSections(uiState, actions, contentState)
    advancedSettingsProtocolSections(
        uiState = uiState,
        warpEnrollment = warpEnrollment,
        hostPackCatalog = hostPackCatalog,
        strategyPackCatalog = strategyPackCatalog,
        actions = actions,
        contentState = contentState,
        pendingHostPack = pendingHostPack,
        onPresetSelected = onPresetSelected,
    )
}

@Composable
internal fun AdvancedSettingsNoticeBanner(notice: AdvancedNotice) {
    WarningBanner(
        title = stringResource(notice.title),
        message = notice.messageOverride ?: stringResource(notice.message),
        tone = notice.tone,
        testTag = RipDpiTestTags.AdvancedNoticeBanner,
    )
}
