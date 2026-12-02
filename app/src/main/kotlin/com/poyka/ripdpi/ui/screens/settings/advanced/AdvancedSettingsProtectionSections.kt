package com.poyka.ripdpi.ui.screens.settings.advanced

import androidx.compose.foundation.lazy.LazyListScope
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.screens.settings.advanced.routing.hostAutolearnSection
import com.poyka.ripdpi.ui.screens.settings.advanced.routing.routingProtectionSection
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.AdvancedSettingsActions
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.adaptiveFallbackSection
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.networkStrategyMemorySection
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.wsTunnelSection

internal fun LazyListScope.advancedSettingsProtectionSections(
    uiState: SettingsUiState,
    actions: AdvancedSettingsActions,
    contentState: AdvancedSettingsContentState,
) {
    hostAutolearnSection(
        uiState = uiState,
        visualEditorEnabled = contentState.visualEditorEnabled,
        onToggleChanged = actions.onToggleChanged,
        onTextConfirmed = actions.onTextConfirmed,
        onForgetLearnedHosts = actions.onForgetLearnedHosts,
    )
    networkStrategyMemorySection(
        uiState = uiState,
        visualEditorEnabled = contentState.visualEditorEnabled,
        onToggleChanged = actions.onToggleChanged,
        onClearRememberedNetworks = actions.onClearRememberedNetworks,
        onOpenRememberedNetworks = actions.onOpenRememberedNetworks,
    )
    wsTunnelSection(
        uiState = uiState,
        visualEditorEnabled = contentState.visualEditorEnabled,
        onWsTunnelModeChanged = actions.onWsTunnelModeChanged,
        onToggleChanged = actions.onToggleChanged,
        onSaveWorkerTransport = actions.onSaveWsTunnelWorkerTransport,
        onClearWorkerTransport = actions.onClearWsTunnelWorkerTransport,
    )
    adaptiveFallbackSection(
        uiState = uiState,
        visualEditorEnabled = contentState.visualEditorEnabled,
        onToggleChanged = actions.onToggleChanged,
        onTextConfirmed = actions.onTextConfirmed,
    )
    routingProtectionSection(
        uiState = uiState,
        visualEditorEnabled = contentState.visualEditorEnabled,
        onRoutingPolicyModeSelected = actions.onRoutingPolicyModeSelected,
        onDhtMitigationModeSelected = actions.onDhtMitigationModeSelected,
        onAntiCorrelationEnabledChanged = actions.onAntiCorrelationEnabledChanged,
        onAppRoutingPresetEnabledChanged = actions.onAppRoutingPresetEnabledChanged,
    )
}
