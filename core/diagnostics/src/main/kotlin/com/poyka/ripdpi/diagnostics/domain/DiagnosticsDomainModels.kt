package com.poyka.ripdpi.diagnostics.domain

import com.poyka.ripdpi.data.dns.EncryptedDnsPathCandidate
import com.poyka.ripdpi.data.network.NativeNetworkSnapshot
import com.poyka.ripdpi.data.network.NetworkFingerprint
import com.poyka.ripdpi.data.network.PreferredEdgeCandidate
import com.poyka.ripdpi.diagnostics.contract.engine.EngineScanReportWire
import com.poyka.ripdpi.diagnostics.model.CircumventionTarget
import com.poyka.ripdpi.diagnostics.model.DiagnosticContextModel
import com.poyka.ripdpi.diagnostics.model.DiagnosticProfileFamily
import com.poyka.ripdpi.diagnostics.model.DiagnosticsLegalSafety
import com.poyka.ripdpi.diagnostics.model.DiagnosticsProfileIntentBucket
import com.poyka.ripdpi.diagnostics.model.DnsTarget
import com.poyka.ripdpi.diagnostics.model.DomainTarget
import com.poyka.ripdpi.diagnostics.model.ProbePersistencePolicy
import com.poyka.ripdpi.diagnostics.model.QuicTarget
import com.poyka.ripdpi.diagnostics.model.RouteProbeConfig
import com.poyka.ripdpi.diagnostics.model.ScanKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.ServiceTarget
import com.poyka.ripdpi.diagnostics.model.StrategyProbeRequest
import com.poyka.ripdpi.diagnostics.model.TcpTarget
import com.poyka.ripdpi.diagnostics.model.TelegramTarget
import com.poyka.ripdpi.diagnostics.model.ThroughputTarget
import com.poyka.ripdpi.diagnostics.model.probe.Http3ProbeConfig
import com.poyka.ripdpi.diagnostics.model.probe.IpFamilyProbeConfig
import com.poyka.ripdpi.diagnostics.model.probe.PmtuProbeConfig
import com.poyka.ripdpi.diagnostics.model.probe.QuicVersionMatrixConfig
import com.poyka.ripdpi.diagnostics.model.probe.SelectiveMatrixConfig
import com.poyka.ripdpi.diagnostics.model.probe.tls.TlsHopComparisonConfig
import com.poyka.ripdpi.diagnostics.model.strategy.ConfirmGoodDpiEvidence
import com.poyka.ripdpi.diagnostics.model.strategy.StoredApproachSnapshot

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
    val blockcheckVerification: com.poyka.ripdpi.diagnostics.BlockcheckVerification? = null,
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
