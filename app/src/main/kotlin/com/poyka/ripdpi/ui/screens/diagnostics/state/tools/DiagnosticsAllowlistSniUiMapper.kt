package com.poyka.ripdpi.ui.screens.diagnostics.state.tools

import com.poyka.ripdpi.R
import com.poyka.ripdpi.diagnostics.dpi.tcp16.AllowlistSniResult
import com.poyka.ripdpi.diagnostics.dpi.tcp16.CompatibleSni
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.ui.feature.diagnostics.label
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsAllowlistSniAsnUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsAllowlistSniState
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsAllowlistSniToolUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsCompatibleSniUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsMetricUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import com.poyka.ripdpi.ui.feature.diagnostics.network.diagnosticPeerLabel
import com.poyka.ripdpi.ui.feature.diagnostics.network.labelRes
import com.poyka.ripdpi.ui.feature.diagnostics.summary
import com.poyka.ripdpi.ui.feature.diagnostics.tools.tone
import kotlinx.collections.immutable.toPersistentList

internal fun List<AllowlistSniResult>.toAllowlistSniUiModel(
    strings: StringResolver,
): DiagnosticsAllowlistSniToolUiModel {
    val compatibleCount = sumOf { result -> result.compatibleSnis.size }
    return DiagnosticsAllowlistSniToolUiModel(
        state = DiagnosticsAllowlistSniState.Complete,
        summary = strings.getQuantityString(R.plurals.diagnostics_sni_complete, compatibleCount, compatibleCount, size),
        metrics =
            listOf(
                DiagnosticsMetricUiModel(
                    strings.getString(R.string.diagnostics_sni_metric_asns),
                    size.toString(),
                    DiagnosticsTone.Info,
                ),
                DiagnosticsMetricUiModel(
                    strings.getString(R.string.diagnostics_byoh_metric_compatible),
                    compatibleCount.toString(),
                    compatibleTone(compatibleCount),
                ),
                DiagnosticsMetricUiModel(
                    strings.getString(R.string.diagnostics_sni_metric_tried),
                    sumOf { result ->
                        result.triedCount
                    }.toString(),
                    DiagnosticsTone.Neutral,
                ),
            ).toPersistentList(),
        rows =
            map { result -> result.toUiModel(strings) }
                .toPersistentList(),
        enabled = true,
    )
}

private fun AllowlistSniResult.toUiModel(strings: StringResolver): DiagnosticsAllowlistSniAsnUiModel =
    DiagnosticsAllowlistSniAsnUiModel(
        asn = asn,
        provider = provider,
        ip = diagnosticPeerLabel(ip, port),
        failure = failure?.let { strings.getString(it.labelRes()) },
        triedCount = triedCount.toString(),
        compatibleSnis =
            compatibleSnis
                .map { sni -> sni.toUiModel() }
                .toPersistentList(),
        tone = if (aborted) DiagnosticsTone.Warning else compatibleTone(compatibleSnis.size),
    )

private fun CompatibleSni.toUiModel(): DiagnosticsCompatibleSniUiModel =
    DiagnosticsCompatibleSniUiModel(
        label = "$sni [$lineNumber]",
        value = sni,
    )

private fun compatibleTone(count: Int): DiagnosticsTone =
    if (count == 0) {
        DiagnosticsTone.Warning
    } else {
        DiagnosticsTone.Positive
    }
