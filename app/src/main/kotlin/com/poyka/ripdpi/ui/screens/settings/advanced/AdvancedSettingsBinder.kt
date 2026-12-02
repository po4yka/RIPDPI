package com.poyka.ripdpi.ui.screens.settings.advanced

import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.screens.settings.advanced.handlers.optionHandlers
import com.poyka.ripdpi.ui.screens.settings.advanced.handlers.textHandlers
import com.poyka.ripdpi.ui.screens.settings.advanced.handlers.toggleHandlers
import com.poyka.ripdpi.ui.screens.settings.advanced.mutation.AdvancedSettingsMutationWriters
import com.poyka.ripdpi.ui.screens.settings.advanced.mutation.manualSplitMarkerFallback
import com.poyka.ripdpi.ui.screens.settings.advanced.sections.AdvancedNotice
import com.poyka.ripdpi.ui.screens.settings.main.SettingsEffect
import com.poyka.ripdpi.ui.screens.settings.main.SettingsMutation
import com.poyka.ripdpi.ui.screens.settings.main.toBannerTone
import com.poyka.ripdpi.ui.screens.settings.options.ActivationWindowDimension
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedOptionSetting
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedTextSetting
import com.poyka.ripdpi.ui.screens.settings.options.AdvancedToggleSetting

internal fun mapNoticeEffect(effect: SettingsEffect.Notice): AdvancedNotice =
    AdvancedNotice(
        title = effect.title,
        message = effect.message,
        messageOverride = effect.messageOverride,
        tone = effect.tone.toBannerTone(),
    )

internal class AdvancedSettingsBinder(
    updateSetting: (String, String, SettingsMutation) -> Unit,
) {
    private val writers = AdvancedSettingsMutationWriters(updateSetting)

    fun onToggleChanged(
        setting: AdvancedToggleSetting,
        enabled: Boolean,
    ) {
        toggleHandlers.getValue(setting).invoke(writers, enabled)
    }

    fun onTextConfirmed(
        setting: AdvancedTextSetting,
        value: String,
        uiState: SettingsUiState,
    ) {
        textHandlers.getValue(setting).invoke(writers, value, uiState)
    }

    fun onOptionSelected(
        setting: AdvancedOptionSetting,
        value: String,
        uiState: SettingsUiState,
    ) {
        optionHandlers.getValue(setting).invoke(writers, value, uiState)
    }

    fun onSaveActivationRange(
        dimension: ActivationWindowDimension,
        start: Long?,
        end: Long?,
        uiState: SettingsUiState,
    ) {
        writers.activationWindow.updateActivationRange(dimension, start, end, uiState)
    }

    fun onWsTunnelModeChanged(mode: String) {
        writers.core.updateWsTunnelMode(mode)
    }

    fun onResetAdaptiveSplit(uiState: SettingsUiState) {
        writers.desync.updatePrimarySplitMarker(
            uiState = uiState,
            key = "splitMarker",
            marker = manualSplitMarkerFallback(uiState),
        )
    }

    fun onRoutingPolicyModeSelected(value: String) {
        writers.core.updateRoutingPolicyMode(value)
    }

    fun onDhtMitigationModeSelected(value: String) {
        writers.core.updateDhtMitigationMode(value)
    }

    fun onAntiCorrelationEnabledChanged(enabled: Boolean) {
        writers.core.updateAntiCorrelationEnabled(enabled)
    }

    fun onAppRoutingPresetEnabledChanged(
        presetId: String,
        enabled: Boolean,
        uiState: SettingsUiState,
    ) {
        writers.core.updateAppRoutingPresetEnabled(presetId, enabled, uiState)
    }
}
