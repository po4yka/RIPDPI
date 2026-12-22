package com.poyka.ripdpi.ui.screens.settings.advanced

import androidx.compose.foundation.lazy.LazyListScope
import com.poyka.ripdpi.data.HostPackPreset
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.feature.settings.hosts.HostPackCatalogUiState
import com.poyka.ripdpi.ui.feature.settings.hosts.StrategyPackCatalogUiState
import com.poyka.ripdpi.ui.screens.settings.advanced.routing.hostsSection
import com.poyka.ripdpi.ui.screens.settings.advanced.routing.warpSection
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.AdvancedSettingsActions
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.ProfileAddressLookupButton
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.detectionResistanceSection
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.httpParserSection
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.httpsSection
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.quicSection
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.strategyPackSection
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.udpSection
import com.poyka.ripdpi.ui.screens.settings.providers.WarpEnrollmentUiState

internal fun LazyListScope.advancedSettingsProtocolSections(
    uiState: SettingsUiState,
    warpEnrollment: WarpEnrollmentUiState,
    hostPackCatalog: HostPackCatalogUiState,
    strategyPackCatalog: StrategyPackCatalogUiState,
    actions: AdvancedSettingsActions,
    contentState: AdvancedSettingsContentState,
    pendingHostPack: HostPackPreset?,
    onPresetSelected: (HostPackPreset) -> Unit,
) {
    httpParserSection(
        uiState = uiState,
        visualEditorEnabled = contentState.visualEditorEnabled,
        onToggleChanged = actions.onToggleChanged,
        onResetHttpParserEvasions = actions.onResetHttpParserEvasions,
    )
    httpsSection(
        uiState = uiState,
        visualEditorEnabled = contentState.visualEditorEnabled,
        onTextConfirmed = actions.onTextConfirmed,
        onOptionSelected = actions.onOptionSelected,
    )
    udpSection()
    quicSection(
        uiState = uiState,
        visualEditorEnabled = contentState.visualEditorEnabled,
        showQuicFakeSection = contentState.showQuicFakeSection,
        quicModeOptions = contentState.quicModeOptions,
        onToggleChanged = actions.onToggleChanged,
        onOptionSelected = actions.onOptionSelected,
        onTextConfirmed = actions.onTextConfirmed,
    )
    detectionResistanceSection(
        uiState = uiState,
        visualEditorEnabled = contentState.visualEditorEnabled,
        tlsFingerprintOptions = contentState.tlsFingerprintOptions,
        entropyModeOptions = contentState.entropyModeOptions,
        onToggleChanged = actions.onToggleChanged,
        onOptionSelected = actions.onOptionSelected,
        onTextConfirmed = actions.onTextConfirmed,
    )
    warpSection(
        uiState = uiState,
        enrollmentState = warpEnrollment,
        onRegisterProfile = actions.onRegisterWarpProfile,
        onImportProfile = actions.onImportWarpProfile,
        onCancelSetup = actions.onCancelWarpSetup,
        visualEditorEnabled = contentState.visualEditorEnabled,
        routeModeOptions = contentState.warpRouteModeOptions,
        endpointSelectionOptions = contentState.warpEndpointSelectionOptions,
        amneziaPresetOptions = contentState.warpAmneziaPresetOptions,
        onToggleChanged = actions.onToggleChanged,
        onOptionSelected = actions.onOptionSelected,
        onTextConfirmed = actions.onTextConfirmed,
    )
    hostsSection(
        uiState = uiState,
        hostPackCatalog = hostPackCatalog,
        visualEditorEnabled = contentState.visualEditorEnabled,
        hostPackApplyControlsEnabled = contentState.hostPackApplyControlsEnabled,
        hostsOptions = contentState.hostsOptions,
        pendingHostPack = pendingHostPack,
        onPresetSelected = onPresetSelected,
        onRefreshHostPackCatalog = actions.onRefreshHostPackCatalog,
        onOptionSelected = actions.onOptionSelected,
        onTextConfirmed = actions.onTextConfirmed,
    )
    item(key = "advanced_profile_address_lookup") {
        ProfileAddressLookupButton(uiState = uiState, onLookup = actions.onLookupAddress)
    }
    strategyPackSection(
        settings = uiState.strategyPacks,
        strategyPackCatalog = strategyPackCatalog,
        onOptionSelected = actions.onOptionSelected,
        onRefreshStrategyPackCatalog = actions.onRefreshStrategyPackCatalog,
    )
}
