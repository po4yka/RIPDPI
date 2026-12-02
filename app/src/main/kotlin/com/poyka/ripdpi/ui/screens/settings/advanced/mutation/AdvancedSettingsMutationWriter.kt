package com.poyka.ripdpi.ui.screens.settings.advanced.mutation

import com.poyka.ripdpi.data.strategy.CanonicalDefaultSplitMarker
import com.poyka.ripdpi.data.strategy.FakeOrderDefault
import com.poyka.ripdpi.data.strategy.NumericRangeModel
import com.poyka.ripdpi.data.strategy.TcpChainStepKind
import com.poyka.ripdpi.data.strategy.TcpChainStepModel
import com.poyka.ripdpi.data.strategy.isAdaptiveOffsetExpression
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState
import com.poyka.ripdpi.ui.screens.settings.main.SettingsMutation

internal fun manualSplitMarkerFallback(uiState: SettingsUiState): String =
    uiState.desync.splitMarker.takeUnless(::isAdaptiveOffsetExpression) ?: CanonicalDefaultSplitMarker

internal fun parseOptionalRangeValue(value: String): Long? = value.trim().takeIf { it.isNotEmpty() }?.toLongOrNull()

internal open class AdvancedSettingsMutationWriter(
    private val update: (String, String, SettingsMutation) -> Unit,
) {
    fun updateBoolean(
        key: String,
        enabled: Boolean,
        transform: SettingsMutation,
    ) {
        updateValue(key, enabled.toString(), transform)
    }

    fun updateValue(
        key: String,
        value: String,
        transform: SettingsMutation,
    ) {
        update(key, value, transform)
    }

    fun updateIntValue(
        key: String,
        value: String,
        transform: (Int) -> SettingsMutation,
    ) {
        value.toIntOrNull()?.let { parsed ->
            updateValue(key, value) {
                transform(parsed).invoke(this)
            }
        }
    }
}

internal class AdvancedSettingsMutationWriters(
    update: (String, String, SettingsMutation) -> Unit,
) {
    val core = CoreSettingsMutationWriter(update)
    val desync = DesyncSettingsMutationWriter(update)
    val activationWindow = ActivationWindowSettingsMutationWriter(update)
    val quic = QuicSettingsMutationWriter(update)
    val warp = WarpSettingsMutationWriter(update)
    val autolearn = HostAutolearnSettingsMutationWriter(update)
    val adaptiveFallback = AdaptiveFallbackSettingsMutationWriter(update)
}

internal fun updateNumericRangeBoundary(
    range: NumericRangeModel,
    value: String,
    updateStart: Boolean,
): NumericRangeModel =
    if (updateStart) {
        range.copy(start = parseOptionalRangeValue(value))
    } else {
        range.copy(end = parseOptionalRangeValue(value))
    }

internal fun isUnsupportedHostFakeOrder(
    key: String,
    primaryStep: TcpChainStepModel,
    normalized: String,
): Boolean =
    key == "fakeOrder" &&
        primaryStep.kind == TcpChainStepKind.HostFake &&
        primaryStep.midhostMarker.isBlank() &&
        normalized != FakeOrderDefault
