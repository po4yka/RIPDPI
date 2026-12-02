package com.poyka.ripdpi.diagnostics.evidence

import com.poyka.ripdpi.diagnostics.evidence.path.bucketHttp3
import com.poyka.ripdpi.diagnostics.evidence.path.bucketIpFamily
import com.poyka.ripdpi.diagnostics.evidence.path.bucketPmtu
import com.poyka.ripdpi.diagnostics.evidence.selective.bucketSelectiveMatrix
import com.poyka.ripdpi.diagnostics.model.DiagnosticsOutcomeBucket
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.probe.QuicVersionMatrixProbeTypes
import com.poyka.ripdpi.diagnostics.model.probe.bucketQuicVersionMatrix
import com.poyka.ripdpi.diagnostics.model.probe.tls.TlsHopComparisonProbeType
import com.poyka.ripdpi.diagnostics.model.probe.tls.bucketTlsHopComparison

enum class DiagnosticsOutcomeTone {
    Positive,
    Warning,
    Negative,
    Neutral,
}

enum class DiagnosticsAttentionKind {
    NetworkRisk,
    ProbeArtifact,
}

data class DiagnosticsOutcomeClassification(
    val bucket: DiagnosticsOutcomeBucket,
    val uiTone: DiagnosticsOutcomeTone,
    val eventLevel: String,
    val healthyEnoughForSummary: Boolean,
    val attentionKind: DiagnosticsAttentionKind? = null,
)

object DiagnosticsOutcomeTaxonomy {
    fun classifyProbeOutcome(
        probeType: String,
        pathMode: ScanPathMode,
        outcome: String,
    ): DiagnosticsOutcomeClassification {
        val bucket = bucketForProbeOutcome(probeType = probeType, pathMode = pathMode, outcome = outcome)
        return DiagnosticsOutcomeClassification(
            bucket = bucket,
            uiTone = bucket.uiTone(),
            eventLevel = eventLevelOverride(probeType, outcome) ?: bucket.eventLevel(),
            healthyEnoughForSummary = bucket == DiagnosticsOutcomeBucket.Healthy,
            attentionKind = attentionKindForProbeOutcome(probeType = probeType, outcome = outcome, bucket = bucket),
        )
    }

    fun classifyProbeResult(
        pathMode: ScanPathMode,
        result: ProbeResult,
        reportResults: List<ProbeResult>,
    ): DiagnosticsOutcomeClassification {
        val base =
            classifyProbeOutcome(
                probeType = result.probeType,
                pathMode = pathMode,
                outcome = result.outcome,
            )
        return when {
            result.isContextualCdnDnsVariance(reportResults) -> {
                base.copy(
                    bucket = DiagnosticsOutcomeBucket.Healthy,
                    uiTone = DiagnosticsOutcomeTone.Positive,
                    eventLevel = "info",
                    healthyEnoughForSummary = true,
                    attentionKind = null,
                )
            }

            result.isTlsOkWithHttpFetchArtifact() -> {
                base.copy(attentionKind = DiagnosticsAttentionKind.ProbeArtifact)
            }

            result.isHttpUnreachableWithSuccessfulTls(reportResults) -> {
                base.copy(
                    bucket = DiagnosticsOutcomeBucket.Attention,
                    uiTone = DiagnosticsOutcomeTone.Warning,
                    eventLevel = "warn",
                    healthyEnoughForSummary = false,
                    attentionKind = DiagnosticsAttentionKind.ProbeArtifact,
                )
            }

            else -> {
                base
            }
        }
    }

    fun aggregateBucket(
        pathMode: ScanPathMode,
        results: List<ProbeResult>,
    ): DiagnosticsOutcomeBucket? {
        if (results.isEmpty()) {
            return null
        }
        val buckets =
            results.map { result ->
                classifyProbeResult(
                    pathMode = pathMode,
                    result = result,
                    reportResults = results,
                ).bucket
            }
        return when {
            buckets.any { it == DiagnosticsOutcomeBucket.Failed } -> DiagnosticsOutcomeBucket.Failed
            buckets.any { it == DiagnosticsOutcomeBucket.Attention } -> DiagnosticsOutcomeBucket.Attention
            results.hasOnlyUdpTransientArtifactsOutsideHealthyResults(pathMode) -> DiagnosticsOutcomeBucket.Healthy
            buckets.any { it == DiagnosticsOutcomeBucket.Inconclusive } -> DiagnosticsOutcomeBucket.Inconclusive
            else -> DiagnosticsOutcomeBucket.Healthy
        }
    }
}

