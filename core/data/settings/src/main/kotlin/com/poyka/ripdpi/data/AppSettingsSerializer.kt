package com.poyka.ripdpi.data

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.Serializer
import com.google.protobuf.InvalidProtocolBufferException
import com.poyka.ripdpi.data.dns.canonicalDefaultEncryptedDnsSettings
import com.poyka.ripdpi.data.strategy.AppRoutingPolicyModePrompt
import com.poyka.ripdpi.data.strategy.DefaultAdaptiveFakeTtlDelta
import com.poyka.ripdpi.data.strategy.DefaultAdaptiveFakeTtlFallback
import com.poyka.ripdpi.data.strategy.DefaultAdaptiveFakeTtlMax
import com.poyka.ripdpi.data.strategy.DefaultAdaptiveFakeTtlMin
import com.poyka.ripdpi.data.strategy.DefaultAdaptiveFallbackCachePrefixV4
import com.poyka.ripdpi.data.strategy.DefaultAdaptiveFallbackCacheTtlSeconds
import com.poyka.ripdpi.data.strategy.DefaultAppRoutingRussianPresetId
import com.poyka.ripdpi.data.strategy.DefaultEntropyPaddingMax
import com.poyka.ripdpi.data.strategy.DefaultEvolutionEpsilon
import com.poyka.ripdpi.data.strategy.DefaultFakeOffsetMarker
import com.poyka.ripdpi.data.strategy.DefaultFakeSni
import com.poyka.ripdpi.data.strategy.DefaultHostAutolearnMaxHosts
import com.poyka.ripdpi.data.strategy.DefaultHostAutolearnPenaltyTtlHours
import com.poyka.ripdpi.data.strategy.DhtMitigationModeOff
import com.poyka.ripdpi.data.strategy.EntropyModeDisabled
import com.poyka.ripdpi.data.strategy.FakePayloadProfileCompatDefault
import com.poyka.ripdpi.data.strategy.FakeTlsSniModeFixed
import com.poyka.ripdpi.data.strategy.FakeTlsSourceProfile
import com.poyka.ripdpi.data.strategy.QuicFakeProfileCompatDefault
import com.poyka.ripdpi.data.strategy.QuicInitialModeRouteAndCache
import com.poyka.ripdpi.data.strategy.TlsFingerprintProfileChromeStable
import com.poyka.ripdpi.data.strategy.entropyModeToProto
import com.poyka.ripdpi.data.strategy.setCanonicalDefaultStrategyChains
import com.poyka.ripdpi.data.warp.DefaultWarpManualEndpointPort
import com.poyka.ripdpi.data.warp.DefaultWarpProfileId
import com.poyka.ripdpi.data.warp.DefaultWarpScannerMaxRttMs
import com.poyka.ripdpi.data.warp.DefaultWarpScannerParallelism
import com.poyka.ripdpi.data.warp.WarpAccountKindConsumerFree
import com.poyka.ripdpi.data.warp.WarpEndpointSelectionAutomatic
import com.poyka.ripdpi.data.warp.WarpRouteModeOff
import com.poyka.ripdpi.data.warp.WarpScannerModeAutomatic
import com.poyka.ripdpi.data.warp.WarpSetupStateNotConfigured
import com.poyka.ripdpi.proto.AppSettings
import java.io.InputStream
import java.io.OutputStream

object AppSettingsSerializer : Serializer<AppSettings> {
    private val defaultDns = canonicalDefaultEncryptedDnsSettings()

