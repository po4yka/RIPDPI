package com.poyka.ripdpi.diagnostics.contract.engine

import com.poyka.ripdpi.core.codec.RipDpiLogContext
import com.poyka.ripdpi.data.network.NativeNetworkSnapshot
import com.poyka.ripdpi.diagnostics.model.CircumventionTarget
import com.poyka.ripdpi.diagnostics.model.Diagnosis
import com.poyka.ripdpi.diagnostics.model.DiagnosticProfileFamily
import com.poyka.ripdpi.diagnostics.model.DirectModeVerdict
import com.poyka.ripdpi.diagnostics.model.DnsTarget
import com.poyka.ripdpi.diagnostics.model.DomainTarget
import com.poyka.ripdpi.diagnostics.model.ExecutionPlanSnapshot
import com.poyka.ripdpi.diagnostics.model.LogHealthSummary
import com.poyka.ripdpi.diagnostics.model.ObservationFact
import com.poyka.ripdpi.diagnostics.model.ProbeDetail
import com.poyka.ripdpi.diagnostics.model.QuicTarget
import com.poyka.ripdpi.diagnostics.model.ResolverRecommendation
import com.poyka.ripdpi.diagnostics.model.RouteProbeConfig
import com.poyka.ripdpi.diagnostics.model.ScanKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.ServiceTarget
import com.poyka.ripdpi.diagnostics.model.StrategyProbeLiveProgress
import com.poyka.ripdpi.diagnostics.model.StrategyProbeReport
import com.poyka.ripdpi.diagnostics.model.StrategyProbeRequest
import com.poyka.ripdpi.diagnostics.model.StrategyRecommendation
import com.poyka.ripdpi.diagnostics.model.TcpTarget
import com.poyka.ripdpi.diagnostics.model.TelegramTarget
import com.poyka.ripdpi.diagnostics.model.ThroughputTarget
import com.poyka.ripdpi.diagnostics.model.probe.Http3ProbeConfig
import com.poyka.ripdpi.diagnostics.model.probe.IpFamilyProbeConfig
import com.poyka.ripdpi.diagnostics.model.probe.PmtuProbeConfig
import com.poyka.ripdpi.diagnostics.model.probe.QuicVersionMatrixConfig
import com.poyka.ripdpi.diagnostics.model.probe.SelectiveMatrixConfig
import com.poyka.ripdpi.diagnostics.model.probe.TransferProgress
import com.poyka.ripdpi.diagnostics.model.probe.tls.TlsHopComparisonConfig
import com.poyka.ripdpi.diagnostics.model.strategy.CandidateRuntimeCleanupReceipt
import com.poyka.ripdpi.diagnostics.model.strategy.ConfirmGoodDpiEvidence
import com.poyka.ripdpi.diagnostics.model.strategy.ConfirmGoodDpiVerdict
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Required
import kotlinx.serialization.Serializable

const val DiagnosticsEngineSchemaVersion = 11

