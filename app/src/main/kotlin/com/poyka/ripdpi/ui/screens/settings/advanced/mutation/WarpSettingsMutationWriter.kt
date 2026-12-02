package com.poyka.ripdpi.ui.screens.settings.advanced.mutation

import com.poyka.ripdpi.data.warp.WarpAmneziaPresetOff
import com.poyka.ripdpi.data.warp.WarpAmneziaPresetRandom
import com.poyka.ripdpi.data.warp.WarpAmneziaSettings
import com.poyka.ripdpi.data.warp.normalizeWarpAmneziaPreset
import com.poyka.ripdpi.data.warp.normalizeWarpEndpointSelectionMode
import com.poyka.ripdpi.data.warp.normalizeWarpRouteMode
import com.poyka.ripdpi.data.warp.resolveWarpAmneziaProfile
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.screens.settings.main.SettingsMutation

internal const val MaxWarpEndpointPort = 65535

internal class WarpSettingsMutationWriter(
    update: (String, String, SettingsMutation) -> Unit,
) : AdvancedSettingsMutationWriter(update) {
    fun updateWarpRouteMode(value: String) {
        val normalized = normalizeWarpRouteMode(value)
        updateValue("warpRouteMode", normalized) {
            setWarpRouteMode(normalized)
        }
    }

    fun updateWarpEndpointSelectionMode(value: String) {
        val normalized = normalizeWarpEndpointSelectionMode(value)
        updateValue("warpEndpointSelectionMode", normalized) {
            setWarpEndpointSelectionMode(normalized)
        }
    }

    fun updateWarpAmneziaPreset(
        value: String,
        uiState: SettingsUiState,
    ) {
        val normalized = normalizeWarpAmneziaPreset(value)
        val rawSettings =
            WarpAmneziaSettings(
                wireProfile = "awg-3.1-ranges-v1",
                i1 = uiState.warp.amneziaI1,
                i2 = uiState.warp.amneziaI2,
                i3 = uiState.warp.amneziaI3,
                i4 = uiState.warp.amneziaI4,
                i5 = uiState.warp.amneziaI5,
                enabled = normalized != WarpAmneziaPresetOff && normalized != WarpAmneziaPresetRandom,
                jc = uiState.warp.amneziaJc,
                jmin = uiState.warp.amneziaJmin,
                jmax = uiState.warp.amneziaJmax,
                h1 = uiState.warp.amneziaH1,
                h2 = uiState.warp.amneziaH2,
                h3 = uiState.warp.amneziaH3,
                h4 = uiState.warp.amneziaH4,
                s1 = uiState.warp.amneziaS1,
                s2 = uiState.warp.amneziaS2,
                s3 = uiState.warp.amneziaS3,
                s4 = uiState.warp.amneziaS4,
            )
        val resolved =
            resolveWarpAmneziaProfile(
                preset = normalized,
                rawSettings = rawSettings,
            ).settings

        updateValue("warpAmneziaPreset", normalized) {
            setWarpAmneziaWireProfile(resolved.wireProfile)
            setWarpAmneziaI1(resolved.i1)
            setWarpAmneziaI2(resolved.i2)
            setWarpAmneziaI3(resolved.i3)
            setWarpAmneziaI4(resolved.i4)
            setWarpAmneziaI5(resolved.i5)
            setWarpAmneziaPreset(normalized)
            setWarpAmneziaEnabled(resolved.enabled)
            setWarpAmneziaJc(resolved.jc)
            setWarpAmneziaJmin(resolved.jmin)
            setWarpAmneziaJmax(resolved.jmax)
            setWarpAmneziaH1(resolved.h1)
            setWarpAmneziaH2(resolved.h2)
            setWarpAmneziaH3(resolved.h3)
            setWarpAmneziaH4(resolved.h4)
            setWarpAmneziaS1(resolved.s1)
            setWarpAmneziaS2(resolved.s2)
            setWarpAmneziaS3(resolved.s3)
            setWarpAmneziaS4(resolved.s4)
        }
    }
}