private fun bucketForProbeOutcome(
    probeType: String,
    pathMode: ScanPathMode,
    outcome: String,
): DiagnosticsOutcomeBucket =
    when (probeType) {
        "selective_availability", "selective_availability_summary" -> bucketSelectiveMatrix(outcome)
        "ip_family" -> bucketIpFamily(outcome)
        "http3" -> bucketHttp3(outcome)
        "pmtu" -> bucketPmtu(outcome)
        TlsHopComparisonProbeType -> bucketTlsHopComparison(outcome)
        in QuicVersionMatrixProbeTypes -> bucketQuicVersionMatrix(outcome)
        "network_environment" -> bucketNetworkEnvironment(outcome)
        "dns_integrity" -> bucketDnsIntegrity(pathMode, outcome)
        "domain_reachability" -> bucketDomainReachability(outcome)
        "tcp_fat_header" -> bucketTcpFatHeader(outcome)
        "quic_reachability", "strategy_quic" -> bucketQuicReachability(outcome)
        "service_reachability" -> bucketServiceReachability(outcome)
        "circumvention_reachability" -> bucketCircumventionReachability(outcome)
        "telegram_availability" -> bucketTelegramAvailability(outcome)
        "throughput_window" -> bucketThroughputWindow(outcome)
        else -> bucketStrategyProbeOutcome(probeType, outcome)
    }

private fun bucketStrategyProbeOutcome(
    probeType: String,
    outcome: String,
): DiagnosticsOutcomeBucket =
    when (probeType) {
        "strategy_http" -> bucketStrategyHttp(outcome)
        "strategy_https" -> bucketStrategyHttps(outcome)
        "strategy_failure_classification" -> bucketStrategyFailureClassification(outcome)
        "connection_concurrency" -> bucketConnectionConcurrency(outcome)
        else -> legacyBucketForOutcome(outcome)
    }

private fun bucketNetworkEnvironment(outcome: String): DiagnosticsOutcomeBucket =
    when (outcome) {
        "network_available" -> DiagnosticsOutcomeBucket.Healthy
        "network_unavailable" -> DiagnosticsOutcomeBucket.Failed
        "vpn_tunnel_down" -> DiagnosticsOutcomeBucket.Attention
        else -> legacyBucketForOutcome(outcome)
    }

private fun bucketDnsIntegrity(
    pathMode: ScanPathMode,
    outcome: String,
): DiagnosticsOutcomeBucket =
    when (outcome) {
        "dns_match" -> {
            DiagnosticsOutcomeBucket.Healthy
        }

        "dns_expected_mismatch",
        "dns_answer_divergence",
        "dns_compatible_divergence",
        "dns_suspicious_divergence",
        -> {
            DiagnosticsOutcomeBucket.Attention
        }

        "udp_blocked" -> {
            if (pathMode == ScanPathMode.RAW_PATH) {
                DiagnosticsOutcomeBucket.Attention
            } else {
                DiagnosticsOutcomeBucket.Inconclusive
            }
        }

        "udp_skipped_or_blocked" -> {
            if (pathMode == ScanPathMode.IN_PATH) {
                DiagnosticsOutcomeBucket.Attention
            } else {
                DiagnosticsOutcomeBucket.Inconclusive
            }
        }

        "dns_substitution",
        "dns_sinkhole_substitution",
        "dns_nxdomain",
        "dns_nxdomain_mismatch",
        "dns_system_resolution_failed",
        "encrypted_dns_blocked",
        -> {
            DiagnosticsOutcomeBucket.Failed
        }

        "dns_unavailable",
        "dns_oracle_unavailable",
        -> {
            DiagnosticsOutcomeBucket.Inconclusive
        }

        in udpTransientProbeArtifactOutcomes -> {
            DiagnosticsOutcomeBucket.Inconclusive
        }

        else -> {
            legacyBucketForOutcome(outcome)
        }
    }

