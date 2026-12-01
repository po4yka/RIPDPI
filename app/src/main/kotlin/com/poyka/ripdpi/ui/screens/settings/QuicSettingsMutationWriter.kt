package com.poyka.ripdpi.ui.screens.settings

import com.poyka.ripdpi.data.strategy.normalizeQuicFakeHost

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
