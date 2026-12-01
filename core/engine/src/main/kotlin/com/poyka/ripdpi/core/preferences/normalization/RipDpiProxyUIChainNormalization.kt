package com.poyka.ripdpi.core.preferences.normalization

import com.poyka.ripdpi.core.RipDpiChainConfig
import com.poyka.ripdpi.data.strategy.DefaultSplitMarker
import com.poyka.ripdpi.data.strategy.DefaultTlsRecordMarker
import com.poyka.ripdpi.data.strategy.TcpChainStepKind
import com.poyka.ripdpi.data.strategy.TcpChainStepModel
import com.poyka.ripdpi.data.strategy.isTlsPrelude
import com.poyka.ripdpi.data.strategy.normalizeActivationFilter
import com.poyka.ripdpi.data.strategy.normalizeOffsetExpression
import com.poyka.ripdpi.data.strategy.normalizeTcpChainStepModel
import com.poyka.ripdpi.data.strategy.normalizeUdpChainStepModel

internal fun normalizeChainConfig(config: RipDpiChainConfig): RipDpiChainConfig =
    config.copy(
        groupActivationFilter = normalizeActivationFilter(config.groupActivationFilter),
        tcpSteps = config.tcpSteps.map(::normalizeTcpChainStep),
        udpSteps = config.udpSteps.map(::normalizeUdpChainStepModel),
        anyProtocol = config.anyProtocol,
    )

private fun normalizeMarkerForStep(
    kind: TcpChainStepKind,
    marker: String,
): String {
    val defaultValue = if (kind.isTlsPrelude) DefaultTlsRecordMarker else DefaultSplitMarker
    return normalizeOffsetExpression(marker, defaultValue)
}

private fun normalizeTcpChainStep(step: TcpChainStepModel): TcpChainStepModel =
    normalizeTcpChainStepModel(step.copy(marker = normalizeMarkerForStep(step.kind, step.marker)))
