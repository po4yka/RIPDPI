package com.poyka.ripdpi.diagnostics.dpi.suite

import com.poyka.ripdpi.diagnostics.dpi.QuicProbeVerdict
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityVerdict
import com.poyka.ripdpi.diagnostics.dpi.ech.EchProbeVerdict
import com.poyka.ripdpi.diagnostics.dpi.reach.DomainVerdict
import com.poyka.ripdpi.diagnostics.dpi.reach.TelegramTestVerdict
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16Verdict

object DpiSuiteVerdictAggregator {
    fun aggregate(results: List<DpiSuiteProbeResult>): DpiSuiteAggregate {
        val categories =
            buildSet {
                if (results.any(::hasDnsInterference)) add(SuiteVerdict.DNS_INTERFERENCE)
                if (results.any(::hasDpiDetection)) add(SuiteVerdict.DPI_DETECTED)
            }
        val applicableResults =
            results.filterNot { it is DpiSuiteProbeResult.Skipped && it.reason == DpiSuiteSkipReason.NOT_APPLICABLE }
        val verdict =
            when {
                categories.size > 1 -> SuiteVerdict.MIXED
                categories.size == 1 -> categories.single()
                applicableResults.allMeasured(::isClean) -> SuiteVerdict.CLEAN
                else -> SuiteVerdict.INCONCLUSIVE
            }
        return DpiSuiteAggregate(
            verdict = verdict,
            summaryLines = results.map(::summaryLine),
            results = results,
        )
    }

    private fun hasDnsInterference(result: DpiSuiteProbeResult): Boolean =
        result is DpiSuiteProbeResult.DnsIntegrity &&
            result.result.domains.any { domain ->
                domain.verdict in LegacyDnsInterferenceVerdicts
            }

    private fun isClean(result: DpiSuiteProbeResult): Boolean =
        when (result) {
            is DpiSuiteProbeResult.DnsIntegrity -> {
                result.result.domains.allMeasured { it.verdict == DnsIntegrityVerdict.DNS_OK } &&
                    !result.result.doqIncomplete && result.result.bootstrapFlagged == 0
            }

            is DpiSuiteProbeResult.DnsAvailability -> {
                result.results.allMeasured { it.totalDomains > 0 && it.availableDomains == it.totalDomains }
            }

            is DpiSuiteProbeResult.DomainReachability -> {
                result.results.allMeasured { it.verdict == DomainVerdict.OK }
            }

            is DpiSuiteProbeResult.Tcp16 -> {
                result.results.filterNot { it.verdict == Tcp16Verdict.UNSUPPORTED }.allMeasured {
                    it.verdict ==
                        Tcp16Verdict.OK
                }
            }

            is DpiSuiteProbeResult.AllowlistSni -> {
                result.results.values.allMeasured { !it.aborted && it.triedCount > 0 && it.compatibleSnis.isNotEmpty() }
            }

            is DpiSuiteProbeResult.Telegram -> {
                result.result.verdict == TelegramTestVerdict.OK
            }

            is DpiSuiteProbeResult.QuicH3 -> {
                result.skippedTargetCount == 0 && result.results.allMeasured { it.verdict == QuicProbeVerdict.QUIC_OK }
            }

            is DpiSuiteProbeResult.EchReadiness -> {
                result.results.allMeasured { it.verdict == EchProbeVerdict.ECH_OK }
            }

            is DpiSuiteProbeResult.Skipped, is DpiSuiteProbeResult.Failed -> {
                false
            }
        }

    private inline fun <T> Collection<T>.allMeasured(isSuccessful: (T) -> Boolean): Boolean =
        isNotEmpty() && all(isSuccessful)

    private val LegacyDnsInterferenceVerdicts =
        setOf(
            DnsIntegrityVerdict.FAKE_IP,
            DnsIntegrityVerdict.DNS_SUBSTITUTION,
            DnsIntegrityVerdict.DNS_INTERCEPTION,
            DnsIntegrityVerdict.FAKE_NXDOMAIN,
        )

    private fun hasDpiDetection(result: DpiSuiteProbeResult): Boolean =
        when (result) {
            is DpiSuiteProbeResult.DomainReachability -> {
                result.results.any { domain -> domain.verdict == DomainVerdict.ISP_PAGE }
            }

            else -> {
                false
            }
        }

    private fun summaryLine(result: DpiSuiteProbeResult): String =
        when (result) {
            is DpiSuiteProbeResult.DnsIntegrity -> {
                val flagged = result.result.domains.count { domain -> domain.verdict != DnsIntegrityVerdict.DNS_OK }
                val doq = result.result
                val doqSummary =
                    doq.doqExpectedChecks?.let { expected ->
                        "${doq.doqResults.size}/$expected observed, ${doq.doqFlagged} flagged"
                    } ?: "skipped"
                val bootstrap =
                    if (doq.bootstrapFlagged >
                        0
                    ) {
                        " · DoH bootstrap: ${doq.bootstrapFlagged} flagged"
                    } else {
                        ""
                    }
                "DNS comparison: $flagged/${doq.domains.size} flagged · DoQ: $doqSummary$bootstrap"
            }

            is DpiSuiteProbeResult.DnsAvailability -> {
                val available = result.results.count { server -> server.availableDomains > 0 }
                "DNS availability: $available/${result.results.size} resolvers available"
            }

            is DpiSuiteProbeResult.DomainReachability -> {
                val ok = result.results.count { domain -> domain.verdict == DomainVerdict.OK }
                val blocked = result.results.count { domain -> domain.verdict != DomainVerdict.OK }
                "Domains: $ok/${result.results.size} OK, $blocked flagged"
            }

            is DpiSuiteProbeResult.Tcp16 -> {
                val ok = result.results.count { tcp -> tcp.verdict == Tcp16Verdict.OK }
                val interrupted = result.results.count { tcp -> tcp.verdict == Tcp16Verdict.PADDED_TRAIN_INTERRUPTED }
                "TCP16: $ok/${result.results.size} complete, $interrupted interrupted"
            }

            is DpiSuiteProbeResult.AllowlistSni -> {
                "Whitelist SNI: ${result.results.size} ASN groups"
            }

            is DpiSuiteProbeResult.Telegram -> {
                val reachable = result.result.dcResults.count { dc -> dc.reachable }
                "Telegram: ${result.result.verdict.name} · DC $reachable/${result.result.dcResults.size}"
            }

            is DpiSuiteProbeResult.QuicH3 -> {
                val ok = result.results.count { quic -> quic.verdict == QuicProbeVerdict.QUIC_OK }
                val partial = result.results.count { quic -> quic.verdict == QuicProbeVerdict.QUIC_DEGRADED }
                val total = result.results.size + result.skippedTargetCount
                val inconclusive = total - ok - partial
                "QUIC Initial/VN: $ok/$total complete, $partial partial, $inconclusive inconclusive"
            }

            is DpiSuiteProbeResult.EchReadiness -> {
                val ok = result.results.count { ech -> ech.verdict == EchProbeVerdict.ECH_OK }
                val flagged = result.results.count { it.hasMeasurement && it.verdict != EchProbeVerdict.ECH_OK }
                val unmeasured = result.results.count { !it.hasMeasurement }
                "ECH readiness: $ok/${result.results.size} OK, $flagged flagged, $unmeasured unmeasured"
            }

            is DpiSuiteProbeResult.Skipped -> {
                "${result.kind.name}: skipped (${result.reason})"
            }

            is DpiSuiteProbeResult.Failed -> {
                "${result.kind.name}: failed (${result.error})"
            }
        }
}
