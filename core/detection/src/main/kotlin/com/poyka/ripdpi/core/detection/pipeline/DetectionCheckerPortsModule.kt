package com.poyka.ripdpi.core.detection.pipeline

import com.poyka.ripdpi.core.detection.BypassCheckerPort
import com.poyka.ripdpi.core.detection.CallTransportCheckerPort
import com.poyka.ripdpi.core.detection.CdnPullingCheckerPort
import com.poyka.ripdpi.core.detection.DetectionCheckRunner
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
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DetectionCheckerPortsModule {
    @Binds
    @Singleton
    abstract fun bindDetectionCheckRunner(runner: DefaultDetectionCheckRunner): DetectionCheckRunner

    @Binds
    abstract fun bindGeoIpCheckerPort(checker: DefaultGeoIpCheckerPort): GeoIpCheckerPort

    @Binds
    abstract fun bindDirectSignsCheckerPort(checker: DefaultDirectSignsCheckerPort): DirectSignsCheckerPort

    @Binds
    abstract fun bindIndirectSignsCheckerPort(checker: DefaultIndirectSignsCheckerPort): IndirectSignsCheckerPort

    @Binds
    abstract fun bindLocationSignalsCheckerPort(checker: DefaultLocationSignalsCheckerPort): LocationSignalsCheckerPort

    @Binds
    abstract fun bindBypassCheckerPort(checker: DefaultBypassCheckerPort): BypassCheckerPort

    @Binds
    abstract fun bindDnsLeakCheckerPort(checker: DefaultDnsLeakCheckerPort): DnsLeakCheckerPort

    @Binds
    abstract fun bindWebRtcLeakCheckerPort(checker: DefaultWebRtcLeakCheckerPort): WebRtcLeakCheckerPort

    @Binds
    abstract fun bindTlsFingerprintCheckerPort(checker: DefaultTlsFingerprintCheckerPort): TlsFingerprintCheckerPort

    @Binds
    abstract fun bindTimingAnalysisCheckerPort(checker: DefaultTimingAnalysisCheckerPort): TimingAnalysisCheckerPort

    @Binds
    abstract fun bindIcmpSpoofingCheckerPort(checker: DefaultIcmpSpoofingCheckerPort): IcmpSpoofingCheckerPort

    @Binds
    abstract fun bindIpComparisonCheckerPort(checker: DefaultIpComparisonCheckerPort): IpComparisonCheckerPort

    @Binds
    abstract fun bindRttTriangulationCheckerPort(
        checker: DefaultRttTriangulationCheckerPort,
    ): RttTriangulationCheckerPort

    @Binds
    abstract fun bindCdnPullingCheckerPort(checker: DefaultCdnPullingCheckerPort): CdnPullingCheckerPort

    @Binds
    abstract fun bindNativeSignsCheckerPort(checker: DefaultNativeSignsCheckerPort): NativeSignsCheckerPort

    @Binds
    abstract fun bindCallTransportCheckerPort(checker: DefaultCallTransportCheckerPort): CallTransportCheckerPort

    @Binds
    abstract fun bindDetectionVerdictEvaluator(evaluator: DefaultDetectionVerdictEvaluator): DetectionVerdictEvaluator
}
