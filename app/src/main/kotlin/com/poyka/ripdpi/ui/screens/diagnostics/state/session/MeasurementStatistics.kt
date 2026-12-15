package com.poyka.ripdpi.ui.screens.diagnostics.state.session

import com.poyka.ripdpi.diagnostics.evidence.DiagnosticsOutcomeTaxonomy
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.queries.DiagnosticSessionDetail

private const val MinPercentileSamples = 20

internal fun DiagnosticSessionDetail.checkScore(): String? {
    val path = ScanPathMode.entries.firstOrNull { it.name == session.pathMode } ?: return null
    if (results.isEmpty()) return null
    val healthy =
        results.count { DiagnosticsOutcomeTaxonomy.classifyProbeResult(path, it, results).healthyEnoughForSummary }
    return "$healthy / ${results.size}"
}

/** Only combine latency observations that measure the same operation on the same endpoint. */
internal fun List<ProbeResult>.latencyDistribution(): String? {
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
    return buildString {
        append("p50 $median ms")
        if (samples.size >= MinPercentileSamples) {
            append(" · p95 ${samples[samples.lastIndex - samples.size / MinPercentileSamples]} ms")
        }
        append(" · ${samples.first()}–${samples.last()} ms")
    }
}
