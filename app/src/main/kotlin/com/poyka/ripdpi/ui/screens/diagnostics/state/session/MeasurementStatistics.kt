package com.poyka.ripdpi.ui.screens.diagnostics.state.session

import com.poyka.ripdpi.R
import com.poyka.ripdpi.diagnostics.evidence.DiagnosticsOutcomeTaxonomy
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.queries.DiagnosticSessionDetail
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.platform.locale.millisecondsLabel

private const val MinPercentileSamples = 20

internal fun DiagnosticSessionDetail.checkScore(): String? {
    val path = ScanPathMode.entries.firstOrNull { it.name == session.pathMode }
    if (path == null || results.isEmpty()) return null
    val healthy =
        results.count { DiagnosticsOutcomeTaxonomy.classifyProbeResult(path, it, results).healthyEnoughForSummary }
    return "$healthy / ${results.size}"
}

internal fun List<ProbeResult>.latencyDistribution(strings: StringResolver): String? {
    val samples =
        mapNotNull { result ->
            result.details
                .firstOrNull { it.key == "latencyMs" }
                ?.value
                ?.toLongOrNull()
                ?.takeIf { it >= 0 }
        }.sorted()
    if (samples.size < 2) return null
    val middle = samples.size / 2
    val median =
        if (samples.size % 2 == 0) {
            (samples[middle - 1].toDouble() + samples[middle]) / 2
        } else {
            samples[middle].toDouble()
        }
    return buildList {
        add(strings.getString(R.string.diagnostics_latency_median, strings.millisecondsLabel(median)))
        if (samples.size >= MinPercentileSamples) {
            val p95 = samples[samples.lastIndex - samples.size / MinPercentileSamples]
            add(strings.getString(R.string.diagnostics_latency_p95, strings.millisecondsLabel(p95)))
        }
        add(strings.getString(R.string.diagnostics_rtt_band_range_format, samples.first(), samples.last()))
    }.joinToString(" · ")
}
