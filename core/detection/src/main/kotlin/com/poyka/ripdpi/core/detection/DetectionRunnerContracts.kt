package com.poyka.ripdpi.core.detection

import android.content.Context
import com.poyka.ripdpi.core.detection.checker.BypassChecker
import com.poyka.ripdpi.core.detection.probe.ProxyEndpoint
import com.poyka.ripdpi.core.detection.verdict.IpConsensusResult
import com.poyka.ripdpi.data.diagnostics.network.DetectionResolverConfig

data class DetectionRunnerConfig(
    val ownProxyPort: Int? = null,
    val ownPackageName: String? = null,
    val networkRequestsEnabled: Boolean = true,
    val includeGeoIpCheck: Boolean = true,
    val includeBypassCheck: Boolean = true,
    val includeLocationCheck: Boolean = true,
    val includeDnsLeakCheck: Boolean = true,
    val includeWebRtcCheck: Boolean = true,
    val includeTlsFingerprintCheck: Boolean = true,
    val includeTimingAnalysis: Boolean = true,
    val includeIcmpSpoofingCheck: Boolean = false,
    val includeIpComparisonCheck: Boolean = true,
    val includeRttTriangulationCheck: Boolean = false,
    val includeCdnPullingCheck: Boolean = false,
    val includeNativeSignsCheck: Boolean = true,
    val includeCallTransportCheck: Boolean = false,
    val bypassScanOptions: BypassScanOptions = BypassScanOptions(),
    val resolverConfig: DetectionResolverConfig = DetectionResolverConfig(),
    val encryptedDnsEnabled: Boolean = false,
    val webRtcProtectionEnabled: Boolean = false,
    val tlsFingerprintProfile: String = "chrome_stable",
)

data class BypassScanOptions(
    val proxyScanEnabled: Boolean = true,
    val xrayApiScanEnabled: Boolean = true,
    val callTransportProbeEnabled: Boolean = true,
    val networkRequestsEnabled: Boolean = true,
    val portRange: BypassPortRange = BypassPortRange.Popular,
)

private const val MaxCustomScanPort = 65_535

sealed interface BypassPortRange {
    data object Popular : BypassPortRange

    data object Extended : BypassPortRange

    data object Full : BypassPortRange

    data class Custom(
        val start: Int,
        val end: Int,
    ) : BypassPortRange {
        val ports: IntRange?
            get() = (start..end).takeIf { start >= 1 && start <= end && end <= MaxCustomScanPort }
    }
}

enum class DetectionStage {
    GEO_IP,
    DIRECT_SIGNS,
    INDIRECT_SIGNS,
    LOCATION_SIGNALS,
    BYPASS,
    DNS_LEAK,
    WEBRTC_LEAK,
    TLS_FINGERPRINT,
    TIMING_ANALYSIS,
    ICMP_SPOOFING,
    IP_COMPARISON,
    RTT_TRIANGULATION,
    CDN_PULLING,
    NATIVE_SIGNS,
    CALL_TRANSPORT,
}

data class DetectionProgress(
    val stage: DetectionStage,
    val label: String,
    val detail: String,
    val completedStages: Set<DetectionStage> = emptySet(),
)

interface GeoIpCheckerPort {
    suspend fun check(resolverConfig: DetectionResolverConfig = DetectionResolverConfig()): CategoryResult
}

interface DirectSignsCheckerPort {
    suspend fun check(
        context: Context,
        excludePackage: String?,
    ): CategoryResult
}

interface IndirectSignsCheckerPort {
    fun check(context: Context): CategoryResult
}

interface LocationSignalsCheckerPort {
    fun check(context: Context): CategoryResult
}

interface BypassCheckerPort {
    suspend fun check(
        excludePorts: Set<Int>,
        options: BypassScanOptions = BypassScanOptions(),
        onProgress: (suspend (BypassChecker.Progress) -> Unit)?,
    ): BypassResult
}

interface DnsLeakCheckerPort {
    suspend fun check(
        context: Context,
        encryptedDnsEnabled: Boolean,
    ): CategoryResult
}

interface WebRtcLeakCheckerPort {
    suspend fun check(webRtcProtectionEnabled: Boolean): CategoryResult
}

interface TlsFingerprintCheckerPort {
    suspend fun check(tlsFingerprintProfile: String): CategoryResult
}

interface TimingAnalysisCheckerPort {
    suspend fun check(): CategoryResult
}

interface IcmpSpoofingCheckerPort {
    suspend fun check(homeRoutedRoaming: Boolean): IcmpSpoofingResult
}

interface IpComparisonCheckerPort {
    suspend fun check(resolverConfig: DetectionResolverConfig = DetectionResolverConfig()): IpComparisonResult
}

interface RttTriangulationCheckerPort {
    suspend fun check(homeCountryIso: String?): RttTriangulationResult
}

interface CdnPullingCheckerPort {
    suspend fun check(
        enabled: Boolean,
        resolverConfig: DetectionResolverConfig = DetectionResolverConfig(),
    ): CdnPullingResult
}

interface NativeSignsCheckerPort {
    fun check(enabled: Boolean): NativeSignsResult
}

interface CallTransportCheckerPort {
    suspend fun check(proxyEndpoint: ProxyEndpoint?): CallTransportResult
}

interface DetectionVerdictEvaluator {
    fun evaluate(
        geoIp: CategoryResult,
        directSigns: CategoryResult,
        indirectSigns: CategoryResult,
        locationSignals: CategoryResult,
        bypassResult: BypassResult,
        icmpSpoofing: IcmpSpoofingResult?,
        ipComparison: IpComparisonResult?,
        rttTriangulation: RttTriangulationResult?,
        cdnPulling: CdnPullingResult?,
        ipConsensus: IpConsensusResult?,
        nativeSigns: NativeSignsResult?,
    ): Verdict

    fun explain(
        geoIp: CategoryResult,
        directSigns: CategoryResult,
        indirectSigns: CategoryResult,
        locationSignals: CategoryResult,
        bypassResult: BypassResult,
        icmpSpoofing: IcmpSpoofingResult?,
        ipComparison: IpComparisonResult?,
        rttTriangulation: RttTriangulationResult?,
        cdnPulling: CdnPullingResult?,
        ipConsensus: IpConsensusResult?,
        nativeSigns: NativeSignsResult?,
    ): VerdictExplanation =
        VerdictExplanation(
            verdict =
                evaluate(
                    geoIp = geoIp,
                    directSigns = directSigns,
                    indirectSigns = indirectSigns,
                    locationSignals = locationSignals,
                    bypassResult = bypassResult,
                    icmpSpoofing = icmpSpoofing,
                    ipComparison = ipComparison,
                    rttTriangulation = rttTriangulation,
                    cdnPulling = cdnPulling,
                    ipConsensus = ipConsensus,
                    nativeSigns = nativeSigns,
                ),
            ruleApplied = "legacy",
            summary = "Legacy verdict evaluator",
        )
}

interface DetectionCheckRunner {
    suspend fun run(
        context: Context,
        config: DetectionRunnerConfig = DetectionRunnerConfig(),
        onProgress: (suspend (DetectionProgress) -> Unit)? = null,
    ): DetectionCheckResult
}
