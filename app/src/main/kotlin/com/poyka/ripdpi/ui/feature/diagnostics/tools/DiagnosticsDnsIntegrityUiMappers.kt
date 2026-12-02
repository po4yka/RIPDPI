package com.poyka.ripdpi.ui.feature.diagnostics.tools

import com.poyka.ripdpi.R
import com.poyka.ripdpi.diagnostics.dpi.dns.BootstrapVerdict
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityDomainResult
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityResult
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityVerdict
import com.poyka.ripdpi.diagnostics.dpi.dns.DohBootstrapAddress
import com.poyka.ripdpi.diagnostics.dpi.dns.DohBootstrapResult
import com.poyka.ripdpi.diagnostics.dpi.dns.DoqBaselineLane
import com.poyka.ripdpi.diagnostics.dpi.dns.DoqProbeResult
import com.poyka.ripdpi.diagnostics.dpi.dns.DoqVerdict
import com.poyka.ripdpi.diagnostics.model.network.DnsResponseSemantics
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.ui.feature.connection.xray.title
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsContextGroupUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDnsIntegrityDomainUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDnsIntegrityDoqUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDnsIntegrityState
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDnsIntegrityToolUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDohBootstrapUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDpiSuiteProbeDetailUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsMetricUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import kotlinx.collections.immutable.toPersistentList

internal fun DnsIntegrityResult.toUiModel(stringResolver: StringResolver): DiagnosticsDnsIntegrityToolUiModel {
    val flagged = domains.count { result -> result.verdict != DnsIntegrityVerdict.DNS_OK }
    val checked = domains.size
    val dnsAgreement = checked > 0 && flagged == 0
    return DiagnosticsDnsIntegrityToolUiModel(
        state = DiagnosticsDnsIntegrityState.Complete,
        summary =
            if (dnsAgreement && !doqIncomplete && bootstrapFlagged == 0) {
                stringResolver.getQuantityString(R.plurals.diagnostics_dns_complete_agree, checked, checked)
            } else {
                stringResolver.getString(
                    R.string.diagnostics_dns_integrity_complete_flagged,
                    flagged,
                    checked,
                    doqFlagged + doqMissing,
                    bootstrapFlagged,
                )
            },
        metrics =
            buildDnsIntegrityMetrics(
                stringResolver,
                checked,
                flagged,
            ),
        rows =
            domains
                .map { it.toDomainUiModel(stringResolver, stubIps) }
                .toPersistentList(),
        doqRows =
            doqResults
                .map { it.toUiModel(stringResolver) }
                .toPersistentList(),
        dohBootstrapRows =
            dohBootstrapResults
                .map { it.toUiModel(stringResolver) }
                .toPersistentList(),
    )
}

private fun DnsIntegrityDomainResult.toDomainUiModel(
    strings: StringResolver,
    candidates: Set<String>,
): DiagnosticsDnsIntegrityDomainUiModel =
    DiagnosticsDnsIntegrityDomainUiModel(
        domain = domain,
        verdict = strings.getString(verdict.dnsVerdictLabel()),
        udpAnswer =
            udpAnswerLabel(strings, candidates).ifBlank {
                strings.getString(udpResponse?.let { dnsOutcomeLabel(it.outcome) } ?: R.string.diagnostics_dns_missing)
            },
        dohAnswer = dohIps.joinToString().ifBlank { strings.getString(R.string.diagnostics_dns_unknown) },
        tone = verdict.tone(),
        dnsResponses =
            listOf(
                dnsResponseGroup(strings, R.string.diagnostics_dns_source_udp, udpResponse).withResolver(udpResolver),
                dnsResponseGroup(
                    strings,
                    R.string.diagnostics_dns_source_doh_json,
                    dohJsonResponse,
                ).withResolver(dohJsonResolver),
                dnsResponseGroup(
                    strings,
                    R.string.diagnostics_dns_source_doh_wire,
                    dohWireResponse,
                ).withResolver(dohWireResolver),
            ).toPersistentList(),
    )