private fun bucketDomainReachability(outcome: String): DiagnosticsOutcomeBucket =
    when (outcome) {
        "tls_ok" -> DiagnosticsOutcomeBucket.Healthy

        "tls_version_split",
        "tls_ech_only",
        "tls_retry_only",
        "tls_handshake_only",
        "http_ok",
        -> DiagnosticsOutcomeBucket.Attention

        "tls_cert_invalid",
        "tls_post_handshake_stall",
        "http_blockpage",
        "unreachable",
        -> DiagnosticsOutcomeBucket.Failed

        else -> legacyBucketForOutcome(outcome)
    }

private fun bucketTcpFatHeader(outcome: String): DiagnosticsOutcomeBucket =
    when (outcome) {
        "tcp_fat_header_ok", "tcp_ok", "fat_ok", "whitelist_sni_ok" -> DiagnosticsOutcomeBucket.Healthy

        "tcp_16kb_blocked",
        "tcp_reset",
        "tcp_timeout",
        "tcp_freeze_after_threshold",
        "tls_handshake_failed",
        -> DiagnosticsOutcomeBucket.Attention

        "tcp_connect_failed" -> DiagnosticsOutcomeBucket.Inconclusive

        "whitelist_sni_failed" -> DiagnosticsOutcomeBucket.Failed

        else -> legacyBucketForOutcome(outcome)
    }

private fun bucketQuicReachability(outcome: String): DiagnosticsOutcomeBucket =
    when (outcome) {
        "quic_initial_response", "quic_response" -> DiagnosticsOutcomeBucket.Healthy

        "quic_empty", "quic_error" -> DiagnosticsOutcomeBucket.Failed

        "quic_initial_ack",
        "quic_initial_other",
        "quic_initial_close",
        "quic_retry",
        "quic_version_negotiation",
        "quic_invalid_response",
        "quic_timeout",
        -> DiagnosticsOutcomeBucket.Attention

        "quic_setup_error", "quic_cancelled", "quic_deadline_exceeded" -> DiagnosticsOutcomeBucket.Inconclusive

        else -> legacyBucketForOutcome(outcome)
    }

private fun bucketServiceReachability(outcome: String): DiagnosticsOutcomeBucket =
    when (outcome) {
        "service_ok" -> DiagnosticsOutcomeBucket.Healthy
        "service_partial" -> DiagnosticsOutcomeBucket.Attention
        "service_blocked" -> DiagnosticsOutcomeBucket.Failed
        else -> legacyBucketForOutcome(outcome)
    }

private fun bucketCircumventionReachability(outcome: String): DiagnosticsOutcomeBucket =
    when (outcome) {
        "circumvention_ok" -> DiagnosticsOutcomeBucket.Healthy
        "circumvention_degraded" -> DiagnosticsOutcomeBucket.Attention
        "circumvention_blocked" -> DiagnosticsOutcomeBucket.Failed
        else -> legacyBucketForOutcome(outcome)
    }

private fun bucketTelegramAvailability(outcome: String): DiagnosticsOutcomeBucket =
    when (outcome) {
        "ok" -> DiagnosticsOutcomeBucket.Healthy
        "slow", "partial" -> DiagnosticsOutcomeBucket.Attention
        "blocked", "error" -> DiagnosticsOutcomeBucket.Failed
        else -> legacyBucketForOutcome(outcome)
    }

private fun bucketThroughputWindow(outcome: String): DiagnosticsOutcomeBucket =
    when (outcome) {
        "throughput_measured",
        "verified_download_complete",
        "verified_upload_complete",
        -> DiagnosticsOutcomeBucket.Healthy

        "throughput_inconclusive",
        "verified_download_inconclusive",
        "verified_upload_inconclusive",
        "ech_transfer_comparison_inconclusive",
        "http3_transfer_comparison_inconclusive",
        -> DiagnosticsOutcomeBucket.Inconclusive

        "ech_transfer_comparison_recorded",
        "http3_transfer_comparison_recorded",
        -> DiagnosticsOutcomeBucket.Attention

        "throughput_failed",
        "verified_download_timeout",
        "verified_download_early_eof",
        "verified_download_hash_mismatch",
        "verified_download_size_mismatch",
        "verified_download_failed",
        "verified_upload_timeout",
        "verified_upload_early_eof",
        "verified_upload_hash_mismatch",
        "verified_upload_size_mismatch",
        "verified_upload_failed",
        -> DiagnosticsOutcomeBucket.Failed

        else -> legacyBucketForOutcome(outcome)
    }

