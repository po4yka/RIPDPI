package com.poyka.ripdpi.ui.feature.diagnostics

import com.poyka.ripdpi.R
import com.poyka.ripdpi.diagnostics.dpi.ech.EchBindingAttempt
import com.poyka.ripdpi.diagnostics.dpi.ech.EchProbeResult
import com.poyka.ripdpi.diagnostics.dpi.ech.EchProbeVerdict
import com.poyka.ripdpi.diagnostics.dpi.ech.HttpsRrLookupAttempt
import com.poyka.ripdpi.diagnostics.dpi.ech.HttpsRrOutcome
import com.poyka.ripdpi.diagnostics.dpi.ech.HttpsRrSource
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDpiSuiteProbeDetailUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import com.poyka.ripdpi.ui.feature.diagnostics.network.diagnosticPeerLabel
import com.poyka.ripdpi.ui.feature.diagnostics.network.labelRes
import com.poyka.ripdpi.ui.feature.diagnostics.tools.tone

internal fun EchProbeResult.toEchDetailRow(stringResolver: StringResolver): DiagnosticsDpiSuiteProbeDetailUiModel =
    DiagnosticsDpiSuiteProbeDetailUiModel(
        label = target,
        detail =
            buildList {
                add(verdict.label(stringResolver))
                add(
                    stringResolver.getString(
                        R.string.diagnostics_dpi_suite_https_rr_format,
                        httpsRrFetched.yesNoLabel(stringResolver),
                    ),
                )
                addAll(httpsLookups.distinct().map { it.label(stringResolver) })
                if (hasMeasurement) {
                    add(
                        stringResolver.getString(
                            R.string.diagnostics_dpi_suite_negotiated_format,
                            negotiatedEch.yesNoLabel(stringResolver),
                        ),
                    )
                }
                add(latencyLabel(stringResolver))
            }.joinToString(" | "),
        tone = verdict.echTone(),
    )

internal fun EchBindingAttempt.toEchDetailRow(strings: StringResolver): DiagnosticsDpiSuiteProbeDetailUiModel =
    DiagnosticsDpiSuiteProbeDetailUiModel(
        label = diagnosticPeerLabel(endpoint.host, endpoint.port),
        detail =
            buildList {
                add(
                    strings.getString(
                        R.string.diagnostics_dpi_suite_https_rr_format,
                        strings.getString(source.labelRes()),
                    ),
                )
                add(verdict.label(strings))
                peerAddress?.let(::add)
                latencyMs?.let { add(strings.getString(R.string.diagnostics_transfer_ms, it)) }
            }.joinToString(" | "),
        tone = verdict.echTone(),
    )

private fun EchProbeVerdict.label(strings: StringResolver): String =
    strings.getString(
        when (this) {
            EchProbeVerdict.ECH_OK -> {
                R.string.diagnostics_dpi_suite_ech_ok
            }

            EchProbeVerdict.ECH_REJECTED -> {
                R.string.diagnostics_dpi_suite_ech_rejected
            }

            EchProbeVerdict.ECH_NO_CONFIG -> {
                R.string.diagnostics_dpi_suite_no_ech_config
            }

            EchProbeVerdict.ECH_LOOKUP_INCONCLUSIVE, EchProbeVerdict.ECH_HANDSHAKE_INCONCLUSIVE -> {
                R.string.diagnostics_pmtu_inconclusive
            }

            EchProbeVerdict.ECH_UNSUPPORTED_ENDPOINT -> {
                R.string.diagnostics_dpi_suite_ech_endpoint_unsupported
            }

            EchProbeVerdict.ECH_UNUSABLE_CONFIG -> {
                R.string.diagnostics_dpi_suite_ech_config_unusable
            }

            EchProbeVerdict.ECH_TIMEOUT -> {
                R.string.diagnostics_ip_timeout
            }

            EchProbeVerdict.ECH_TRANSPORT_ERROR -> {
                R.string.diagnostics_dns_transport_error
            }

            EchProbeVerdict.ECH_TLS_ERROR -> {
                R.string.diagnostics_replay_error_tls_handshake_failed
            }

            EchProbeVerdict.ECH_CERTIFICATE_ERROR -> {
                R.string.diagnostics_dpi_suite_ech_certificate_failure
            }

            EchProbeVerdict.ECH_BRIDGE_UNAVAILABLE -> {
                R.string.diagnostics_ip_unsupported
            }
        },
    )

