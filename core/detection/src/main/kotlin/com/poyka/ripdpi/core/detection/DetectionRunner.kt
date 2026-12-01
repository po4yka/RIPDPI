package com.poyka.ripdpi.core.detection

import android.content.Context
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
