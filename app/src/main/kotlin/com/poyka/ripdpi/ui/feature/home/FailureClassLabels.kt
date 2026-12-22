package com.poyka.ripdpi.ui.feature.home

import androidx.annotation.StringRes
import com.poyka.ripdpi.R

private val networkFailureClassLabels =
    mapOf(
        "tcp_reset" to R.string.diagnostics_dpi_failure_tcp_reset,
        "reset_abort" to R.string.routing_protection_failure_reset,
        "silent_drop" to R.string.diagnostics_dpi_failure_silent_drop,
        "tls_alert" to R.string.diagnostics_dpi_failure_tls_alert,
        "tls_handshake_failure" to R.string.diagnostics_dpi_failure_tls_handshake_failure,
        "tls_interference" to R.string.routing_protection_failure_tls,
        "http_blockpage" to R.string.diagnostics_dpi_failure_http_blockpage,
        "quic_breakage" to R.string.diagnostics_dpi_failure_quic_breakage,
        "connection_freeze" to R.string.diagnostics_dpi_failure_connection_freeze,
        "redirect" to R.string.diagnostics_dpi_failure_redirect,
        "connect_failure" to R.string.diagnostics_telegram_status_unreachable,
        "dns_tampering" to R.string.diagnostics_replay_error_dns_tampered,
        "dns_resolution_failure" to R.string.diagnostics_error_dns_failure,
        "timeout" to R.string.diagnostics_value_timeout,
        "dns_interference" to R.string.routing_protection_failure_dns,
    )

@StringRes
internal fun failureClassLabelRes(raw: String): Int =
    networkFailureClassLabels[raw] ?: serviceFailureClassLabels[raw] ?: R.string.diagnostics_field_unknown