private fun bucketStrategyHttp(outcome: String): DiagnosticsOutcomeBucket =
    when (outcome) {
        "http_ok" -> DiagnosticsOutcomeBucket.Healthy
        "http_redirect" -> DiagnosticsOutcomeBucket.Attention
        "http_blockpage", "http_unreachable" -> DiagnosticsOutcomeBucket.Failed
        else -> legacyBucketForOutcome(outcome)
    }

private fun bucketStrategyHttps(outcome: String): DiagnosticsOutcomeBucket =
    when (outcome) {
        "tls_ok" -> DiagnosticsOutcomeBucket.Healthy
        "tls_version_split", "tls_ech_only", "tls_handshake_only" -> DiagnosticsOutcomeBucket.Attention
        "tls_cert_invalid", "tls_handshake_failed", "tls_post_handshake_stall" -> DiagnosticsOutcomeBucket.Failed
        else -> legacyBucketForOutcome(outcome)
    }

private fun bucketStrategyFailureClassification(outcome: String): DiagnosticsOutcomeBucket =
    when (outcome) {
        "confirm_good_dpi_suspected" -> DiagnosticsOutcomeBucket.Attention

        "unknown",
        "dns_tampering",
        "dns_resolution_failure",
        "tcp_reset",
        "silent_drop",
        "tls_alert",
        "http_blockpage",
        "quic_breakage",
        "redirect",
        "tls_handshake_failure",
        "connect_failure",
        "connection_freeze",
        "ip_block_suspect",
        "shadowtls_version_mismatch",
        "strategy_execution_failure",
        "tuic_version_unsupported",
        "masque_h3_tcp_unsupported",
        -> DiagnosticsOutcomeBucket.Failed

        "capability_skipped" -> DiagnosticsOutcomeBucket.Inconclusive

        else -> DiagnosticsOutcomeBucket.Inconclusive
    }

private fun bucketConnectionConcurrency(outcome: String): DiagnosticsOutcomeBucket =
    when (outcome) {
        "healthy" -> DiagnosticsOutcomeBucket.Healthy
        "blocked" -> DiagnosticsOutcomeBucket.Attention
        "mixed", "contaminated", "skipped" -> DiagnosticsOutcomeBucket.Inconclusive
        else -> DiagnosticsOutcomeBucket.Inconclusive
    }

private fun legacyBucketForOutcome(outcome: String): DiagnosticsOutcomeBucket =
    when (outcome) {
        "ok", "success", "completed", "reachable", "allowed" -> DiagnosticsOutcomeBucket.Healthy

        "partial", "mixed", "timeout", "slow", "stalled" -> DiagnosticsOutcomeBucket.Attention

        "failed",
        "blocked",
        "error",
        "reset",
        "unreachable",
        "dns_blocked",
        "substituted",
        -> DiagnosticsOutcomeBucket.Failed

        "skipped", "not_applicable" -> DiagnosticsOutcomeBucket.Inconclusive

        else -> DiagnosticsOutcomeBucket.Inconclusive
    }

private fun DiagnosticsOutcomeBucket.eventLevel(): String =
    when (this) {
        DiagnosticsOutcomeBucket.Healthy -> "info"

        DiagnosticsOutcomeBucket.Attention,
        DiagnosticsOutcomeBucket.Inconclusive,
        -> "warn"

        DiagnosticsOutcomeBucket.Failed -> "error"
    }

private fun eventLevelOverride(
    probeType: String,
    outcome: String,
): String? =
    when (probeType to outcome) {
        "dns_integrity" to "dns_substitution",
        "dns_integrity" to "dns_sinkhole_substitution",
        "dns_integrity" to "encrypted_dns_blocked",
        "dns_integrity" to "dns_nxdomain",
        "dns_integrity" to "dns_nxdomain_mismatch",
        "dns_integrity" to "dns_system_resolution_failed",
        "domain_reachability" to "tls_cert_invalid",
        "domain_reachability" to "http_blockpage",
        "service_reachability" to "service_blocked",
        "circumvention_reachability" to "circumvention_blocked",
        "telegram_availability" to "blocked",
        "strategy_http" to "http_blockpage",
        "strategy_https" to "tls_cert_invalid",
        "strategy_failure_classification" to "http_blockpage",
        "strategy_failure_classification" to "dns_tampering",
        "strategy_failure_classification" to "dns_resolution_failure",
        -> "warn"

        else -> null
    }