private fun HttpsRrSource.labelRes(): Int =
    when (this) {
        HttpsRrSource.DOH -> R.string.diagnostics_dns_source_doh_wire
        HttpsRrSource.SYSTEM -> R.string.diagnostics_stages_lane_dns_system
    }

private fun HttpsRrLookupAttempt.label(stringResolver: StringResolver): String {
    val sourceLabel = source.labelRes()
    val outcomeLabel =
        when (outcome) {
            HttpsRrOutcome.ANSWER -> R.string.diagnostics_cidr_whitelist_status_ok

            HttpsRrOutcome.NODATA -> R.string.diagnostics_dns_nodata

            HttpsRrOutcome.NXDOMAIN -> R.string.diagnostics_dns_nxdomain

            HttpsRrOutcome.DNS_ERROR -> R.string.diagnostics_dns_other_rcode

            HttpsRrOutcome.TRUNCATED -> R.string.diagnostics_dns_truncated

            HttpsRrOutcome.MALFORMED -> R.string.diagnostics_dns_malformed

            HttpsRrOutcome.TIMEOUT -> R.string.diagnostics_dns_timeout

            HttpsRrOutcome.TRANSPORT_ERROR, HttpsRrOutcome.HTTP_ERROR -> R.string.diagnostics_dns_transport_error

            HttpsRrOutcome.PLATFORM_UNSUPPORTED -> R.string.diagnostics_ip_unsupported

            HttpsRrOutcome.NOT_OBSERVED,
            HttpsRrOutcome.ALIAS_LIMIT,
            HttpsRrOutcome.SERVICE_UNAVAILABLE,
            -> R.string.diagnostics_dns_missing
        }
    val detail =
        when (outcome) {
            HttpsRrOutcome.HTTP_ERROR -> " (HTTP $httpStatus)"
            HttpsRrOutcome.DNS_ERROR -> " (RCODE $rcode)"
            else -> ""
        }
    return "${stringResolver.getString(sourceLabel)}: ${stringResolver.getString(outcomeLabel)}$detail"
}

private fun Boolean.yesNoLabel(stringResolver: StringResolver): String =
    if (this) {
        stringResolver.getString(
            R.string.diagnostics_dpi_suite_yes,
        )
    } else {
        stringResolver.getString(R.string.diagnostics_dpi_suite_no)
    }

private fun EchProbeResult.latencyLabel(stringResolver: StringResolver): String =
    tlsLatencyMs
        ?.let { latency -> stringResolver.getString(R.string.diagnostics_transfer_ms, latency) }
        ?: stringResolver.getString(R.string.diagnostics_dpi_suite_no_latency)

private fun EchProbeVerdict.echTone(): DiagnosticsTone =
    when (this) {
        EchProbeVerdict.ECH_OK -> DiagnosticsTone.Positive

        EchProbeVerdict.ECH_NO_CONFIG,
        EchProbeVerdict.ECH_LOOKUP_INCONCLUSIVE,
        EchProbeVerdict.ECH_HANDSHAKE_INCONCLUSIVE,
        EchProbeVerdict.ECH_BRIDGE_UNAVAILABLE,
        EchProbeVerdict.ECH_UNSUPPORTED_ENDPOINT,
        EchProbeVerdict.ECH_UNUSABLE_CONFIG,
        -> DiagnosticsTone.Neutral

        EchProbeVerdict.ECH_REJECTED,
        EchProbeVerdict.ECH_TIMEOUT,
        EchProbeVerdict.ECH_TRANSPORT_ERROR,
        EchProbeVerdict.ECH_TLS_ERROR,
        EchProbeVerdict.ECH_CERTIFICATE_ERROR,
        -> DiagnosticsTone.Warning
    }