@Serializable
enum class EngineProbeTaskFamily {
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

@Serializable
data class EngineProbeTaskWire(
    val family: EngineProbeTaskFamily,
    val targetId: String,
    val label: String,
)

@Serializable
data class EngineProxyCredentialsWire(
    val username: String,
    val password: String,
) {
    override fun toString(): String = "EngineProxyCredentialsWire([REDACTED])"
}

@Serializable
data class EngineInPathRouteWire(
    val host: String = "",
    val port: Int = 0,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val unixPath: String? = null,
    val credentials: EngineProxyCredentialsWire,
) {
    override fun toString(): String = "EngineInPathRouteWire(host=$host, port=$port, credentials=[REDACTED])"
}

@Serializable
data class EngineScanRequestWire(
    @Required
    val schemaVersion: Int = DiagnosticsEngineSchemaVersion,
    val profileId: String,
    val displayName: String,
    val pathMode: ScanPathMode,
    val kind: ScanKind = ScanKind.CONNECTIVITY,
    val family: DiagnosticProfileFamily = DiagnosticProfileFamily.GENERAL,
    val regionTag: String? = null,
    val packRefs: List<String> = emptyList(),
    val proxyHost: String? = null,
    val proxyPort: Int? = null,
    val inPathRoute: EngineInPathRouteWire? = null,
    val probeTasks: List<EngineProbeTaskWire> = emptyList(),
    val domainTargets: List<DomainTarget> = emptyList(),
    val dnsTargets: List<DnsTarget> = emptyList(),
    val tcpTargets: List<TcpTarget> = emptyList(),
    val quicTargets: List<QuicTarget> = emptyList(),
    val serviceTargets: List<ServiceTarget> = emptyList(),
    val circumventionTargets: List<CircumventionTarget> = emptyList(),
    val throughputTargets: List<ThroughputTarget> = emptyList(),
    val whitelistSni: List<String> = emptyList(),
    val telegramTarget: TelegramTarget? = null,
    val strategyProbe: StrategyProbeRequest? = null,
    val confirmGoodDpiEvidence: ConfirmGoodDpiEvidence? = null,
    val networkSnapshot: NativeNetworkSnapshot? = null,
    val routeProbe: RouteProbeConfig? = null,
    val selectiveMatrix: SelectiveMatrixConfig? = null,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val ipFamilyProbe: IpFamilyProbeConfig? = null,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val http3Probe: Http3ProbeConfig? = null,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val pmtuProbe: PmtuProbeConfig? = null,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val tlsHopComparison: TlsHopComparisonConfig? = null,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val quicVersionMatrix: QuicVersionMatrixConfig? = null,
    val nativeLogLevel: String? = null,
    val logContext: RipDpiLogContext? = null,
    val scanDeadlineMs: Long? = null,
    val diagnosticTlsKeylogPath: String? = null,
)

@Serializable
data class EngineProbeResultWire(
    val probeType: String,
    val target: String,
    val outcome: String,
    val details: List<ProbeDetail> = emptyList(),
    val probeRetryCount: Int? = null,
)

@Serializable
enum class ScanCompletionKind {
    NORMAL,
    PARTIAL_RESULTS,
    TERMINATED,
}

@Serializable
enum class ScanTerminationReason {
    NETWORK_UNAVAILABLE,
    USER_CANCELLED,
    DEADLINE_EXCEEDED,
    ENGINE_ERROR,
    WORKER_PANICKED,
}

@Serializable
enum class ScanReportDisposition {
    TERMINAL,
    CHECKPOINT,
}

@Serializable
data class EngineScanReportWire(
    @Required
    val schemaVersion: Int = DiagnosticsEngineSchemaVersion,
    val sessionId: String,
    val profileId: String,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val reportDisposition: ScanReportDisposition = ScanReportDisposition.TERMINAL,
    val pathMode: ScanPathMode,
    val startedAt: Long,
    val finishedAt: Long,
    val summary: String,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val completionKind: ScanCompletionKind = ScanCompletionKind.NORMAL,
    val terminationReason: ScanTerminationReason? = null,
    val results: List<EngineProbeResultWire> = emptyList(),
    val resolverRecommendation: ResolverRecommendation? = null,
    val strategyRecommendation: StrategyRecommendation? = null,
    val directModeVerdict: DirectModeVerdict? = null,
    val strategyProbeReport: StrategyProbeReport? = null,
    val confirmGoodDpiVerdict: ConfirmGoodDpiVerdict? = null,
    val observations: List<ObservationFact> = emptyList(),
    val engineAnalysisVersion: String? = null,
    val diagnoses: List<Diagnosis> = emptyList(),
    val classifierVersion: String? = null,
    val packVersions: Map<String, Int> = emptyMap(),
    val logHealthSummary: LogHealthSummary? = null,
    val executionPlan: ExecutionPlanSnapshot? = null,
    val candidateRuntimeCleanup: CandidateRuntimeCleanupReceipt? = null,
)

@Serializable
data class EngineProgressWire(
    @Required
    val schemaVersion: Int = DiagnosticsEngineSchemaVersion,
    val sessionId: String,
    val phase: String,
    val completedSteps: Int,
    val totalSteps: Int,
    val message: String,
    val isFinished: Boolean = false,
    val latestProbeTarget: String? = null,
    val latestProbeOutcome: String? = null,
    val strategyProbeProgress: StrategyProbeLiveProgress? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val transferProgress: TransferProgress? = null,
)
