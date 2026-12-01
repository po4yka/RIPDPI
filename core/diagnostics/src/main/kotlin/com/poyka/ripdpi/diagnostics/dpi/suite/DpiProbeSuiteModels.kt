package com.poyka.ripdpi.diagnostics.dpi.suite

import com.poyka.ripdpi.diagnostics.dpi.QuicProbeResult
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityResult
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsServerResult
import com.poyka.ripdpi.diagnostics.dpi.dpiTargetHostOrNull
import com.poyka.ripdpi.diagnostics.dpi.ech.EchProbeResult
import com.poyka.ripdpi.diagnostics.dpi.quicTargetHostOrNull
import com.poyka.ripdpi.diagnostics.dpi.reach.DomainReachabilityResult
import com.poyka.ripdpi.diagnostics.dpi.reach.TelegramTestResult
import com.poyka.ripdpi.diagnostics.dpi.tcp16.AllowlistSniResult
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16ProbeResult

enum class DpiProbeKind {
    DNS_INTEGRITY,
    DNS_AVAILABILITY,
    DOMAIN_REACHABILITY,
    TCP16,
    WHITELIST_SNI,
    TELEGRAM,
    QUIC_H3,
    ECH_READINESS,
}

data class DpiSuiteConfig(
    val selection: Set<DpiProbeKind>,
    val customTargets: DpiSuiteTargets? = null,
    val concurrency: Int = DefaultConcurrency,
    val randomHostname: Boolean = false,
) {
    companion object {
        const val DefaultConcurrency = 100
    }
}

@ConsistentCopyVisibility
data class DpiSuiteTargets private constructor(
    val domains: List<String>,
    val quic: List<String>,
) {
    companion object {
        fun fromEntries(entries: List<String>): DpiSuiteTargets =
            DpiSuiteTargets(
                domains = entries.mapNotNull(::dpiTargetHostOrNull).distinct(),
                quic = entries.mapNotNull(::quicTargetHostOrNull).distinct(),
            )
    }
}

sealed interface DpiSuiteEvent {
    data class ProbeStarted(
        val kind: DpiProbeKind,
    ) : DpiSuiteEvent

    data class ProbeProgress(
        val kind: DpiProbeKind,
        val completed: Int,
        val total: Int,
    ) : DpiSuiteEvent

    data class ProbeCompleted(
        val kind: DpiProbeKind,
        val result: DpiSuiteProbeResult,
    ) : DpiSuiteEvent

    data class SuiteCompleted(
        val aggregate: DpiSuiteAggregate,
    ) : DpiSuiteEvent
}

sealed interface DpiSuiteProbeResult {
    val kind: DpiProbeKind

    data class DnsIntegrity(
        val result: DnsIntegrityResult,
    ) : DpiSuiteProbeResult {
        override val kind: DpiProbeKind = DpiProbeKind.DNS_INTEGRITY
    }

    data class DnsAvailability(
        val results: List<DnsServerResult>,
    ) : DpiSuiteProbeResult {
        override val kind: DpiProbeKind = DpiProbeKind.DNS_AVAILABILITY
    }

    data class DomainReachability(
        val results: List<DomainReachabilityResult>,
    ) : DpiSuiteProbeResult {
        override val kind: DpiProbeKind = DpiProbeKind.DOMAIN_REACHABILITY
    }

    data class Tcp16(
        val results: List<Tcp16ProbeResult>,
    ) : DpiSuiteProbeResult {
        override val kind: DpiProbeKind = DpiProbeKind.TCP16
    }

    data class AllowlistSni(
        val results: Map<String, AllowlistSniResult>,
    ) : DpiSuiteProbeResult {
        override val kind: DpiProbeKind = DpiProbeKind.WHITELIST_SNI
    }

    data class Telegram(
        val result: TelegramTestResult,
    ) : DpiSuiteProbeResult {
        override val kind: DpiProbeKind = DpiProbeKind.TELEGRAM
    }

    data class QuicH3(
        val results: List<QuicProbeResult>,
        val skippedTargetCount: Int = 0,
    ) : DpiSuiteProbeResult {
        override val kind: DpiProbeKind = DpiProbeKind.QUIC_H3
    }

    data class EchReadiness(
        val results: List<EchProbeResult>,
    ) : DpiSuiteProbeResult {
        override val kind: DpiProbeKind = DpiProbeKind.ECH_READINESS
    }

    data class Skipped(
        override val kind: DpiProbeKind,
        val reason: DpiSuiteSkipReason,
    ) : DpiSuiteProbeResult

    data class Failed(
        override val kind: DpiProbeKind,
        val error: String,
    ) : DpiSuiteProbeResult
}

enum class DpiSuiteSkipReason {
    NO_VALID_TARGETS,
    PREREQUISITE_NOT_SELECTED,
    PREREQUISITE_UNAVAILABLE,
    NOT_APPLICABLE,
}

enum class SuiteVerdict {
    CLEAN,
    DPI_DETECTED,
    DNS_INTERFERENCE,
    MIXED,
    INCONCLUSIVE,
}

data class DpiSuiteAggregate(
    val verdict: SuiteVerdict,
    val summaryLines: List<String>,
    val results: List<DpiSuiteProbeResult>,
)
