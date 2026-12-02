package com.poyka.ripdpi.ui.screens.settings.advanced.mutation

import com.poyka.ripdpi.data.strategy.normalizeQuicFakeHost
import com.poyka.ripdpi.ui.screens.settings.main.SettingsMutation

internal class QuicSettingsMutationWriter(
    update: (String, String, SettingsMutation) -> Unit,
) : AdvancedSettingsMutationWriter(update) {
    fun updateQuicFakeHost(value: String) {
        val normalized = normalizeQuicFakeHost(value)
        updateValue("quicFakeHost", normalized) {
            setQuicFakeHost(normalized)
        }
    }
}
