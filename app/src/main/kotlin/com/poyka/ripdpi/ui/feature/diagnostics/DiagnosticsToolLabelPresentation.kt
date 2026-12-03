package com.poyka.ripdpi.ui.feature.diagnostics

import com.poyka.ripdpi.R
import com.poyka.ripdpi.core.detection.dpi.DpiProbeError
import com.poyka.ripdpi.diagnostics.dpi.reach.AttemptResult
import com.poyka.ripdpi.diagnostics.dpi.reach.AttemptStatus
import com.poyka.ripdpi.diagnostics.dpi.reach.CompressionProbeVerdict
import com.poyka.ripdpi.diagnostics.dpi.reach.DomainReachabilityResult
import com.poyka.ripdpi.diagnostics.dpi.reach.DomainVerdict
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDpiSuiteProbeDetailUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import com.poyka.ripdpi.ui.feature.diagnostics.network.withTransferEvidence
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun DomainVerdict.displayLabel(strings: StringResolver): String =
    strings.getString(
        when (this) {
            DomainVerdict.OK -> R.string.diagnostics_probe_ok
            DomainVerdict.BLOCKED -> R.string.diagnostics_dpi_suite_blocked
            DomainVerdict.TLS_VERSION_BLOCK -> R.string.diagnostics_probe_tls_version_block
            DomainVerdict.ISP_PAGE -> R.string.diagnostics_probe_isp_page
            DomainVerdict.TCP16_BAND -> R.string.diagnostics_probe_tcp16_band
            DomainVerdict.DNS_FAIL -> R.string.diagnostics_error_dns_failure
            DomainVerdict.UNREACHABLE -> R.string.diagnostics_probe_unreachable
            DomainVerdict.FAKE_IP -> R.string.diagnostics_probe_fake_ip
        },
    )

internal fun CompressionProbeVerdict.displayLabel(strings: StringResolver): String =
    strings.getString(
        when (this) {
            CompressionProbeVerdict.OK -> R.string.diagnostics_probe_ok
            CompressionProbeVerdict.NOT_SUPPORTED -> R.string.diagnostics_compression_not_supported
            CompressionProbeVerdict.EOF_BEFORE_MIN -> R.string.diagnostics_compression_eof_before_min
            CompressionProbeVerdict.TIMEOUT -> R.string.diagnostics_value_timeout
            CompressionProbeVerdict.CONN_ERR -> R.string.diagnostics_compression_connection_error
            CompressionProbeVerdict.INTERNAL_ERR -> R.string.diagnostics_compression_internal_error
        },
    )

internal fun AttemptResult.displayLabel(strings: StringResolver): String =
    buildList {
        add(status.displayLabel(strings))
        statusCode?.let { code -> add(code.toString()) }
        if (status == AttemptStatus.REDIR_SUSPICIOUS || status == AttemptStatus.ISP_PAGE) {
            val location = if (detail.startsWith("//")) "https:$detail" else detail
            location.toHttpUrlOrNull()?.host?.let(::add)
            if (dnsStubCandidate) add(strings.getString(R.string.diagnostics_blockpage_dns_candidate))
            blockpageFingerprint?.let { add(strings.getString(R.string.diagnostics_blockpage_signature, it)) }
        }
        error?.let { error -> add(error.displayLabel(strings)) }
    }.joinToString(" · ").withTransferEvidence(transfer, confirmation, strings)

internal fun DomainReachabilityResult.attemptDetails(
    strings: StringResolver,
): List<DiagnosticsDpiSuiteProbeDetailUiModel> =
    listOf(
        R.string.diagnostics_stages_lane_tls13 to tls13,
        R.string.diagnostics_stages_lane_tls12 to tls12,
        R.string.diagnostics_stages_lane_http to http,
    ).mapNotNull { (lane, attempt) ->
        val tone =
            when (attempt.status) {
                AttemptStatus.ISP_PAGE -> {
                    DiagnosticsTone.Negative
                }

                AttemptStatus.REDIR_SUSPICIOUS -> {
                    DiagnosticsTone.Warning
                }

                else -> {
                    if (attempt.transfer == null && attempt.confirmation == null) return@mapNotNull null
                    if (attempt.status == AttemptStatus.OK) DiagnosticsTone.Neutral else DiagnosticsTone.Warning
                }
            }
        DiagnosticsDpiSuiteProbeDetailUiModel(
            label = "$domain · ${strings.getString(lane)}",
            detail = attempt.displayLabel(strings),
            tone = tone,
        )
    }

private fun AttemptStatus.displayLabel(strings: StringResolver): String =
    strings.getString(
        when (this) {
            AttemptStatus.OK -> R.string.diagnostics_probe_ok
            AttemptStatus.NOT_COVERED -> R.string.diagnostics_matrix_inconclusive
            AttemptStatus.BLOCKED -> R.string.diagnostics_dpi_suite_blocked
            AttemptStatus.REDIR_OK -> R.string.diagnostics_probe_redirect_ok
            AttemptStatus.REDIR_SUSPICIOUS -> R.string.diagnostics_probe_redirect_suspicious
            AttemptStatus.ISP_PAGE -> R.string.diagnostics_probe_isp_page
            AttemptStatus.FAKE_IP -> R.string.diagnostics_probe_fake_ip
            AttemptStatus.TCP16_BAND_TIMEOUT -> R.string.diagnostics_probe_tcp16_band_timeout
            AttemptStatus.ERROR -> R.string.diagnostics_probe_error
        },
    )

private fun DpiProbeError.displayLabel(strings: StringResolver): String =
    strings.getString(
        when (this) {
            DpiProbeError.TlsSpoof -> R.string.diagnostics_probe_error_tls_spoof
            DpiProbeError.TlsAlertSni -> R.string.diagnostics_probe_error_tls_alert_sni
            DpiProbeError.TlsAlertHandshake -> R.string.diagnostics_probe_error_tls_alert_handshake
            DpiProbeError.TlsBlockVersion -> R.string.diagnostics_probe_tls_version_block
            DpiProbeError.TlsRst -> R.string.diagnostics_probe_error_tls_rst
            DpiProbeError.TlsEof -> R.string.diagnostics_probe_error_tls_eof
            DpiProbeError.TlsDrop -> R.string.diagnostics_probe_error_tls_drop
            DpiProbeError.TlsMitm -> R.string.diagnostics_probe_error_tls_mitm
            DpiProbeError.SynDrop -> R.string.diagnostics_probe_error_syn_drop
            DpiProbeError.TcpRst -> R.string.diagnostics_probe_error_tcp_rst
            DpiProbeError.TlsRstTls -> R.string.diagnostics_probe_error_tls_rst_tls
            DpiProbeError.TcpAbort -> R.string.diagnostics_probe_error_tcp_abort
            DpiProbeError.DnsFail -> R.string.diagnostics_error_dns_failure
            DpiProbeError.Refused -> R.string.diagnostics_probe_error_refused
            DpiProbeError.NetUnreach -> R.string.diagnostics_probe_error_net_unreach
            DpiProbeError.HostUnreach -> R.string.diagnostics_probe_error_host_unreach
            DpiProbeError.Unknown -> R.string.diagnostics_probe_error_unknown
        },
    )