private fun attentionKindForProbeOutcome(
    probeType: String,
    outcome: String,
    bucket: DiagnosticsOutcomeBucket,
): DiagnosticsAttentionKind? =
    when {
        bucket != DiagnosticsOutcomeBucket.Attention -> {
            if (probeType == "dns_integrity" && outcome in udpTransientProbeArtifactOutcomes) {
                DiagnosticsAttentionKind.ProbeArtifact
            } else {
                null
            }
        }

        probeType == "tcp_fat_header" && outcome in fatHeaderProbeArtifactOutcomes -> {
            DiagnosticsAttentionKind.ProbeArtifact
        }

        (probeType == TlsHopComparisonProbeType && outcome.startsWith("tls_matrix_")) ||
            probeType == "quic_reachability" ||
            (
                probeType == "throughput_window" &&
                    outcome in setOf("ech_transfer_comparison_recorded", "http3_transfer_comparison_recorded")
            ) -> {
            DiagnosticsAttentionKind.ProbeArtifact
        }

        else -> {
            DiagnosticsAttentionKind.NetworkRisk
        }
    }

private val fatHeaderProbeArtifactOutcomes =
    setOf(
        "tcp_16kb_blocked",
        "tcp_reset",
        "tcp_timeout",
        "tcp_freeze_after_threshold",
        "tls_handshake_failed",
    )

private val udpTransientProbeArtifactOutcomes =
    setOf(
        "udp_timeout_transient",
        "udp_plain_dns_unstable",
    )

private fun List<ProbeResult>.hasOnlyUdpTransientArtifactsOutsideHealthyResults(pathMode: ScanPathMode): Boolean {
    fun ProbeResult.bucket(): DiagnosticsOutcomeBucket =
        DiagnosticsOutcomeTaxonomy
            .classifyProbeOutcome(
                probeType = probeType,
                pathMode = pathMode,
                outcome = outcome,
            ).bucket

    return any { result -> result.bucket() == DiagnosticsOutcomeBucket.Healthy } &&
        filterNot { result -> result.bucket() == DiagnosticsOutcomeBucket.Healthy }
            .all { result ->
                result.probeType == "dns_integrity" && result.outcome in udpTransientProbeArtifactOutcomes
            }
}

private fun ProbeResult.isTlsOkWithHttpFetchArtifact(): Boolean {
    if (probeType != "domain_reachability" || outcome != "tls_ok") {
        return false
    }
    val details = details.associate { it.key to it.value }
    return details["httpStatus"] == "http_unreachable" ||
        details["httpOutcome"] == "http_unreachable" ||
        details["httpError"] == "response_too_large"
}

private fun ProbeResult.isHttpUnreachableWithSuccessfulTls(reportResults: List<ProbeResult>): Boolean {
    if (outcome != "http_unreachable" || probeType !in httpProbeTypes) {
        return false
    }
    val authority = target.normalizedProbeAuthority()
    return reportResults.any { candidate ->
        candidate.outcome == "tls_ok" &&
            candidate.probeType in tlsProbeTypes &&
            candidate.target.normalizedProbeAuthority() == authority
    }
}

private val httpProbeTypes = setOf("domain_reachability", "strategy_http")
private val tlsProbeTypes = setOf("domain_reachability", "strategy_https")

private fun DiagnosticsOutcomeBucket.uiTone(): DiagnosticsOutcomeTone =
    when (this) {
        DiagnosticsOutcomeBucket.Healthy -> DiagnosticsOutcomeTone.Positive
        DiagnosticsOutcomeBucket.Attention -> DiagnosticsOutcomeTone.Warning
        DiagnosticsOutcomeBucket.Failed -> DiagnosticsOutcomeTone.Negative
        DiagnosticsOutcomeBucket.Inconclusive -> DiagnosticsOutcomeTone.Neutral
    }