private fun DnsIntegrityDomainResult.udpAnswerLabel(
    strings: StringResolver,
    candidates: Set<String>,
): String =
    udpRecords.joinToString { ip ->
        if (ip in candidates) "$ip (${strings.getString(R.string.diagnostics_blockpage_dns_candidate)})" else ip
    }

internal fun DnsIntegrityResult.blockpageDnsDetails(
    strings: StringResolver,
): List<DiagnosticsDpiSuiteProbeDetailUiModel> =
    domains
        .filter { domain ->
            domain.udpIps.isNotEmpty() &&
                (domain.udpIps.any(stubIps::contains) || domain.verdict == DnsIntegrityVerdict.ENCRYPTED_UNAVAILABLE)
        }.map { domain ->
            fun dohAnswer(
                ips: Set<String>,
                response: DnsResponseSemantics?,
            ): String =
                ips.joinToString().ifBlank {
                    val status = response?.let { dnsOutcomeLabel(it.outcome) } ?: R.string.diagnostics_dns_missing
                    strings.getString(status)
                }

            DiagnosticsDpiSuiteProbeDetailUiModel(
                label = domain.domain,
                detail =
                    listOf(
                        R.string.diagnostics_dns_source_udp to domain.udpAnswerLabel(strings, stubIps),
                        R.string.diagnostics_dns_source_doh_json to
                            dohAnswer(
                                domain.dohJsonIps,
                                domain.dohJsonResponse,
                            ),
                        R.string.diagnostics_dns_source_doh_wire to
                            dohAnswer(
                                domain.dohWireIps,
                                domain.dohWireResponse,
                            ),
                    ).joinToString("\n") { (source, value) -> "${strings.getString(source)} · $value" },
                tone = DiagnosticsTone.Warning,
            )
        }

internal fun DnsIntegrityResult.doqCoverageLabel(strings: StringResolver): String =
    doqExpectedChecks?.let { expected -> "${doqResults.size}/$expected" }
        ?: strings.getString(R.string.diagnostics_probe_status_skipped)

private fun DiagnosticsContextGroupUiModel.withResolver(resolver: String?): DiagnosticsContextGroupUiModel =
    resolver?.let { copy(title = "$title · $it") } ?: this

private fun DnsIntegrityResult.buildDnsIntegrityMetrics(
    stringResolver: StringResolver,
    checked: Int,
    flagged: Int,
) = buildList {
    add(
        DiagnosticsMetricUiModel(
            stringResolver.getString(R.string.diagnostics_dns_integrity_metric_checked),
            checked.toString(),
            DiagnosticsTone.Info,
        ),
    )
    add(
        DiagnosticsMetricUiModel(
            stringResolver.getString(R.string.diagnostics_dns_integrity_metric_flagged),
            flagged.toString(),
            countTone(flagged),
        ),
    )
    add(
        DiagnosticsMetricUiModel(
            stringResolver.getString(R.string.diagnostics_dns_integrity_metric_stub_ips),
            stubIps.size.toString(),
            DiagnosticsTone.Neutral,
        ),
    )
    add(
        DiagnosticsMetricUiModel(
            stringResolver.getString(R.string.diagnostics_dns_encrypted_unavailable),
            dohUnavailable.toString(),
            countTone(dohUnavailable),
        ),
    )
    add(
        DiagnosticsMetricUiModel(
            stringResolver.getString(R.string.diagnostics_dns_integrity_metric_doq_checks),
            doqCoverageLabel(stringResolver),
            if (doqIncomplete) DiagnosticsTone.Warning else DiagnosticsTone.Neutral,
        ),
    )
    if (doqExpectedChecks != null) {
        add(
            DiagnosticsMetricUiModel(
                stringResolver.getString(R.string.diagnostics_dns_integrity_metric_doq_flagged),
                doqFlagged.toString(),
                countTone(doqFlagged),
            ),
        )
    }
    if (dohBootstrapResults.isNotEmpty()) {
        add(
            DiagnosticsMetricUiModel(
                stringResolver.getString(R.string.diagnostics_dns_integrity_metric_doh_bootstrap),
                dohBootstrapResults.size.toString(),
                DiagnosticsTone.Info,
            ),
        )
        add(
            DiagnosticsMetricUiModel(
                stringResolver.getString(R.string.diagnostics_dns_integrity_metric_bootstrap_flagged),
                bootstrapFlagged.toString(),
                countTone(bootstrapFlagged),
            ),
        )
    }
}.toPersistentList()

