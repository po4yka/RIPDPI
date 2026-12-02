package com.poyka.ripdpi.ui.feature.diagnostics.tools

import com.poyka.ripdpi.R
import com.poyka.ripdpi.data.diagnostics.network.DiagnosticsTlsClientState
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsServerResult
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsServerType
import com.poyka.ripdpi.diagnostics.dpi.reach.AttemptStatus
import com.poyka.ripdpi.diagnostics.dpi.reach.CompressionCodec
import com.poyka.ripdpi.diagnostics.dpi.reach.CompressionProbeResult
import com.poyka.ripdpi.diagnostics.dpi.reach.CompressionProbeVerdict
import com.poyka.ripdpi.diagnostics.dpi.reach.DomainReachabilityResult
import com.poyka.ripdpi.diagnostics.dpi.reach.DomainVerdict
import com.poyka.ripdpi.diagnostics.dpi.rkn.RknAggregateVerdictEngine
import com.poyka.ripdpi.diagnostics.dpi.rkn.RknCheckResult
import com.poyka.ripdpi.diagnostics.dpi.rkn.RknConfidence
import com.poyka.ripdpi.diagnostics.dpi.rkn.RknProbeTarget
import com.poyka.ripdpi.diagnostics.dpi.rkn.RknTarget
import com.poyka.ripdpi.diagnostics.dpi.rkn.RknVerdict
import com.poyka.ripdpi.diagnostics.dpi.rkn.RknVerdictColorToken
import com.poyka.ripdpi.diagnostics.dpi.rkn.RknVerdictLabel
import com.poyka.ripdpi.diagnostics.dpi.rkn.SelfInfoFetcher
import com.poyka.ripdpi.diagnostics.dpi.rkn.SelfInfoResult
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16AsnSummary
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16ProbeResult
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16Verdict
import com.poyka.ripdpi.diagnostics.dpi.tcp16.byAsn
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.ui.feature.diagnostics.displayLabel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsCompressionCodecUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsCompressionProbeState
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsCompressionProbeToolUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsContextGroupUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDnsAvailabilityServerUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDnsAvailabilityState
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDnsAvailabilityToolUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDomainReachabilityDomainUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDomainReachabilityState
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDomainReachabilityToolUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsMetricUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsRknBlockDiagnosisState
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsRknBlockDiagnosisToolUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsRknBlockTypeUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsRknSelfInfoUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsRknTargetUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTcp16AsnUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTcp16DetectedTargetUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTcp16FatHeaderState
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTcp16FatHeaderToolUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import com.poyka.ripdpi.ui.feature.diagnostics.network.toTcp16DetailRows
import com.poyka.ripdpi.ui.feature.diagnostics.summary
import kotlinx.collections.immutable.toPersistentList
import java.util.Locale

internal data class RknDiagnosisRunResult(
    val controlResults: List<RknCheckResult>,
    val testResults: List<RknCheckResult>,
    val selfInfo: SelfInfoResult?,
    val fetchSelfInfoEnabled: Boolean,
    val selfInfoPrivacyOverridden: Boolean,
)

internal data class CompressionProbeRunResult(
    val targetUrl: String,
    val includeZstd: Boolean,
    val results: Map<CompressionCodec, CompressionProbeResult>,
)

