package com.poyka.ripdpi.ui.feature.diagnostics.model

import androidx.compose.runtime.Immutable
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.probe.tls.TlsHopAttempt
import com.poyka.ripdpi.diagnostics.model.probe.tls.TlsHopComparisonEvidence
import com.poyka.ripdpi.diagnostics.model.probe.tls.TlsHopComparisonProbeType
import com.poyka.ripdpi.diagnostics.model.probe.tls.TlsMatrixEvidence
import com.poyka.ripdpi.diagnostics.model.probe.tls.TlsMatrixLocal
import com.poyka.ripdpi.diagnostics.model.probe.tls.parseTlsHopComparisonEvidence
import com.poyka.ripdpi.diagnostics.model.probe.tls.parseTlsHopComparisonLocal
import com.poyka.ripdpi.diagnostics.model.probe.tls.parseTlsMatrixEvidence
import com.poyka.ripdpi.diagnostics.model.probe.tls.parseTlsMatrixLocal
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
