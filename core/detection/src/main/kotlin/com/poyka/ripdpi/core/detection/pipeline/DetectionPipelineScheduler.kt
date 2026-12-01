@file:Suppress("CyclomaticComplexMethod", "ReturnCount", "LongMethod")

package com.poyka.ripdpi.core.detection.pipeline

import android.content.Context
import com.poyka.ripdpi.core.detection.BypassCheckerPort
import com.poyka.ripdpi.core.detection.CallTransportCheckerPort
import com.poyka.ripdpi.core.detection.CategoryResult
import com.poyka.ripdpi.core.detection.CdnPullingCheckerPort
import com.poyka.ripdpi.core.detection.DetectionProgress
import com.poyka.ripdpi.core.detection.DetectionRunnerConfig
import com.poyka.ripdpi.core.detection.DetectionStage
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
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

@Suppress("LongParameterList")
internal class DetectionPipelineScheduler(
    private val dispatchers: AppCoroutineDispatchers,
    private val geoIpChecker: GeoIpCheckerPort,
    private val directSignsChecker: DirectSignsCheckerPort,
    private val indirectSignsChecker: IndirectSignsCheckerPort,
    private val locationSignalsChecker: LocationSignalsCheckerPort,
    private val bypassChecker: BypassCheckerPort,
    private val dnsLeakChecker: DnsLeakCheckerPort,
    private val webRtcLeakChecker: WebRtcLeakCheckerPort,
    private val tlsFingerprintChecker: TlsFingerprintCheckerPort,
    private val timingAnalysisChecker: TimingAnalysisCheckerPort,
    private val icmpSpoofingChecker: IcmpSpoofingCheckerPort,
    private val ipComparisonChecker: IpComparisonCheckerPort,
    private val rttTriangulationChecker: RttTriangulationCheckerPort,
    private val cdnPullingChecker: CdnPullingCheckerPort,
    private val nativeSignsChecker: NativeSignsCheckerPort,
    private val callTransportChecker: CallTransportCheckerPort,
) {
    suspend fun runChecks(
        context: Context,
        config: DetectionRunnerConfig,
        onProgress: (suspend (DetectionProgress) -> Unit)?,
    ): DetectionPipelineOutputs =
        coroutineScope {
            val reporter = DetectionProgressReporter(onProgress)
            val excludePackage = config.ownPackageName ?: context.packageName
            val excludePorts = setOfNotNull(config.ownProxyPort)

            val geoIpDeferred =
                if (config.networkRequestsEnabled && config.includeGeoIpCheck) {
                    async {
                        reporter.started(DetectionStage.GEO_IP)
                        geoIpChecker.check(config.resolverConfig).also {
                            reporter.completed(DetectionStage.GEO_IP)
                        }
                    }
                } else {
                    null
                }
            val directSignsDeferred =
                async {
                    reporter.started(DetectionStage.DIRECT_SIGNS)
                    withContext(dispatchers.io) { directSignsChecker.check(context, excludePackage) }.also {
                        reporter.completed(DetectionStage.DIRECT_SIGNS)
                    }
                }
            val indirectSignsDeferred =
                async {
                    reporter.started(DetectionStage.INDIRECT_SIGNS)
                    withContext(dispatchers.io) { indirectSignsChecker.check(context) }.also {
                        reporter.completed(DetectionStage.INDIRECT_SIGNS)
                    }
                }
            val locationSignalsDeferred =
                if (config.includeLocationCheck) {
                    async {
                        reporter.started(DetectionStage.LOCATION_SIGNALS)
                        withContext(dispatchers.io) { locationSignalsChecker.check(context) }.also {
                            reporter.completed(DetectionStage.LOCATION_SIGNALS)
                        }
                    }
                } else {
                    null
                }
            val bypassDeferred =
                if (config.includeBypassCheck) {
                    async {
                        bypassChecker
                            .check(
                                excludePorts = excludePorts,
                                options =
                                    config.bypassScanOptions.copy(
                                        networkRequestsEnabled =
                                            config.networkRequestsEnabled &&
                                                config.bypassScanOptions.networkRequestsEnabled,
                                    ),
                                onProgress = reporter::bypassProgress,
                            ).also {
                                reporter.completed(DetectionStage.BYPASS)
                            }
                    }
                } else {
                    null
                }
            val dnsLeakDeferred =
                if (config.includeDnsLeakCheck) {
                    async {
                        dnsLeakChecker.check(context, config.encryptedDnsEnabled).also {
                            reporter.completed(DetectionStage.DNS_LEAK)
                        }
                    }
                } else {
                    null
                }
            val webRtcDeferred =
                if (config.networkRequestsEnabled && config.includeWebRtcCheck) {
                    async {
                        webRtcLeakChecker.check(config.webRtcProtectionEnabled).also {
                            reporter.completed(DetectionStage.WEBRTC_LEAK)
                        }
                    }
                } else {
                    null
                }
            val tlsFingerprintDeferred =
                if (config.includeTlsFingerprintCheck) {
                    async {
                        tlsFingerprintChecker.check(config.tlsFingerprintProfile).also {
                            reporter.completed(DetectionStage.TLS_FINGERPRINT)
                        }
                    }
                } else {
                    null
                }
            val ipComparisonDeferred =
                if (config.networkRequestsEnabled && config.includeIpComparisonCheck) {
                    async {
                        reporter.started(DetectionStage.IP_COMPARISON)
                        ipComparisonChecker.check(config.resolverConfig).also {
                            reporter.completed(DetectionStage.IP_COMPARISON)
                        }
                    }
                } else {
                    null
                }
            val cdnPullingDeferred =
                if (config.networkRequestsEnabled && config.includeCdnPullingCheck) {
                    async {
                        reporter.started(DetectionStage.CDN_PULLING)
                        cdnPullingChecker
                            .check(
                                enabled = true,
                                resolverConfig = config.resolverConfig,
                            ).also {
                                reporter.completed(DetectionStage.CDN_PULLING)
                            }
                    }
                } else {
                    null
                }
            val nativeSignsDeferred =
                if (config.includeNativeSignsCheck) {
                    async {
                        reporter.started(DetectionStage.NATIVE_SIGNS)
                        withContext(dispatchers.io) { nativeSignsChecker.check(enabled = true) }.also {
                            reporter.completed(DetectionStage.NATIVE_SIGNS)
                        }
                    }
                } else {
                    null
                }

            val geoIp = geoIpDeferred?.await() ?: DetectionDisabledResults.geoIp()
            val directSigns = directSignsDeferred.await()
            val indirectSigns = indirectSignsDeferred.await()
            val locationSignals = locationSignalsDeferred?.await()
            val bypassResult = bypassDeferred?.await()
            val icmpSpoofing =
                if (config.networkRequestsEnabled && config.includeIcmpSpoofingCheck) {
                    reporter.started(DetectionStage.ICMP_SPOOFING)
                    icmpSpoofingChecker
                        .check(homeRoutedRoaming = locationSignals.isHomeRoutedRoaming())
                        .also {
                            reporter.completed(DetectionStage.ICMP_SPOOFING)
                        }
                } else {
                    null
                }
            val rttTriangulation =
                if (config.networkRequestsEnabled && config.includeRttTriangulationCheck) {
                    reporter.started(DetectionStage.RTT_TRIANGULATION)
                    rttTriangulationChecker
                        .check(homeCountryIso = locationSignals.homeCountryIso())
                        .also {
                            reporter.completed(DetectionStage.RTT_TRIANGULATION)
                        }
                } else {
                    null
                }
            val callTransport =
                if (config.networkRequestsEnabled && config.includeCallTransportCheck) {
                    reporter.started(DetectionStage.CALL_TRANSPORT)
                    callTransportChecker
                        .check(proxyEndpoint = bypassResult?.proxyEndpoint)
                        .also {
                            reporter.completed(DetectionStage.CALL_TRANSPORT)
                        }
                } else {
                    null
                }

            val timingDeferred =
                if (config.networkRequestsEnabled && config.includeTimingAnalysis) {
                    async {
                        timingAnalysisChecker.check().also {
                            reporter.completed(DetectionStage.TIMING_ANALYSIS)
                        }
                    }
                } else {
                    null
                }

            DetectionPipelineOutputs(
                geoIp = geoIp,
                directSigns = directSigns,
                indirectSigns = indirectSigns,
                locationSignals = locationSignals,
                bypassResult = bypassResult,
                dnsLeak = dnsLeakDeferred?.await(),
                webRtcLeak = webRtcDeferred?.await(),
                tlsFingerprint = tlsFingerprintDeferred?.await(),
                timingAnalysis = timingDeferred?.await(),
                icmpSpoofing = icmpSpoofing,
                ipComparison = ipComparisonDeferred?.await(),
                rttTriangulation = rttTriangulation,
                cdnPulling = cdnPullingDeferred?.await(),
                nativeSigns = nativeSignsDeferred?.await(),
                callTransport = callTransport,
            )
        }

    private fun CategoryResult?.isHomeRoutedRoaming(): Boolean {
        if (this == null) return false
        if (findings.any { it.description == "home_routed_roaming:true" }) return true
        val hasRussianNetwork = findings.any { it.description == "network_mcc_ru:true" }
        val hasRoaming = findings.any { it.description == "Roaming: yes" }
        val simMcc =
            findings.firstNotNullOfOrNull { finding ->
                SIM_MCC_REGEX.find(finding.description)?.groupValues?.get(1)
            }
        return hasRussianNetwork && hasRoaming && simMcc != null && simMcc != RUSSIA_MCC
    }

    private fun CategoryResult?.homeCountryIso(): String? {
        if (this == null) return null
        if (findings.any { it.description == "network_mcc_ru:true" }) return "RU"
        val mcc =
            findings.firstNotNullOfOrNull { finding ->
                NETWORK_MCC_REGEX.find(finding.description)?.groupValues?.get(1)
            }
        return when (mcc) {
            RUSSIA_MCC -> "RU"
            null -> null
            else -> "OTHER"
        }
    }

    private companion object {
        private const val RUSSIA_MCC = "250"
        private val SIM_MCC_REGEX = Regex("""SIM MCC: (\d{3})""")
        private val NETWORK_MCC_REGEX = Regex("""Network MCC: (\d{3})""")
    }
}