internal fun List<DnsServerResult>.toDnsAvailabilityUiModel(
    stringResolver: StringResolver,
): DiagnosticsDnsAvailabilityToolUiModel {
    val available = count { result -> result.availableDomains > 0 }
    return DiagnosticsDnsAvailabilityToolUiModel(
        state = DiagnosticsDnsAvailabilityState.Complete,
        summary =
            stringResolver.getQuantityString(
                R.plurals.diagnostics_dns_availability_complete,
                size,
                available,
                size,
            ),
        metrics =
            listOf(
                DiagnosticsMetricUiModel(
                    stringResolver.getString(R.string.diagnostics_dns_availability_metric_servers),
                    size.toString(),
                    DiagnosticsTone.Info,
                ),
                DiagnosticsMetricUiModel(
                    stringResolver.getString(R.string.diagnostics_dns_availability_metric_available),
                    available.toString(),
                    countTone(size - available),
                ),
            ).toPersistentList(),
        rows =
            map { result ->
                DiagnosticsDnsAvailabilityServerUiModel(
                    name = result.name,
                    type = result.type.label(stringResolver),
                    availability = "${result.availableDomains}/${result.totalDomains}",
                    latency =
                        result.avgLatencyMs?.let { stringResolver.getString(R.string.unit_milliseconds_format, it) }
                            ?: stringResolver.getString(R.string.diagnostics_dns_unknown),
                    tone = if (result.availableDomains > 0) DiagnosticsTone.Positive else DiagnosticsTone.Warning,
                    dnsResponses = result.responseGroups(stringResolver).toPersistentList(),
                )
            }.toPersistentList(),
    )
}

internal fun List<DomainReachabilityResult>.toUiModel(
    stubIpCount: Int,
    stringResolver: StringResolver,
): DiagnosticsDomainReachabilityToolUiModel {
    val blocked = count { result -> result.verdict != DomainVerdict.OK }
    val checked = size
    return DiagnosticsDomainReachabilityToolUiModel(
        state = DiagnosticsDomainReachabilityState.Complete,
        summary =
            if (blocked == 0) {
                stringResolver.getQuantityString(
                    R.plurals.diagnostics_domain_reachability_complete_clean,
                    checked,
                    checked,
                )
            } else {
                stringResolver.getQuantityString(
                    R.plurals.diagnostics_domain_reachability_complete_flagged,
                    checked,
                    blocked,
                    checked,
                )
            },
        metrics =
            (
                listOf(
                    DiagnosticsMetricUiModel(
                        stringResolver.getString(R.string.diagnostics_domain_reachability_metric_checked),
                        checked.toString(),
                        DiagnosticsTone.Info,
                    ),
                    DiagnosticsMetricUiModel(
                        stringResolver.getString(R.string.diagnostics_domain_reachability_metric_flagged),
                        blocked.toString(),
                        countTone(blocked),
                    ),
                    DiagnosticsMetricUiModel(
                        stringResolver.getString(R.string.diagnostics_domain_reachability_metric_stub_ips),
                        stubIpCount.toString(),
                        DiagnosticsTone.Neutral,
                    ),
                ) + mapNotNull { result -> result.tlsClientState }.toDiagnosticsTlsMetrics(stringResolver)
            ).toPersistentList(),
        rows =
            map { result ->
                val attempts = listOf(result.tls13, result.tls12, result.http)
                val onlyRedirectEvidence =
                    result.verdict == DomainVerdict.BLOCKED &&
                        attempts.any { it.status == AttemptStatus.REDIR_SUSPICIOUS } &&
                        attempts.none { it.status == AttemptStatus.BLOCKED }
                DiagnosticsDomainReachabilityDomainUiModel(
                    domain = result.domain,
                    verdict =
                        if (onlyRedirectEvidence) {
                            stringResolver.getString(R.string.diagnostics_probe_redirect_suspicious)
                        } else {
                            result.verdict.displayLabel(stringResolver)
                        },
                    resolvedIps =
                        result.resolvedIps.joinToString().ifBlank {
                            stringResolver.getString(R.string.diagnostics_value_unresolved)
                        },
                    tls13 = result.tls13.displayLabel(stringResolver),
                    tls12 = result.tls12.displayLabel(stringResolver),
                    http = result.http.displayLabel(stringResolver),
                    tone = if (onlyRedirectEvidence) DiagnosticsTone.Warning else result.verdict.tone(),
                )
            }.toPersistentList(),
    )
}