internal fun DohBootstrapResult.toUiModel(stringResolver: StringResolver): DiagnosticsDohBootstrapUiModel =
    DiagnosticsDohBootstrapUiModel(
        provider = providerName,
        hostname = dohHostname,
        verdict = verdict.displayLabel(stringResolver),
        detail =
            addresses
                .joinToString("\n") { address ->
                    val detail = address.bootstrapDetail()
                    if (addresses.size == 1) detail else "$detail · ${address.verdict.displayLabel(stringResolver)}"
                }.ifEmpty { expectedFilter },
        tone = verdict.tone(),
    )

private fun DoqProbeResult.toUiModel(stringResolver: StringResolver): DiagnosticsDnsIntegrityDoqUiModel =
    DiagnosticsDnsIntegrityDoqUiModel(
        provider = provider,
        domain = domain,
        verdict = verdict.displayLabel(stringResolver),
        endpoint = endpoint,
        resolvedIps =
            resolvedIps.joinToString().ifBlank {
                stringResolver.getString(
                    response?.let { dnsOutcomeLabel(it.outcome) } ?: R.string.diagnostics_value_unavailable,
                )
            },
        detail = errorDetail ?: observationDetail(stringResolver),
        tone = verdict.tone(),
    )

private fun DoqProbeResult.observationDetail(strings: StringResolver): String =
    buildList {
        latencyMs?.let { add(strings.getString(R.string.unit_milliseconds_format, it)) }
        for (observation in baseline) {
            val resolver = observation.answer.resolver
            if (!observation.isUsableForComparison || resolver == null) continue
            val label =
                when (observation.lane) {
                    DoqBaselineLane.JSON -> R.string.diagnostics_dns_source_doh_json
                    DoqBaselineLane.WIRE -> R.string.diagnostics_dns_source_doh_wire
                }
            add("${strings.getString(label)} · $resolver")
        }
    }.joinToString(" · ").ifBlank { strings.getString(R.string.diagnostics_value_complete) }

private fun DnsIntegrityVerdict.dnsVerdictLabel(): Int =
    when (this) {
        DnsIntegrityVerdict.DNS_OK -> R.string.diagnostics_dns_ok

        DnsIntegrityVerdict.DNS_NEGATIVE -> R.string.diagnostics_dns_negative

        DnsIntegrityVerdict.DNS_PARTIAL_AGREEMENT -> R.string.diagnostics_dns_partial_agreement

        DnsIntegrityVerdict.DNS_FAILURE_AGREEMENT -> R.string.diagnostics_dns_failure_agreement

        DnsIntegrityVerdict.UDP_UNAVAILABLE -> R.string.diagnostics_dns_udp_unavailable

        DnsIntegrityVerdict.ENCRYPTED_UNAVAILABLE,
        DnsIntegrityVerdict.DOH_BLOCKED,
        -> R.string.diagnostics_dns_encrypted_unavailable

        DnsIntegrityVerdict.DNS_DISAGREEMENT,
        DnsIntegrityVerdict.DNS_SUBSTITUTION,
        DnsIntegrityVerdict.DNS_INTERCEPTION,
        DnsIntegrityVerdict.FAKE_NXDOMAIN,
        DnsIntegrityVerdict.FAKE_IP,
        -> R.string.diagnostics_dns_disagreement

        DnsIntegrityVerdict.UNKNOWN -> R.string.diagnostics_dns_unknown
    }

