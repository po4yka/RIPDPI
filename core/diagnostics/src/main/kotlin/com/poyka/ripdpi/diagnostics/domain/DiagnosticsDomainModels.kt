package com.poyka.ripdpi.diagnostics.domain

import com.poyka.ripdpi.data.dns.EncryptedDnsPathCandidate
import com.poyka.ripdpi.data.network.NativeNetworkSnapshot
import com.poyka.ripdpi.data.network.NetworkFingerprint
import com.poyka.ripdpi.data.network.PreferredEdgeCandidate
import com.poyka.ripdpi.diagnostics.CircumventionTarget
import com.poyka.ripdpi.diagnostics.ConfirmGoodDpiEvidence
import com.poyka.ripdpi.diagnostics.DiagnosticContextModel
import com.poyka.ripdpi.diagnostics.DiagnosticProfileFamily
import com.poyka.ripdpi.diagnostics.DiagnosticsLegalSafety
import com.poyka.ripdpi.diagnostics.DiagnosticsProfileIntentBucket
import com.poyka.ripdpi.diagnostics.DnsTarget
import com.poyka.ripdpi.diagnostics.DomainTarget
import com.poyka.ripdpi.diagnostics.Http3ProbeConfig
import com.poyka.ripdpi.diagnostics.IpFamilyProbeConfig
import com.poyka.ripdpi.diagnostics.PmtuProbeConfig
import com.poyka.ripdpi.diagnostics.ProbePersistencePolicy
import com.poyka.ripdpi.diagnostics.QuicTarget
import com.poyka.ripdpi.diagnostics.QuicVersionMatrixConfig
import com.poyka.ripdpi.diagnostics.RouteProbeConfig
import com.poyka.ripdpi.diagnostics.ScanKind
import com.poyka.ripdpi.diagnostics.ScanPathMode
import com.poyka.ripdpi.diagnostics.SelectiveMatrixConfig
import com.poyka.ripdpi.diagnostics.ServiceTarget
import com.poyka.ripdpi.diagnostics.StoredApproachSnapshot
import com.poyka.ripdpi.diagnostics.StrategyProbeRequest
import com.poyka.ripdpi.diagnostics.TcpTarget
import com.poyka.ripdpi.diagnostics.TelegramTarget
import com.poyka.ripdpi.diagnostics.ThroughputTarget
import com.poyka.ripdpi.diagnostics.TlsHopComparisonConfig
import com.poyka.ripdpi.diagnostics.contract.engine.EngineScanReportWire

internal enum class ProbeFamily {
    DNS,
    WEB,
    QUIC,
    TCP,
    SERVICE,
    CIRCUMVENTION,
    TELEGRAM,
    THROUGHPUT,
    DOH_JSON_SURVEY,
    SELECTIVE_AVAILABILITY,
    IP_FAMILY,
    HTTP3,
    PMTU,
    TLS_HOP_COMPARISON,
    QUIC_VERSION_MATRIX,
}

internal data class ProbeTask(
    val family: ProbeFamily,
    val targetId: String,
    val label: String,
)

internal data class ExecutionPolicy(
    val manualOnly: Boolean,
    val allowBackground: Boolean,
    val requiresRawPath: Boolean,
    val probePersistencePolicy: ProbePersistencePolicy,
)

internal data class StrategyProbeTargetCohortSpec(
    val id: String,
    val label: String,
    val domainTargets: List<DomainTarget>,
    val quicTargets: List<QuicTarget>,
)

internal data class DiagnosticsIntent(
    val profileId: String,
    val displayName: String,
    val settings: com.poyka.ripdpi.proto.AppSettings,
    val kind: ScanKind,
    val family: DiagnosticProfileFamily,
    val intentBucket: DiagnosticsProfileIntentBucket = DiagnosticsProfileIntentBucket.SAFE_DEFAULT,
    val legalSafety: DiagnosticsLegalSafety = DiagnosticsLegalSafety.SAFE,
    val regionTag: String?,
    val executionPolicy: ExecutionPolicy,
    val packRefs: List<String>,
    val domainTargets: List<DomainTarget>,
    val dnsTargets: List<DnsTarget>,
    val tcpTargets: List<TcpTarget>,
    val quicTargets: List<QuicTarget>,
    val serviceTargets: List<ServiceTarget>,
    val circumventionTargets: List<CircumventionTarget>,
    val throughputTargets: List<ThroughputTarget>,
    val whitelistSni: List<String>,
    val telegramTarget: TelegramTarget?,
    val strategyProbe: StrategyProbeRequest?,
    val strategyProbeTargetCohorts: List<StrategyProbeTargetCohortSpec> = emptyList(),
    val routeProbe: RouteProbeConfig? = null,
    val selectiveMatrix: SelectiveMatrixConfig? = null,
    val ipFamilyProbe: IpFamilyProbeConfig? = null,
    val http3Probe: Http3ProbeConfig? = null,
    val pmtuProbe: PmtuProbeConfig? = null,
    val tlsHopComparison: TlsHopComparisonConfig? = null,
    val quicVersionMatrix: QuicVersionMatrixConfig? = null,
    val requestedPathMode: ScanPathMode,
)

internal data class ScanContext(
    val settings: com.poyka.ripdpi.proto.AppSettings,
    val pathMode: ScanPathMode,
    val networkFingerprint: NetworkFingerprint?,
    val preferredDnsPath: EncryptedDnsPathCandidate?,
    val preferredEdges: Map<String, List<PreferredEdgeCandidate>> = emptyMap(),
    val networkSnapshot: NativeNetworkSnapshot?,
    val serviceMode: String,
    val contextSnapshot: DiagnosticContextModel,
    val approachSnapshot: StoredApproachSnapshot,
    val confirmGoodDpiEvidence: ConfirmGoodDpiEvidence? = null,
)

internal data class ScanPlan(
    val intent: DiagnosticsIntent,
    val context: ScanContext,
    val proxyHost: String?,
    val proxyPort: Int?,
    val dnsTargets: List<DnsTarget>,
    val domainTargets: List<DomainTarget> = emptyList(),
    val quicTargets: List<QuicTarget> = emptyList(),
    val throughputTargets: List<ThroughputTarget> = emptyList(),
    val routeProbe: RouteProbeConfig? = null,
    val selectiveMatrix: SelectiveMatrixConfig? = null,
    val ipFamilyProbe: IpFamilyProbeConfig? = null,
    val http3Probe: Http3ProbeConfig? = null,
    val pmtuProbe: PmtuProbeConfig? = null,
    val tlsHopComparison: TlsHopComparisonConfig? = null,
    val quicVersionMatrix: QuicVersionMatrixConfig? = null,
    val probeTasks: List<ProbeTask>,
    val confirmGoodDpiEvidence: ConfirmGoodDpiEvidence? = null,
)

internal data class DerivedScanReport(
    val report: EngineScanReportWire,
)
