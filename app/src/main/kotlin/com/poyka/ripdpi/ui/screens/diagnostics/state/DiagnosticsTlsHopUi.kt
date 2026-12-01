package com.poyka.ripdpi.ui.screens.diagnostics.state

import androidx.compose.runtime.Immutable
import com.poyka.ripdpi.diagnostics.TlsMatrixEvidence
import com.poyka.ripdpi.diagnostics.TlsMatrixLocal
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.probe.TlsHopAttempt
import com.poyka.ripdpi.diagnostics.model.probe.TlsHopComparisonEvidence
import com.poyka.ripdpi.diagnostics.model.probe.TlsHopComparisonProbeType
import com.poyka.ripdpi.diagnostics.model.probe.parseTlsHopComparisonEvidence
import com.poyka.ripdpi.diagnostics.model.probe.parseTlsHopComparisonLocal
import com.poyka.ripdpi.diagnostics.parseTlsMatrixEvidence
import com.poyka.ripdpi.diagnostics.parseTlsMatrixLocal
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

@Immutable
data class TlsHopResultUiModel(
    val evidence: TlsHopComparisonEvidence,
    val controlSni: String?,
    val testSni: String?,
    val attempts: ImmutableList<TlsHopAttempt>,
)

internal fun ProbeResult.toTlsHopResult(): TlsHopResultUiModel? {
    if (probeType != TlsHopComparisonProbeType) return null
    val local = parseTlsHopComparisonLocal(details)
    return parseTlsHopComparisonEvidence(details)?.let { evidence ->
        TlsHopResultUiModel(
            evidence = evidence,
            controlSni = local?.controlSni,
            testSni = local?.testSni,
            attempts = local?.attempts.orEmpty().toImmutableList(),
        )
    }
}

@Immutable
data class TlsMatrixResultUiModel(
    val evidence: TlsMatrixEvidence,
    val local: TlsMatrixLocal?,
)

internal fun ProbeResult.isTlsMatrix(): Boolean =
    probeType == TlsHopComparisonProbeType && outcome.startsWith("tls_matrix_")

internal fun ProbeResult.toTlsMatrixResult(): TlsMatrixResultUiModel? {
    if (!isTlsMatrix()) return null
    return parseTlsMatrixEvidence(details)?.let { TlsMatrixResultUiModel(it, parseTlsMatrixLocal(details)) }
}