internal fun DoqVerdict.displayLabel(strings: StringResolver): String =
    strings.getString(
        when (this) {
            DoqVerdict.DOQ_OK -> R.string.diagnostics_doq_ok
            DoqVerdict.DOQ_TIMEOUT -> R.string.diagnostics_doq_timeout
            DoqVerdict.DOQ_EXCHANGE_FAILED -> R.string.diagnostics_doq_exchange_failed
            DoqVerdict.DOQ_TLS_FAILED -> R.string.diagnostics_doq_tls_failed
            DoqVerdict.DOQ_INTEGRITY_DIVERGENT -> R.string.diagnostics_doq_integrity_divergent
            DoqVerdict.DOQ_INTEGRITY_INCONCLUSIVE -> R.string.diagnostics_dns_unknown
            DoqVerdict.DOQ_INTEGRITY_PARTIAL -> R.string.diagnostics_dns_partial_agreement
            DoqVerdict.DOQ_BASELINE_CONFLICT -> R.string.diagnostics_dns_disagreement
        },
    )

private fun BootstrapVerdict.displayLabel(strings: StringResolver): String =
    strings.getString(
        when (this) {
            BootstrapVerdict.MIXED -> R.string.diagnostics_bootstrap_mixed
            BootstrapVerdict.OK -> R.string.diagnostics_bootstrap_ok
            BootstrapVerdict.SPOOFED -> R.string.diagnostics_bootstrap_spoofed
            BootstrapVerdict.RESOLVE_FAILED -> R.string.diagnostics_bootstrap_resolve_failed
        },
    )

private fun DohBootstrapAddress.bootstrapDetail(): String =
    buildList {
        add(ip)
        discoveredAsn?.let { asn -> add("AS$asn") }
        discoveredOrg?.let(::add)
    }.joinToString(" · ")

private fun DnsIntegrityVerdict.tone(): DiagnosticsTone =
    when (this) {
        DnsIntegrityVerdict.DNS_OK -> DiagnosticsTone.Positive

        DnsIntegrityVerdict.DNS_NEGATIVE,
        DnsIntegrityVerdict.DNS_PARTIAL_AGREEMENT,
        -> DiagnosticsTone.Neutral

        DnsIntegrityVerdict.DNS_DISAGREEMENT,
        DnsIntegrityVerdict.UDP_UNAVAILABLE,
        DnsIntegrityVerdict.ENCRYPTED_UNAVAILABLE,
        DnsIntegrityVerdict.DOH_BLOCKED,
        DnsIntegrityVerdict.DNS_SUBSTITUTION,
        DnsIntegrityVerdict.DNS_INTERCEPTION,
        DnsIntegrityVerdict.FAKE_NXDOMAIN,
        DnsIntegrityVerdict.FAKE_IP,
        DnsIntegrityVerdict.DNS_FAILURE_AGREEMENT,
        -> DiagnosticsTone.Warning

        DnsIntegrityVerdict.UNKNOWN -> DiagnosticsTone.Neutral
    }

internal fun DoqVerdict.tone(): DiagnosticsTone =
    when (this) {
        DoqVerdict.DOQ_OK -> DiagnosticsTone.Positive

        DoqVerdict.DOQ_TIMEOUT,
        DoqVerdict.DOQ_INTEGRITY_INCONCLUSIVE,
        DoqVerdict.DOQ_INTEGRITY_PARTIAL,
        -> DiagnosticsTone.Neutral

        DoqVerdict.DOQ_EXCHANGE_FAILED,
        DoqVerdict.DOQ_TLS_FAILED,
        DoqVerdict.DOQ_INTEGRITY_DIVERGENT,
        DoqVerdict.DOQ_BASELINE_CONFLICT,
        -> DiagnosticsTone.Warning
    }

private fun BootstrapVerdict.tone(): DiagnosticsTone =
    when (this) {
        BootstrapVerdict.OK -> DiagnosticsTone.Positive
        BootstrapVerdict.MIXED, BootstrapVerdict.SPOOFED -> DiagnosticsTone.Warning
        BootstrapVerdict.RESOLVE_FAILED -> DiagnosticsTone.Neutral
    }

private fun countTone(count: Int): DiagnosticsTone =
    if (count == 0) {
        DiagnosticsTone.Positive
    } else {
        DiagnosticsTone.Warning
    }