    override val defaultValue: AppSettings =
        AppSettings
            .newBuilder()
            .setAppTheme("system")
            .setHapticFeedbackDisabled(false)
            .setDynamicColorEnabled(false)
            .setAppLockResetNoticePending(false)
            .setFieldReportEnabled(false)
            .setUiPersona("simple")
            .setRipdpiMode("vpn")
            .setDnsIp(defaultDns.dnsIp)
            .setDnsMode(defaultDns.mode)
            .setDnsProviderId(defaultDns.providerId)
            .setEncryptedDnsProtocol(defaultDns.encryptedDnsProtocol)
            .setEncryptedDnsHost(defaultDns.encryptedDnsHost)
            .setEncryptedDnsPort(defaultDns.encryptedDnsPort)
            .setEncryptedDnsTlsServerName(defaultDns.encryptedDnsTlsServerName)
            .addAllEncryptedDnsBootstrapIps(defaultDns.encryptedDnsBootstrapIps)
            .setEncryptedDnsDohUrl(defaultDns.encryptedDnsDohUrl)
            .setEncryptedDnsOdohProxyUrl("")
            .setEncryptedDnsOdohProxyOperatorId("")
            .setEncryptedDnsOdohTargetHost("")
            .setEncryptedDnsOdohTargetPath("")
            .setEncryptedDnsOdohTargetOperatorId("")
            .setEncryptedDnsOdohConfigSource("")
            .setEncryptedDnsOdohConfigsHex("")
            .setEncryptedDnsOdohConfigsRetrievedAtSecs(0L)
            .setEncryptedDnsOdohConfigsTtlSecs(0L)
            .setProxyIp("127.0.0.1")
            .setProxyPort(1080)
            .setMaxConnections(512)
            .setBufferSize(16384)
            .setFakeTtl(8)
            .setAdaptiveFakeTtlEnabled(false)
            .setAdaptiveFakeTtlDelta(DefaultAdaptiveFakeTtlDelta)
            .setAdaptiveFakeTtlMin(DefaultAdaptiveFakeTtlMin)
            .setAdaptiveFakeTtlMax(DefaultAdaptiveFakeTtlMax)
            .setAdaptiveFakeTtlFallback(DefaultAdaptiveFakeTtlFallback)
            .setFakeSni(DefaultFakeSni)
            .setFakeOffsetMarker(DefaultFakeOffsetMarker)
            .setFakeTlsSource(FakeTlsSourceProfile)
            .setFakeTlsSecondaryProfile("")
            .setFakeTcpTimestampEnabled(false)
            .setFakeTcpTimestampDeltaTicks(0)
            .setFakeTlsSniMode(FakeTlsSniModeFixed)
            .setHttpFakeProfile(FakePayloadProfileCompatDefault)
            .setTlsFakeProfile(FakePayloadProfileCompatDefault)
            .setOobData("a")
            .setDesyncHttp(true)
            .setDesyncHttps(true)
            .setDesyncUdp(true)
            .setDesyncAnyProtocol(false)
            .setUdpFakeProfile(FakePayloadProfileCompatDefault)
            .setHttpMethodEol(false)
            .setHttpUnixEol(false)
            .setHostsMode("disable")
            .setQuicInitialMode(QuicInitialModeRouteAndCache)
            .setQuicSupportV1(true)
            .setQuicSupportV2(true)
            .setQuicFakeProfile(QuicFakeProfileCompatDefault)
            .setQuicFakeHost("")
            .setQuicBindLowPort(false)
            .setQuicMigrateAfterHandshake(false)
            .setHostAutolearnEnabled(true)
            .setHostAutolearnPenaltyTtlHours(DefaultHostAutolearnPenaltyTtlHours)
            .setHostAutolearnMaxHosts(DefaultHostAutolearnMaxHosts)
            .setNetworkStrategyMemoryEnabled(true)
            .setAdaptiveFallbackEnabled(true)
            .setAdaptiveFallbackTorst(true)
            .setAdaptiveFallbackTlsErr(true)
            .setAdaptiveFallbackHttpRedirect(true)
            .setAdaptiveFallbackConnectFailure(true)
            .setAdaptiveFallbackAutoSort(true)
            .setAdaptiveFallbackCacheTtlSeconds(DefaultAdaptiveFallbackCacheTtlSeconds)
            .setAdaptiveFallbackCachePrefixV4(DefaultAdaptiveFallbackCachePrefixV4)
            .setStrategyEvolution(false)
            .setEvolutionEpsilon(DefaultEvolutionEpsilon)
            .setHttpMethodSpace(false)
            .setHttpHostPad(false)
            .setEntropyPaddingTargetPermil(0)
            .setEntropyPaddingMax(DefaultEntropyPaddingMax)
            .setEntropyMode(entropyModeToProto(EntropyModeDisabled))
            .setShannonEntropyTargetPermil(0)
            .setTlsFingerprintProfile(TlsFingerprintProfileChromeStable)
            .setStrategyPackChannel(DefaultStrategyPackChannel)
            .setStrategyPackPinnedId(DefaultStrategyPackPinnedId)
            .setStrategyPackPinnedVersion(DefaultStrategyPackPinnedVersion)
            .setStrategyPackRefreshPolicy(DefaultStrategyPackRefreshPolicy)
            .setStrategyPackAllowRollbackOverride(false)
            .setWarpEnabled(false)
            .setWarpRouteMode(WarpRouteModeOff)
            .setWarpRouteHosts("")
            .setWarpBuiltinRulesEnabled(true)
            .setWarpProfileId(DefaultWarpProfileId)
            .setWarpAccountKind(WarpAccountKindConsumerFree)
            .setWarpZeroTrustOrg("")
            .setWarpSetupState(WarpSetupStateNotConfigured)
            .setWarpLastScannerMode(WarpScannerModeAutomatic)
            .setWarpEndpointSelectionMode(WarpEndpointSelectionAutomatic)
            .setWarpManualEndpointPort(DefaultWarpManualEndpointPort)
            .setWarpScannerEnabled(false)
            .setWarpScannerParallelism(DefaultWarpScannerParallelism)
            .setWarpScannerMaxRttMs(DefaultWarpScannerMaxRttMs)
            .setRelayEnabled(false)
            .setRelayDnsOverTunnelEnabled(true)
            .setRelayKind(RelayKindOff)
            .setRelayProfileId(DefaultRelayProfileId)
            .setRelayCloudflareTunnelMode(RelayCloudflareTunnelModeConsumeExisting)
            .setRelayServerPort(443)
            .setRelayChainEntryPort(443)
            .setRelayChainExitPort(443)
            .setRelayMasqueUseHttp2Fallback(true)
            .setRelayOutboundBindIp("")
            .setRelayLocalSocksHost(DefaultRelayLocalSocksHost)
            .setRelayLocalSocksPort(DefaultRelayLocalSocksPort)
            .setRelayUdpEnabled(false)
            .setRelayTcpFallbackEnabled(true)
            .setRelayFinalmaskType(RelayFinalmaskTypeOff)
            .setRelayAppsScriptVerifySsl(DefaultRelayAppsScriptVerifySsl)
            .setAppIconVariant("default")
            .setAppIconStyle("themed")
            .setWsTunnelWorkerUrl("")
            .setWsTunnelWorkerCredentialRef("")
            .setDiagnosticsMonitorEnabled(true)
            .setDiagnosticsSampleIntervalSeconds(15)
            .setDiagnosticsAutoResumeAfterRawScan(true)
            .setDiagnosticsActiveProfileId("default")
            .setDiagnosticsHistoryRetentionDays(14)
            .setDiagnosticsExportIncludeHistory(true)
            .setCanonicalDefaultStrategyChains()
            .setDetectionCheckColorVisionMode("off")
            .setDetectionCheckProtanopiaVariantUnlocked(false)
            .setDetectionCheckNetworkRequestsEnabled(true)
            .setDetectionCheckCdnPullingMeduzaEnabled(true)
            .setDetectionCheckCallTransportProbeEnabled(false)
            .setDetectionCheckXrayApiScanEnabled(true)
            .setDetectionCheckTunProbeMode("auto")
            .setDetectionCheckPortRangeMode("popular")
            .setDetectionCheckCustomPortStart(1080)
            .setDetectionCheckCustomPortEnd(1090)
            .setDetectionCheckDnsResolverMode("system")
            .setDetectionCheckDnsPreset("custom")
            .setDetectionCheckDnsDirectServers("")
            .setDetectionCheckDnsDohUrl("")
            .setDetectionCheckDnsDohBootstrapIps("")
            .setDpiSuiteConcurrency(100)
            .setDetectionDiagnosticRandomHostnamesEnabled(false)
            .setDetectionDiagnosticTlsKeylogPath("")
            .setExcludeRussianAppsEnabled(true)
            .setAppRoutingPolicyMode(AppRoutingPolicyModePrompt)
            .addAppRoutingEnabledPresetIds(DefaultAppRoutingRussianPresetId)
            .setAntiCorrelationEnabled(false)
            .setDhtMitigationMode(DhtMitigationModeOff)
            .setFullTunnelMode(false)
            .setStartOnBoot(false)
            .build()

    override suspend fun readFrom(input: InputStream): AppSettings {
        try {
            return decodeStoredAppSettings(input.readBytes())
        } catch (e: InvalidProtocolBufferException) {
            throw CorruptionException("Cannot read proto.", e)
        }
    }

    override suspend fun writeTo(
        t: AppSettings,
        output: OutputStream,
    ) {
        output.write(encodeStoredAppSettings(t))
    }
}
