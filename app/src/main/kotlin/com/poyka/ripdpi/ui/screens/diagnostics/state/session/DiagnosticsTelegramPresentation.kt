package com.poyka.ripdpi.ui.screens.diagnostics.state.session

import androidx.annotation.StringRes
import com.poyka.ripdpi.R
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.platform.locale.BitsPerByte
import com.poyka.ripdpi.platform.locale.speedLabel
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsUiFactorySupport
import com.poyka.ripdpi.ui.feature.diagnostics.formatBytes

/** Known Telegram captions. Unknown evidence values keep their original text. */
@StringRes
internal fun telegramStatusLabelRes(status: String): Int? =
    when (status) {
        "ok" -> R.string.diagnostics_telegram_status_ok

        "slow" -> R.string.diagnostics_telegram_status_slow

        "stalled" -> R.string.diagnostics_telegram_status_stalled

        "blocked" -> R.string.diagnostics_telegram_status_blocked

        "partial" -> R.string.diagnostics_telegram_status_partial

        "error" -> R.string.diagnostics_telegram_status_error

        "cancelled" -> R.string.diagnostics_telegram_status_cancelled

        "deadline_exceeded" -> R.string.diagnostics_telegram_status_deadline_exceeded

        "unknown" -> R.string.diagnostics_telegram_status_unknown

        "not_run", "capability_skipped" -> R.string.diagnostics_matrix_stage_not_run

        "unreachable", "fail" -> R.string.diagnostics_telegram_status_unreachable

        "invalid_target",
        "subprotocol_not_negotiated",
        "upgrade_rejected",
        "upgrade_failed",
        -> R.string.diagnostics_telegram_status_error

        else -> null
    }

internal fun StringResolver.knownTelegramErrorLabel(error: String): String? {
    val code = error.removePrefix("probe_aborted:")
    val httpStatus = code.removePrefix("http_status_").takeIf { it != code }?.toIntOrNull()
    return if (httpStatus != null) {
        getString(R.string.diagnostics_stages_http_status, httpStatus)
    } else {
        telegramErrorLabelRes(code)?.let(::getString)
    }
}

@StringRes
private fun telegramErrorLabelRes(code: String): Int? =
    when (code) {
        "stalled" -> R.string.diagnostics_telegram_status_stalled

        "cancelled" -> R.string.diagnostics_telegram_status_cancelled

        "deadline_exceeded", "scan_deadline_exceeded" -> R.string.diagnostics_telegram_status_deadline_exceeded

        "transfer_timeout" -> R.string.diagnostics_ip_timeout

        "http_read",
        "http_write",
        "socket_timeout_setup",
        "socket_watchdog_setup",
        -> R.string.diagnostics_dns_transport_error

        "certificate_verification_failed" -> R.string.diagnostics_replay_error_tls_handshake_failed

        "invalid_framing",
        "unexpected_content_type",
        "response_too_large",
        "invalid_png_header",
        "incomplete_png",
        "empty_response_body",
        -> R.string.diagnostics_pt_status_invalid_response

        "invalid_media_url",
        "empty_upload",
        "invalid_upload_limits",
        "invalid_upload_host",
        "invalid_transfer_limits",
        -> R.string.routing_protection_failure_unexpected

        else -> null
    }

internal fun StringResolver.telegramErrorLabel(error: String): String =
    knownTelegramErrorLabel(error) ?: getString(R.string.diagnostics_field_unknown)

internal data class TelegramDcPresentation(
    val label: String,
    val status: String,
    val connectMs: Long?,
    val endpointOrPorts: String?,
    val path: String?,
    val route: String?,
    val failureStage: String?,
)

internal fun parseTelegramDcResult(value: String): TelegramDcPresentation? {
    val parts = value.split(':', limit = 4)
    val label = parts.first()
    if (label.isEmpty() || label == "dc_probe_aborted") return null
    val status =
        when (val token = parts.getOrNull(1)) {
            "reachable=true" -> "ok"
            "reachable=false" -> "unreachable"
            null -> "unknown"
            else -> token
        }
    val connectMs =
        parts
            .getOrNull(2)
            ?.removePrefix("medianRttMs=")
            ?.removeSuffix("ms")
            ?.toLongOrNull()
    val details = parts.getOrNull(DcDetailsIndex)
    val fields =
        details
            ?.split(';')
            ?.associate { field ->
                field.substringBefore('=') to field.substringAfter('=', "")
            }.orEmpty()
    val endpointOrPorts =
        (fields["address"] ?: fields["ports"] ?: details?.takeUnless { '=' in it })?.takeIf(String::isNotEmpty)
    return TelegramDcPresentation(
        label = label,
        status = status,
        connectMs = connectMs,
        endpointOrPorts = endpointOrPorts,
        path = fields["path"],
        route = fields["route"],
        failureStage = fields["stage"],
    )
}

internal fun StringResolver.telegramDcPathDetails(dc: TelegramDcPresentation): List<String> =
    listOfNotNull(
        dc.connectMs?.let { getString(R.string.diagnostics_metric_dns_latency_format, it) },
        telegramRouteCaption(dc.path, dc.route),
        telegramFailureStageCaption(dc.failureStage),
    )

internal fun StringResolver.telegramWebSocketDetails(details: Map<String, String>): List<String> =
    listOfNotNull(
        details["wsTunnelOpenMs"]?.toLongOrNull()?.let {
            getString(
                R.string.diagnostics_metric_dns_latency_format,
                it,
            )
        },
        telegramRouteCaption(details["wsTunnelPath"]),
    )

