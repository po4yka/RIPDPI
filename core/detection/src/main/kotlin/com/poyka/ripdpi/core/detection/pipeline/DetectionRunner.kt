package com.poyka.ripdpi.core.detection.pipeline

import android.content.Context
import com.poyka.ripdpi.core.detection.BypassCheckerPort
import com.poyka.ripdpi.core.detection.CallTransportCheckerPort
import com.poyka.ripdpi.core.detection.CdnPullingCheckerPort
import com.poyka.ripdpi.core.detection.DetectionCheckResult
import com.poyka.ripdpi.core.detection.DetectionCheckRunner
import com.poyka.ripdpi.core.detection.DetectionProgress
import com.poyka.ripdpi.core.detection.DetectionRunnerConfig
import com.poyka.ripdpi.core.detection.DetectionVerdictEvaluator
import com.poyka.ripdpi.core.detection.DirectSignsCheckerPort
import com.poyka.ripdpi.core.detection.DnsLeakCheckerPort
import com.poyka.ripdpi.core.detection.GeoIpCheckerPort
import com.poyka.ripdpi.core.detection.IcmpSpoofingCheckerPort
import com.poyka.ripdpi.core.detection.IndirectSignsCheckerPort
import com.poyka.ripdpi.core.detection.IpComparisonCheckerPort
import com.poyka.ripdpi.core.detection.LocationSignalsCheckerPort
import com.poyka.ripdpi.core.detection.NativeSignsCheckerPort
import com.poyka.ripdpi.core.detection.RttTriangulationCheckerPort
import com.poyka.ripdpi.core.detection.TimingAnalysisCheckerPort
import com.poyka.ripdpi.core.detection.TlsFingerprintCheckerPort
import com.poyka.ripdpi.core.detection.WebRtcLeakCheckerPort
import com.poyka.ripdpi.data.runtime.AppCoroutineDispatchers
import javax.inject.Inject
import javax.inject.Singleton

@Suppress("LongParameterList")
@Singleton
class DefaultDetectionCheckRunner
    @Inject
    constructor(
        geoIpChecker: GeoIpCheckerPort,
        directSignsChecker: DirectSignsCheckerPort,
        indirectSignsChecker: IndirectSignsCheckerPort,
        locationSignalsChecker: LocationSignalsCheckerPort,
        bypassChecker: BypassCheckerPort,
        dnsLeakChecker: DnsLeakCheckerPort,
        webRtcLeakChecker: WebRtcLeakCheckerPort,
        tlsFingerprintChecker: TlsFingerprintCheckerPort,
        timingAnalysisChecker: TimingAnalysisCheckerPort,
        icmpSpoofingChecker: IcmpSpoofingCheckerPort,
        ipComparisonChecker: IpComparisonCheckerPort,
        rttTriangulationChecker: RttTriangulationCheckerPort,
        cdnPullingChecker: CdnPullingCheckerPort,
        nativeSignsChecker: NativeSignsCheckerPort,
        callTransportChecker: CallTransportCheckerPort,
        verdictEvaluator: DetectionVerdictEvaluator,
        dispatchers: AppCoroutineDispatchers,
    ) : DetectionCheckRunner {
        private val scheduler =
            DetectionPipelineScheduler(
                dispatchers = dispatchers,
                geoIpChecker = geoIpChecker,
                directSignsChecker = directSignsChecker,
                indirectSignsChecker = indirectSignsChecker,
                locationSignalsChecker = locationSignalsChecker,
                bypassChecker = bypassChecker,
                dnsLeakChecker = dnsLeakChecker,
                webRtcLeakChecker = webRtcLeakChecker,
                tlsFingerprintChecker = tlsFingerprintChecker,
                timingAnalysisChecker = timingAnalysisChecker,
                icmpSpoofingChecker = icmpSpoofingChecker,
                ipComparisonChecker = ipComparisonChecker,
                rttTriangulationChecker = rttTriangulationChecker,
                cdnPullingChecker = cdnPullingChecker,
                nativeSignsChecker = nativeSignsChecker,
                callTransportChecker = callTransportChecker,
            )
        private val resultAssembler = DetectionPipelineResultAssembler(verdictEvaluator)

        override suspend fun run(
            context: Context,
            config: DetectionRunnerConfig,
            onProgress: (suspend (DetectionProgress) -> Unit)?,
        ): DetectionCheckResult =
            resultAssembler.assemble(
                scheduler.runChecks(
                    context = context,
                    config = config,
                    onProgress = onProgress,
                ),
                config = config,
            )
    }

object DetectionRunner {
    private fun defaultRunner(dispatchers: AppCoroutineDispatchers): DetectionCheckRunner =
        DefaultDetectionCheckRunner(
            geoIpChecker = DefaultGeoIpCheckerPort(dispatchers),
            directSignsChecker = DefaultDirectSignsCheckerPort(),
            indirectSignsChecker = DefaultIndirectSignsCheckerPort(),
            locationSignalsChecker = DefaultLocationSignalsCheckerPort(),
            bypassChecker = DefaultBypassCheckerPort(dispatchers),
            dnsLeakChecker = DefaultDnsLeakCheckerPort(dispatchers),
            webRtcLeakChecker = DefaultWebRtcLeakCheckerPort(dispatchers),
            tlsFingerprintChecker = DefaultTlsFingerprintCheckerPort(dispatchers),
            timingAnalysisChecker = DefaultTimingAnalysisCheckerPort(dispatchers),
            icmpSpoofingChecker = DefaultIcmpSpoofingCheckerPort(dispatchers),
            ipComparisonChecker = DefaultIpComparisonCheckerPort(dispatchers),
            rttTriangulationChecker = DefaultRttTriangulationCheckerPort(dispatchers),
            cdnPullingChecker = DefaultCdnPullingCheckerPort(dispatchers),
            nativeSignsChecker = DefaultNativeSignsCheckerPort(),
            callTransportChecker = DefaultCallTransportCheckerPort(dispatchers),
            verdictEvaluator = DefaultDetectionVerdictEvaluator(),
            dispatchers = dispatchers,
        )

    suspend fun run(
        dispatchers: AppCoroutineDispatchers,
        context: Context,
        config: DetectionRunnerConfig = DetectionRunnerConfig(),
        onProgress: (suspend (DetectionProgress) -> Unit)? = null,
    ): DetectionCheckResult =
        defaultRunner(dispatchers).run(
            context = context,
            config = config,
            onProgress = onProgress,
        )
}
