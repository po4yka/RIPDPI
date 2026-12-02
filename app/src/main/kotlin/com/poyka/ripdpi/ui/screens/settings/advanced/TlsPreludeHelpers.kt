package com.poyka.ripdpi.ui.screens.settings.advanced

import com.poyka.ripdpi.data.strategy.DefaultTlsRandRecFragmentCount
import com.poyka.ripdpi.data.strategy.DefaultTlsRandRecMaxFragmentSize
import com.poyka.ripdpi.data.strategy.DefaultTlsRandRecMinFragmentSize
import com.poyka.ripdpi.data.strategy.DefaultTlsRecordMarker
import com.poyka.ripdpi.data.strategy.TcpChainStepKind
import com.poyka.ripdpi.data.strategy.TcpChainStepModel
import com.poyka.ripdpi.data.strategy.normalizeOffsetExpression
import com.poyka.ripdpi.data.strategy.replaceTlsPreludeTcpChainSteps
import com.poyka.ripdpi.ui.feature.settings.SettingsUiState

internal fun SettingsUiState.toTlsPreludeEditorStep(
    mode: String = tlsPrelude.tlsPreludeMode,
    marker: String = tlsPrelude.tlsrecMarker,
    fragmentCount: Int = tlsPrelude.tlsRandRecFragmentCount,
    minFragmentSize: Int = tlsPrelude.tlsRandRecMinFragmentSize,
    maxFragmentSize: Int = tlsPrelude.tlsRandRecMaxFragmentSize,
): TcpChainStepModel? {
    val normalizedMarker = normalizeOffsetExpression(marker, DefaultTlsRecordMarker)
    return when (mode) {
        TcpChainStepKind.TlsRec.wireName -> {
            TcpChainStepModel(
                kind = TcpChainStepKind.TlsRec,
                marker = normalizedMarker,
            )
        }

        TcpChainStepKind.TlsRandRec.wireName -> {
            TcpChainStepModel(
                kind = TcpChainStepKind.TlsRandRec,
                marker = normalizedMarker,
                fragmentCount = fragmentCount.takeIf { it > 0 } ?: DefaultTlsRandRecFragmentCount,
                minFragmentSize = minFragmentSize.takeIf { it > 0 } ?: DefaultTlsRandRecMinFragmentSize,
                maxFragmentSize = maxFragmentSize.takeIf { it > 0 } ?: DefaultTlsRandRecMaxFragmentSize,
            )
        }

        else -> {
            null
        }
    }
}

internal fun SettingsUiState.rewriteTlsPreludeChainForEditor(
    mode: String = tlsPrelude.tlsPreludeMode,
    marker: String = tlsPrelude.tlsrecMarker,
    fragmentCount: Int = tlsPrelude.tlsRandRecFragmentCount,
    minFragmentSize: Int = tlsPrelude.tlsRandRecMinFragmentSize,
    maxFragmentSize: Int = tlsPrelude.tlsRandRecMaxFragmentSize,
): List<TcpChainStepModel> =
    replaceTlsPreludeTcpChainSteps(
        tcpSteps = desync.tcpChainSteps,
        newPreludeSteps =
            listOfNotNull(
                toTlsPreludeEditorStep(
                    mode = mode,
                    marker = marker,
                    fragmentCount = fragmentCount,
                    minFragmentSize = minFragmentSize,
                    maxFragmentSize = maxFragmentSize,
                ),
            ),
    )
