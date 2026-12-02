package com.poyka.ripdpi.ui.screens.diagnostics.evidence

import androidx.compose.runtime.Composable
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsProbeResultUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.cards.QuicVersionResultsCard
import com.poyka.ripdpi.ui.screens.diagnostics.cards.SelectiveMatrixResultsCard
import com.poyka.ripdpi.ui.screens.diagnostics.cards.TlsHopResultsCard
import com.poyka.ripdpi.ui.screens.diagnostics.cards.TlsMatrixResultsCard
import com.poyka.ripdpi.ui.screens.diagnostics.cards.isQuicVersionProbe
import com.poyka.ripdpi.ui.screens.diagnostics.cards.isSelectiveMatrixProbe
import com.poyka.ripdpi.ui.screens.diagnostics.cards.isTlsHopProbe

/** TLS hop and QUIC version probes have a dedicated evidence card; generic probe lists skip them. */
internal fun DiagnosticsProbeResultUiModel.hasDedicatedEvidenceCard(): Boolean = isTlsHopProbe() || isQuicVersionProbe()

@Composable
internal fun DedicatedProbeEvidenceCards(probes: List<DiagnosticsProbeResultUiModel>) {
    probes.filter { it.isSelectiveMatrixProbe() }.takeIf { it.isNotEmpty() }?.let { SelectiveMatrixResultsCard(it) }
    probes.mapNotNull { it.tlsHop }.forEach { TlsHopResultsCard(it) }
    probes.mapNotNull { it.tlsMatrix }.forEach { TlsMatrixResultsCard(it) }
    probes.mapNotNull { it.quicVersion }.takeIf { it.isNotEmpty() }?.let { QuicVersionResultsCard(it) }
}