internal fun CompressionProbeRunResult.toUiModel(
    stringResolver: StringResolver,
): DiagnosticsCompressionProbeToolUiModel {
    val okCount = results.values.count { result -> result.verdict == CompressionProbeVerdict.OK }
    val naValue = stringResolver.getString(R.string.diagnostics_value_na)
    return DiagnosticsCompressionProbeToolUiModel(
        state = DiagnosticsCompressionProbeState.Complete,
        targetUrl = targetUrl,
        summary =
            stringResolver.getQuantityString(
                R.plurals.diagnostics_compression_complete,
                results.size,
                okCount,
                results.size,
                targetUrl,
            ),
        includeZstd = includeZstd,
        metrics =
            listOf(
                DiagnosticsMetricUiModel(
                    stringResolver.getString(R.string.diagnostics_compression_metric_target),
                    targetUrl,
                    DiagnosticsTone.Info,
                ),
                DiagnosticsMetricUiModel(
                    stringResolver.getString(R.string.diagnostics_compression_metric_usable),
                    okCount.toString(),
                    countTone(results.size - okCount),
                ),
                DiagnosticsMetricUiModel(
                    stringResolver.getString(R.string.diagnostics_compression_metric_zstd),
                    stringResolver.getString(
                        if (includeZstd) R.string.diagnostics_value_enabled else R.string.diagnostics_value_off,
                    ),
                    DiagnosticsTone.Neutral,
                ),
            ).toPersistentList(),
        rows =
            CompressionCodec.entries
                .map { codec ->
                    val result = results.getValue(codec)
                    DiagnosticsCompressionCodecUiModel(
                        codec = codec.name.lowercase(Locale.US),
                        verdict = result.verdict.displayLabel(stringResolver),
                        compressedBytes = result.compressedBytes?.toString() ?: naValue,
                        decompressedBytes = result.decompressedBytes?.toString() ?: naValue,
                        tone = result.verdict.tone(),
                    )
                }.toPersistentList(),
    )
}

internal fun List<Tcp16ProbeResult>.toTcp16UiModel(
    stringResolver: StringResolver,
): DiagnosticsTcp16FatHeaderToolUiModel {
    val detected = count { result -> result.verdict == Tcp16Verdict.PADDED_TRAIN_INTERRUPTED }
    val invalid = count { result -> result.verdict == Tcp16Verdict.INVALID_RECONNECTED }
    val complete = count { it.verdict == Tcp16Verdict.OK }
    return DiagnosticsTcp16FatHeaderToolUiModel(
        state = DiagnosticsTcp16FatHeaderState.Complete,
        summary = stringResolver.getString(R.string.diagnostics_dpi_suite_tcp16_completed, complete, size),
        metrics =
            (
                listOf(
                    DiagnosticsMetricUiModel(
                        stringResolver.getString(R.string.diagnostics_tcp16_metric_targets),
                        size.toString(),
                        DiagnosticsTone.Info,
                    ),
                    DiagnosticsMetricUiModel(
                        stringResolver.getString(R.string.diagnostics_dpi_suite_train_interrupted),
                        detected.toString(),
                        countTone(detected),
                    ),
                    DiagnosticsMetricUiModel(
                        stringResolver.getString(R.string.diagnostics_tcp16_metric_single_socket_invalid),
                        invalid.toString(),
                        countTone(invalid),
                    ),
                ) + mapNotNull { result -> result.tlsClientState }.toDiagnosticsTlsMetrics(stringResolver)
            ).toPersistentList(),
        rows =
            byAsn()
                .values
                .sortedWith(compareByDescending<Tcp16AsnSummary> { summary -> summary.detected }.thenBy { it.asn })
                .map { summary -> summary.toUiModel() }
                .toPersistentList(),
        transferDetails = toTcp16DetailRows(stringResolver).toPersistentList(),
        detectedResults =
            filter { it.canCompareSni }
                .map { result ->
                    DiagnosticsTcp16DetectedTargetUiModel(
                        targetId = result.targetId,
                        asn = result.asn,
                        provider = result.provider,
                        ip = result.ip,
                    )
                }.toPersistentList(),
    )
}

private fun Tcp16AsnSummary.toUiModel(): DiagnosticsTcp16AsnUiModel {
    val warningCount = detected + dead + errors + invalidReconnected + unsupported
    return DiagnosticsTcp16AsnUiModel(
        asn = asn,
        providers = providers.joinToString(),
        checked = checked.toString(),
        detected = detected.toString(),
        dead = dead.toString(),
        errors = (errors + invalidReconnected).toString(),
        unsupported = unsupported.toString(),
        tone = countTone(warningCount),
    )
}

