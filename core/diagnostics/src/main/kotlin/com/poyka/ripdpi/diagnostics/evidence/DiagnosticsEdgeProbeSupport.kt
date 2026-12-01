package com.poyka.ripdpi.diagnostics.evidence

import com.poyka.ripdpi.data.network.PreferredEdgeTransportQuic
import com.poyka.ripdpi.data.network.PreferredEdgeTransportTcp
import com.poyka.ripdpi.diagnostics.model.ProbeResult

internal fun ProbeResult.detailValue(key: String): String? = details.firstOrNull { it.key == key }?.value

internal fun ProbeResult.inferEdgeHost(): String? =
    target
        .substringAfterLast(
            " · ",
            missingDelimiterValue = target,
        ).substringBefore(' ')
        .trim()
        .takeIf { it.isNotEmpty() }

internal fun ProbeResult.edgeTransportKind(): String? =
    when (probeType) {
        "strategy_quic" -> {
            PreferredEdgeTransportQuic.takeIf { edgeSuccess() }
        }

        "strategy_http", "strategy_https", "service_handshake", "service_gateway", "throughput" -> {
            PreferredEdgeTransportTcp
        }

        else -> {
            null
        }
    }

internal fun ProbeResult.edgeSuccess(): Boolean =
    when (probeType) {
        "strategy_quic" -> outcome == "quic_initial_response"
        "strategy_http" -> outcome == "http_ok" || outcome == "http_redirect"
        "strategy_https" -> outcome in setOf("tls_ok", "tls_version_split", "tls_ech_only", "tls_handshake_only")
        "service_handshake", "service_gateway", "throughput" -> !outcome.contains("unreachable", ignoreCase = true)
        else -> false
    }

internal fun ProbeResult.edgeEchCapable(): Boolean = detailValue("tlsEchAcceptance") == "accepted"
