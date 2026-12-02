package com.poyka.ripdpi.diagnostics.contract.profile

import com.poyka.ripdpi.diagnostics.model.CircumventionTarget
import com.poyka.ripdpi.diagnostics.model.DiagnosticProfileFamily
import com.poyka.ripdpi.diagnostics.model.DiagnosticsLegalSafety
import com.poyka.ripdpi.diagnostics.model.DiagnosticsProfileIntentBucket
import com.poyka.ripdpi.diagnostics.model.DnsTarget
import com.poyka.ripdpi.diagnostics.model.DomainTarget
import com.poyka.ripdpi.diagnostics.model.QuicTarget
import com.poyka.ripdpi.diagnostics.model.RouteProbeConfig
import com.poyka.ripdpi.diagnostics.model.ScanKind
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
import kotlinx.serialization.Serializable

const val BundledDiagnosticsCatalogSchemaVersion = 2

@Serializable
enum class ProbePersistencePolicyWire {
    MANUAL_ONLY,
    BACKGROUND_ONLY,
    ALWAYS,
}

@Serializable
data class ProfileExecutionPolicyWire(
    val manualOnly: Boolean = false,
    val allowBackground: Boolean = false,
    val requiresRawPath: Boolean = false,
    val probePersistencePolicy: ProbePersistencePolicyWire? = null,
)

@Serializable
data class StrategyProbeTargetCohortWire(
    val id: String,
    val label: String,
    val domainTargets: List<DomainTarget> = emptyList(),
    val quicTargets: List<QuicTarget> = emptyList(),
)

@Serializable
data class ProfileSpecWire(
    val profileId: String,
    val displayName: String,
    val kind: ScanKind = ScanKind.CONNECTIVITY,
    val family: DiagnosticProfileFamily = DiagnosticProfileFamily.GENERAL,
    val intentBucket: DiagnosticsProfileIntentBucket = DiagnosticsProfileIntentBucket.SAFE_DEFAULT,
    val legalSafety: DiagnosticsLegalSafety = DiagnosticsLegalSafety.SAFE,
    val regionTag: String? = null,
    val executionPolicy: ProfileExecutionPolicyWire? = null,
    val manualOnly: Boolean? = null,
    val packRefs: List<String> = emptyList(),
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
    val strategyProbeTargetCohorts: List<StrategyProbeTargetCohortWire> = emptyList(),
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
)

@Serializable
data class BundledDiagnosticProfileWire(
    val id: String,
    val name: String,
    val version: Int,
    val request: ProfileSpecWire,
)

@Serializable
data class BundledDiagnosticsPackWire(
    val id: String,
    val version: Int,
)

@Serializable
data class BundledDiagnosticsCatalogWire(
    val schemaVersion: Int = BundledDiagnosticsCatalogSchemaVersion,
    val generatedAt: String? = null,
    val packs: List<BundledDiagnosticsPackWire> = emptyList(),
    val profiles: List<BundledDiagnosticProfileWire> = emptyList(),
)