private fun StringResolver.telegramRouteCaption(
    path: String?,
    route: String? = null,
): String {
    val label =
        when (path) {
            "direct" -> {
                getString(R.string.status_connection_path_direct)
            }

            "direct_route_experiment" -> {
                getString(
                    when (route) {
                        "stable" -> R.string.diagnostics_telegram_route_stable
                        "diversity" -> R.string.diagnostics_telegram_route_diversity
                        else -> R.string.diagnostics_telegram_route_experiment
                    },
                )
            }

            "socks5" -> {
                "SOCKS5"
            }

            else -> {
                getString(R.string.diagnostics_field_unknown)
            }
        }
    return getString(R.string.diagnostics_telegram_route_format, label)
}

private fun StringResolver.telegramFailureStageCaption(stage: String?): String? {
    val label =
        when (stage) {
            "dns_resolution" -> R.string.diagnostics_stages_dns
            "tcp_connect" -> R.string.diagnostics_stages_tcp
            "socks5_negotiation" -> R.string.diagnostics_telegram_socks5_negotiation
            else -> return null
        }
    return getString(R.string.diagnostics_matrix_failure_stage, getString(label))
}

private const val DcDetailsIndex = 3

internal fun DiagnosticsUiFactorySupport.telegramShareLines(result: ProbeResult): List<String> =
    buildList {
        val details = result.details.associate { it.key to it.value }
        val verdict = details["verdict"] ?: result.outcome
        val label = telegramStatusLabelRes(verdict)?.let { context.getString(it) } ?: verdict
        add(context.getString(R.string.diagnostics_share_telegram_format, label))
        val downloadStatus = details["downloadStatus"]
        val uploadStatus = details["uploadStatus"]
        if (downloadStatus != null) {
            val name = context.getString(R.string.diagnostics_telegram_download)
            val status = telegramStatusLabelRes(downloadStatus)?.let { context.getString(it) } ?: downloadStatus
            add("$name · $status")
        }
        details["downloadAvgBps"]?.toLongOrNull()?.let { bps ->
            add(
                context.getString(
                    R.string.diagnostics_share_download_format,
                    context.speedLabel(bps * BitsPerByte),
                    formatBytes(details["downloadBytes"]?.toLongOrNull() ?: 0),
                ),
            )
        }
        if (uploadStatus != null) {
            val name = context.getString(R.string.diagnostics_telegram_upload)
            val status = telegramStatusLabelRes(uploadStatus)?.let { context.getString(it) } ?: uploadStatus
            add("$name · $status")
        }
        details["uploadAvgBps"]?.toLongOrNull()?.let { bps ->
            add(
                context.getString(
                    R.string.diagnostics_share_upload_format,
                    context.speedLabel(bps * BitsPerByte),
                    formatBytes(details["uploadBytes"]?.toLongOrNull() ?: 0),
                ),
            )
        }
        addAll(telegramConnectivityShareLines(details))
        details["dcResults"]?.split('|')?.mapNotNull(::parseTelegramDcResult)?.forEach { dc ->
            val status = telegramStatusLabelRes(dc.status)?.let { context.getString(it) } ?: dc.status
            add(
                (
                    listOfNotNull(
                        dc.label,
                        dc.endpointOrPorts,
                        status,
                    ) + context.telegramDcPathDetails(dc)
                ).joinToString(" · "),
            )
        }
        add(telegramWebSocketShareLine(details))
    }

private fun DiagnosticsUiFactorySupport.telegramConnectivityShareLines(details: Map<String, String>): List<String> =
    buildList {
        val dcReachable = details["dcReachable"]?.toIntOrNull()
        val dcAttempted = details["dcTotal"]?.toIntOrNull()
        val dcPlanned = details["dcPlanned"]?.toIntOrNull()
        val connectivityLabel =
            context.getString(
                if (dcPlanned !=
                    null
                ) {
                    R.string.diagnostics_telegram_tcp_endpoints
                } else {
                    R.string.diagnostics_telegram_data_centers
                },
            )
        if (dcReachable != null && dcAttempted != null && dcAttempted > 0) {
            if (dcPlanned == null) {
                add(
                    context.getString(
                        R.string.diagnostics_share_data_centers_format,
                        dcReachable.toString(),
                        dcAttempted.toString(),
                    ),
                )
            } else {
                val counts =
                    context.getString(
                        R.string.diagnostics_telegram_reachable_format,
                        dcReachable.toString(),
                        dcAttempted.toString(),
                    )
                add("$connectivityLabel · $counts")
                if (dcPlanned > dcAttempted) {
                    add(context.getString(R.string.diagnostics_telegram_unmeasured_format, dcPlanned - dcAttempted))
                }
            }
        } else {
            add(connectivityLabel + " · " + context.getString(R.string.diagnostics_matrix_stage_not_run))
        }
    }

private fun DiagnosticsUiFactorySupport.telegramWebSocketShareLine(details: Map<String, String>): String {
    val wsStatus = details["wsTunnelStatus"] ?: "not_run"
    val wsLabel = telegramStatusLabelRes(wsStatus)?.let { context.getString(it) } ?: wsStatus
    return (
        listOf(context.getString(R.string.diagnostics_telegram_ws_handshake), wsLabel) +
            context.telegramWebSocketDetails(details)
    ).joinToString(" · ")
}