internal fun buildRknBlockDiagnosisUiModel(
    result: RknDiagnosisRunResult,
    stringResolver: StringResolver,
): DiagnosticsRknBlockDiagnosisToolUiModel {
    val controlResults = result.controlResults
    val testResults = result.testResults
    val aggregate = RknAggregateVerdictEngine.aggregate(controlResults, testResults)
    val blockTypes = RknAggregateVerdictEngine.blockTypes(testResults)
    val flagged = testResults.count { result -> result.verdict != RknVerdict.OK }
    val controlGroup = stringResolver.getString(R.string.diagnostics_rkn_group_control)
    val testGroup = stringResolver.getString(R.string.diagnostics_rkn_group_test)
    val rows =
        controlResults.map { result -> result.toUiModel(controlGroup, stringResolver) } +
            testResults.map { result -> result.toUiModel(testGroup, stringResolver) }
    return DiagnosticsRknBlockDiagnosisToolUiModel(
        state = DiagnosticsRknBlockDiagnosisState.Complete,
        headline = aggregate.localizedHeadline(stringResolver),
        confidenceNote = aggregate.localizedConfidenceNote(stringResolver),
        summary =
            stringResolver.getString(
                R.string.diagnostics_rkn_complete,
                controlResults.size,
                testResults.size,
            ),
        fetchSelfInfoEnabled = result.fetchSelfInfoEnabled,
        selfInfoPrivacyOverridden = result.selfInfoPrivacyOverridden,
        selfInfo = result.selfInfo?.toUiModel(stringResolver),
        metrics =
            (
                listOf(
                    DiagnosticsMetricUiModel(controlGroup, controlResults.size.toString(), DiagnosticsTone.Info),
                    DiagnosticsMetricUiModel(testGroup, testResults.size.toString(), DiagnosticsTone.Info),
                    DiagnosticsMetricUiModel(
                        stringResolver.getString(R.string.diagnostics_rkn_metric_flagged),
                        flagged.toString(),
                        countTone(flagged),
                    ),
                ) +
                    (controlResults + testResults)
                        .mapNotNull { item -> item.tlsClientState }
                        .toDiagnosticsTlsMetrics(stringResolver)
            ).toPersistentList(),
        blockTypes =
            blockTypes
                .map { (verdict, count) ->
                    val label = RknVerdictLabel.format(verdict, RknConfidence.HIGH)
                    DiagnosticsRknBlockTypeUiModel(
                        label = "${label.symbol} ${verdict.localizedLabel(RknConfidence.HIGH, stringResolver)}",
                        count = count,
                        tone = label.color.toDiagnosticsTone(),
                    )
                }.toPersistentList(),
        rows = rows.toPersistentList(),
    )
}

private fun SelfInfoResult.toUiModel(stringResolver: StringResolver): DiagnosticsRknSelfInfoUiModel =
    DiagnosticsRknSelfInfoUiModel(
        maskedIp = SelfInfoFetcher.maskIpForDisplay(ip),
        provider =
            listOfNotNull(asn, org).joinToString(" ").ifBlank {
                stringResolver.getString(R.string.diagnostics_rkn_unknown_isp)
            },
        asn = asn,
        org = org,
        location = listOfNotNull(city, region, country).joinToString(", ").ifBlank { null },
        source = source,
    )

internal fun List<RknTarget>.toProbeTargets(): List<RknProbeTarget> =
    map { target -> RknProbeTarget(name = target.name, url = target.url) }

private fun RknCheckResult.toUiModel(
    group: String,
    strings: StringResolver,
): DiagnosticsRknTargetUiModel {
    val label = RknVerdictLabel.format(verdict, confidence)
    return DiagnosticsRknTargetUiModel(
        group = group,
        name = name,
        verdict = "${label.symbol} ${verdict.localizedLabel(confidence, strings)}",
        notes = notes.ifEmpty { listOfNotNull(dnsError, tcpError, tlsError, httpError) }.joinToString("; "),
        tone = label.color.toDiagnosticsTone(),
    )
}

