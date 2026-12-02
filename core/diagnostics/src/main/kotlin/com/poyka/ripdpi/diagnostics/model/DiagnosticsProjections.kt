package com.poyka.ripdpi.diagnostics.model

import com.poyka.ripdpi.diagnostics.model.probe.Http3ProbeConfig
import com.poyka.ripdpi.diagnostics.model.probe.IpFamilyProbeConfig
import com.poyka.ripdpi.diagnostics.model.probe.PmtuProbeConfig
import com.poyka.ripdpi.diagnostics.model.probe.QuicVersionMatrixConfig
import com.poyka.ripdpi.diagnostics.model.probe.SelectiveMatrixConfig
import com.poyka.ripdpi.diagnostics.model.probe.tls.TlsHopComparisonConfig
import com.poyka.ripdpi.diagnostics.model.strategy.ConfirmGoodDpiVerdict
import kotlinx.serialization.Serializable

@Serializable
data class DiagnosticsExecutionPolicyProjection(
    val manualOnly: Boolean = false,
    val allowBackground: Boolean = false,
    val requiresRawPath: Boolean = false,
    val probePersistencePolicy: ProbePersistencePolicy = ProbePersistencePolicy.MANUAL_ONLY,
)

@Serializable
data class DiagnosticsProfileProjection(
    val kind: ScanKind,
    val family: DiagnosticProfileFamily,
    val intentBucket: DiagnosticsProfileIntentBucket = DiagnosticsProfileIntentBucket.SAFE_DEFAULT,
    val legalSafety: DiagnosticsLegalSafety = DiagnosticsLegalSafety.SAFE,
    val regionTag: String? = null,
    val executionPolicy: DiagnosticsExecutionPolicyProjection = DiagnosticsExecutionPolicyProjection(),
    val manualOnly: Boolean = false,
    val packRefs: List<String> = emptyList(),
    val strategyProbeSuiteId: String? = null,
    val selectiveMatrix: SelectiveMatrixConfig? = null,
    val ipFamilyProbe: IpFamilyProbeConfig? = null,
    val http3Probe: Http3ProbeConfig? = null,
    val pmtuProbe: PmtuProbeConfig? = null,
    val tlsHopComparison: TlsHopComparisonConfig? = null,
    val quicVersionMatrix: QuicVersionMatrixConfig? = null,
)

@Serializable
data class DiagnosticsSessionProjection(
    val completionKind: ScanCompletionKind = ScanCompletionKind.NORMAL,
    val terminationReason: ScanTerminationReason? = null,
    val results: List<ProbeResult> = emptyList(),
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
)

@Serializable
data class DiagnosticsSummarySection(
    val title: String,
    val lines: List<String> = emptyList(),
)

@Serializable
data class DiagnosticsHighlight(
    val title: String,
    val summary: String,
)

@Serializable
data class DiagnosticsSummaryDocument(
    val header: DiagnosticsSummarySection = DiagnosticsSummarySection(title = "Header"),
    val reportMetadata: DiagnosticsSummarySection = DiagnosticsSummarySection(title = "Report"),
    val environment: DiagnosticsSummarySection = DiagnosticsSummarySection(title = "Environment"),
    val telemetry: DiagnosticsSummarySection = DiagnosticsSummarySection(title = "Telemetry"),
    val rawPreview: DiagnosticsSummarySection = DiagnosticsSummarySection(title = "Raw Preview"),
    val warnings: DiagnosticsSummarySection = DiagnosticsSummarySection(title = "Warnings"),
    val diagnoses: List<Diagnosis> = emptyList(),
    val highlights: List<DiagnosticsHighlight> = emptyList(),
    val observations: List<ObservationFact> = emptyList(),
    val engineAnalysisVersion: String? = null,
    val classifierVersion: String? = null,
    val packVersions: Map<String, Int> = emptyMap(),
)
