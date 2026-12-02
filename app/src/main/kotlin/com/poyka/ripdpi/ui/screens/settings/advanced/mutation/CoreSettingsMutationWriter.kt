package com.poyka.ripdpi.ui.screens.settings.advanced.mutation

import com.poyka.ripdpi.data.strategy.DefaultAppRoutingRussianPresetId
import com.poyka.ripdpi.data.strategy.normalizeAppRoutingPolicyMode
import com.poyka.ripdpi.data.strategy.normalizeDhtMitigationMode
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.screens.settings.main.SettingsMutation

internal class CoreSettingsMutationWriter(
    update: (String, String, SettingsMutation) -> Unit,
) : AdvancedSettingsMutationWriter(update) {
    fun updateWsTunnelMode(mode: String) {
        updateValue("wsTunnelMode", mode) {
            setWsTunnelMode(mode)
                .setWsTunnelEnabled(mode != "off")
        }
    }

    fun updateRoutingPolicyMode(value: String) {
        val normalized = normalizeAppRoutingPolicyMode(value)
        updateValue("appRoutingPolicyMode", normalized) {
            setAppRoutingPolicyMode(normalized)
        }
    }

    fun updateDhtMitigationMode(value: String) {
        val normalized = normalizeDhtMitigationMode(value)
        updateValue("dhtMitigationMode", normalized) {
            setDhtMitigationMode(normalized)
        }
    }

    fun updateAntiCorrelationEnabled(enabled: Boolean) {
        updateBoolean("antiCorrelationEnabled", enabled) {
            setAntiCorrelationEnabled(enabled)
        }
    }

    fun updateAppRoutingPresetEnabled(
        presetId: String,
        enabled: Boolean,
        uiState: SettingsUiState,
    ) {
        val updatedPresetIds = uiState.routingProtection.enabledPresetIds.toMutableSet()
        if (enabled) {
            updatedPresetIds += presetId
        } else {
            updatedPresetIds -= presetId
        }
        updateValue("appRoutingEnabledPresetIds", updatedPresetIds.joinToString(",")) {
            clearAppRoutingEnabledPresetIds()
            if (updatedPresetIds.isNotEmpty()) {
                addAllAppRoutingEnabledPresetIds(updatedPresetIds.sorted())
            }
            setExcludeRussianAppsEnabled(DefaultAppRoutingRussianPresetId in updatedPresetIds)
        }
    }
}
