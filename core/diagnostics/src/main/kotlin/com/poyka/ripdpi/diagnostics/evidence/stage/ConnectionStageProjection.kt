package com.poyka.ripdpi.diagnostics.evidence.stage

import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.probe.ConnectionLaneKind
import com.poyka.ripdpi.diagnostics.model.probe.ConnectionStageScale
import com.poyka.ripdpi.diagnostics.model.probe.TransferProgress
import com.poyka.ripdpi.diagnostics.model.probe.parseTransferEvidence
import com.poyka.ripdpi.diagnostics.model.probe.validatedTransferProgress

fun ProbeResult.toConnectionStageScale(): ConnectionStageScale? {
    val evidence = ConnectionStageEvidence(details)
    val lanes =
        when (probeType) {
            "http3" -> {
                listOf(http3ConnectionLane(details))
            }

            "ip_family" -> {
                listOf(ipFamilyConnectionLane(details))
            }

            "selective_availability" -> {
                listOf(matrixConnectionLane(evidence, outcome))
            }

            "throughput_window" -> {
                transferConnectionLanes(evidence, parseTransferEvidence(details))
            }

            "domain_reachability" -> {
                tlsConnectionLanes(evidence) + httpConnectionLane(evidence, "httpStatus")
            }

            "strategy_https" -> {
                tlsConnectionLanes(evidence)
            }

            "strategy_http" -> {
                listOf(httpConnectionLane(evidence, "status", outcome = outcome))
            }

            "quic_reachability", "strategy_quic" -> {
                listOf(
                    quicConnectionLane(evidence["status"] ?: outcome, evidence.duration("latencyMs")),
                )
            }

            "dns_integrity" -> {
                dnsConnectionLanes(evidence)
            }

            "tcp_fat_header" -> {
                listOf(tcpConnectionLane(evidence))
            }

            "service_reachability" -> {
                serviceConnectionLanes(evidence)
            }

            "circumvention_reachability" -> {
                circumventionConnectionLanes(evidence)
            }

            else -> {
                return null
            }
        }
    return ConnectionStageScale(lanes)
}

fun TransferProgress.toConnectionStageScale(): ConnectionStageScale =
    ConnectionStageScale(
        listOf(
            validatedTransferProgress()?.measurement?.let { transferConnectionLane(it) }
                ?: connectionLane(ConnectionLaneKind.TRANSFER, emptyList()),
        ),
    )