private fun RknVerdictColorToken.toDiagnosticsTone(): DiagnosticsTone =
    when (this) {
        RknVerdictColorToken.POSITIVE -> DiagnosticsTone.Positive
        RknVerdictColorToken.WARNING -> DiagnosticsTone.Warning
        RknVerdictColorToken.ERROR -> DiagnosticsTone.Negative
        RknVerdictColorToken.MUTED -> DiagnosticsTone.Neutral
    }

private fun List<DiagnosticsTlsClientState>.toDiagnosticsTlsMetrics(
    stringResolver: StringResolver,
): List<DiagnosticsMetricUiModel> {
    val state = firstOrNull() ?: return emptyList()
    val mode =
        when {
            state.nativeOwnedTlsAvailable -> stringResolver.getString(R.string.diagnostics_tls_mode_native_owned)
            state.fallbackActive -> stringResolver.getString(R.string.diagnostics_tls_mode_android_fallback)
            else -> stringResolver.getString(R.string.diagnostics_tls_mode_default)
        }
    val tone =
        when {
            state.fallbackActive -> DiagnosticsTone.Warning
            state.nativeOwnedTlsAvailable -> DiagnosticsTone.Positive
            else -> DiagnosticsTone.Neutral
        }
    return buildList {
        state.profileId?.let { profile ->
            add(
                DiagnosticsMetricUiModel(
                    stringResolver.getString(R.string.diagnostics_tls_metric_profile),
                    profile,
                    DiagnosticsTone.Info,
                ),
            )
        }
        add(
            DiagnosticsMetricUiModel(
                stringResolver.getString(R.string.diagnostics_tls_metric_mode),
                mode,
                tone,
            ),
        )
    }
}

private fun countTone(count: Int): DiagnosticsTone =
    if (count == 0) {
        DiagnosticsTone.Positive
    } else {
        DiagnosticsTone.Warning
    }

private fun DomainVerdict.tone(): DiagnosticsTone =
    when (this) {
        DomainVerdict.OK -> DiagnosticsTone.Positive

        DomainVerdict.DNS_FAIL,
        DomainVerdict.FAKE_IP,
        -> DiagnosticsTone.Neutral

        DomainVerdict.BLOCKED,
        DomainVerdict.TLS_VERSION_BLOCK,
        DomainVerdict.ISP_PAGE,
        DomainVerdict.TCP16_BAND,
        DomainVerdict.UNREACHABLE,
        -> DiagnosticsTone.Warning
    }

private fun CompressionProbeVerdict.tone(): DiagnosticsTone =
    when (this) {
        CompressionProbeVerdict.OK -> DiagnosticsTone.Positive

        CompressionProbeVerdict.NOT_SUPPORTED -> DiagnosticsTone.Neutral

        CompressionProbeVerdict.EOF_BEFORE_MIN,
        CompressionProbeVerdict.TIMEOUT,
        CompressionProbeVerdict.CONN_ERR,
        CompressionProbeVerdict.INTERNAL_ERR,
        -> DiagnosticsTone.Warning
    }

private fun DnsServerResult.responseGroups(strings: StringResolver): List<DiagnosticsContextGroupUiModel> {
    val source =
        if (type ==
            DnsServerType.UDP
        ) {
            R.string.diagnostics_dns_source_udp
        } else {
            R.string.diagnostics_dns_source_doh_wire
        }
    if (responses.isEmpty()) return listOf(dnsResponseGroup(strings, source, null))
    return responses.map { (domain, response) ->
        dnsResponseGroup(strings, source, response).let { it.copy(title = "${it.title} · $domain") }
    }
}

private fun DnsServerType.label(strings: StringResolver): String =
    when (this) {
        DnsServerType.UDP -> strings.getString(R.string.dns_mode_plain)
        DnsServerType.DOH_WIRE -> strings.getString(R.string.dns_protocol_doh)
    }
