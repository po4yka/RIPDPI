package com.poyka.ripdpi.core

import com.poyka.ripdpi.data.DefaultRelayLocalSocksHost
import com.poyka.ripdpi.data.DefaultRelayLocalSocksPort
import com.poyka.ripdpi.data.RelayCongestionControlBbr
import com.poyka.ripdpi.data.RelayKindOff
import com.poyka.ripdpi.data.RelayVlessTransportRealityTcp
import com.poyka.ripdpi.data.SecretString
import com.poyka.ripdpi.data.strategy.ActivationFilterModel
import com.poyka.ripdpi.data.strategy.DefaultAdaptiveFakeTtlDelta
import com.poyka.ripdpi.data.strategy.DefaultAdaptiveFakeTtlFallback
import com.poyka.ripdpi.data.strategy.DefaultAdaptiveFakeTtlMax
import com.poyka.ripdpi.data.strategy.DefaultAdaptiveFakeTtlMin
import com.poyka.ripdpi.data.strategy.DefaultAdaptiveFallbackCachePrefixV4
import com.poyka.ripdpi.data.strategy.DefaultAdaptiveFallbackCacheTtlSeconds
import com.poyka.ripdpi.data.strategy.DefaultEntropyPaddingMax
import com.poyka.ripdpi.data.strategy.DefaultEntropyPaddingTargetPermil
import com.poyka.ripdpi.data.strategy.DefaultEvolutionCooldownAfterFailures
import com.poyka.ripdpi.data.strategy.DefaultEvolutionCooldownMs
import com.poyka.ripdpi.data.strategy.DefaultEvolutionDecayHalfLifeMs
import com.poyka.ripdpi.data.strategy.DefaultEvolutionEpsilon
import com.poyka.ripdpi.data.strategy.DefaultEvolutionExperimentTtlMs
import com.poyka.ripdpi.data.strategy.DefaultFakeOffsetMarker
import com.poyka.ripdpi.data.strategy.DefaultFakeSni
import com.poyka.ripdpi.data.strategy.DefaultHostAutolearnMaxHosts
import com.poyka.ripdpi.data.strategy.DefaultHostAutolearnPenaltyTtlHours
import com.poyka.ripdpi.data.strategy.DefaultShannonEntropyTargetPermil
import com.poyka.ripdpi.data.strategy.EntropyModeDisabled
import com.poyka.ripdpi.data.strategy.FakePayloadProfileCompatDefault
import com.poyka.ripdpi.data.strategy.FakeTlsSourceProfile
import com.poyka.ripdpi.data.strategy.QuicFakeProfileDisabled
import com.poyka.ripdpi.data.strategy.QuicInitialModeRouteAndCache
import com.poyka.ripdpi.data.strategy.TcpChainStepModel
import com.poyka.ripdpi.data.strategy.TlsFingerprintProfileChromeStable
import com.poyka.ripdpi.data.strategy.UdpChainStepModel
import com.poyka.ripdpi.data.strategy.canonicalDefaultTcpChainSteps
import com.poyka.ripdpi.data.warp.DefaultWarpLocalSocksPort
import com.poyka.ripdpi.data.warp.DefaultWarpManualEndpointPort
import com.poyka.ripdpi.data.warp.DefaultWarpScannerMaxRttMs
import com.poyka.ripdpi.data.warp.DefaultWarpScannerParallelism
import com.poyka.ripdpi.data.warp.WarpAmneziaPresetOff
import com.poyka.ripdpi.data.warp.WarpEndpointSelectionAutomatic
import com.poyka.ripdpi.data.warp.WarpRouteModeOff
import com.poyka.ripdpi.data.wireguard.AmneziaWgV3Parameters
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

data class RipDpiListenConfig(
    val ip: String = "127.0.0.1",
    val port: Int = 1080,
    val maxConnections: Int = 512,
    val bufferSize: Int = 16384,
    val tcpFastOpen: Boolean = false,
    val defaultTtl: Int = 0,
    val customTtl: Boolean = false,
    val mixed: Boolean = false,
    val authToken: String? = null,
)

data class RipDpiProtocolConfig(
    val resolveDomains: Boolean = true,
    val desyncHttp: Boolean = true,
    val desyncHttps: Boolean = true,
    val desyncUdp: Boolean = false,
    val udpAssociateEnabled: Boolean = true,
)

data class RipDpiChainConfig(
    val groupActivationFilter: ActivationFilterModel = ActivationFilterModel(),
    val tcpSteps: List<TcpChainStepModel> = canonicalDefaultTcpChainSteps(),
    val tcpRotation: RipDpiTcpRotationConfig? = null,
    val udpSteps: List<UdpChainStepModel> = emptyList(),
    val anyProtocol: Boolean = false,
    val payloadDisable: List<String> = emptyList(),
)

data class RipDpiTcpRotationCandidateConfig(
    val tcpSteps: List<TcpChainStepModel> = emptyList(),
)

data class RipDpiTcpRotationConfig(
    val fails: Int = 3,
    val retrans: Int = 3,
    val seq: Int = 65_536,
    val rst: Int = 1,
    val timeSecs: Long = 60,
    val candidates: List<RipDpiTcpRotationCandidateConfig> = emptyList(),
    val cancelOnFailure: Boolean = true,
)

data class RipDpiFakePacketConfig(
    val fakeTtl: Int = 8,
    val adaptiveFakeTtlEnabled: Boolean = false,
    val adaptiveFakeTtlDelta: Int = DefaultAdaptiveFakeTtlDelta,
    val adaptiveFakeTtlMin: Int = DefaultAdaptiveFakeTtlMin,
    val adaptiveFakeTtlMax: Int = DefaultAdaptiveFakeTtlMax,
    val adaptiveFakeTtlFallback: Int = DefaultAdaptiveFakeTtlFallback,
    val fakeSni: String = DefaultFakeSni,
    val httpFakeProfile: String = FakePayloadProfileCompatDefault,
    val fakeTlsSource: String = FakeTlsSourceProfile,
    val fakeTlsSecondaryProfile: String = "",
    val fakeTcpTimestampEnabled: Boolean = false,
    val fakeTcpTimestampDeltaTicks: Int = 0,
    val fakeTlsUseOriginal: Boolean = false,
    val fakeTlsRandomize: Boolean = false,
    val fakeTlsDupSessionId: Boolean = false,
    val fakeTlsPadEncap: Boolean = false,
    val fakeTlsSize: Int = 0,
    val fakeTlsSniMode: String = "fixed",
    val tlsFakeProfile: String = FakePayloadProfileCompatDefault,
    val udpFakeProfile: String = FakePayloadProfileCompatDefault,
    val fakeOffsetMarker: String = DefaultFakeOffsetMarker,
    val oobChar: Char = 'a',
    val dropSack: Boolean = false,
    val md5sig: Boolean = false,
    val tlsMinorEnabled: Boolean = false,
    val tlsMinorValue: Int = 0,
    val windowClamp: Int? = null,
    val wsizeWindow: Int? = null,
    val wsizeScale: Int? = null,
    val stripTimestamps: Boolean = false,
    val ipIdMode: String = "",
    val quicBindLowPort: Boolean = false,
    val quicMigrateAfterHandshake: Boolean = false,
    val entropyMode: String = EntropyModeDisabled,
    val entropyPaddingTargetPermil: Int = DefaultEntropyPaddingTargetPermil,
    val entropyPaddingMax: Int = DefaultEntropyPaddingMax,
    val shannonEntropyTargetPermil: Int = DefaultShannonEntropyTargetPermil,
    val tlsFingerprintProfile: String = TlsFingerprintProfileChromeStable,
)

data class RipDpiParserEvasionConfig(
    val hostMixedCase: Boolean = false,
    val domainMixedCase: Boolean = false,
    val hostRemoveSpaces: Boolean = false,
    val httpMethodEol: Boolean = false,
    val httpMethodSpace: Boolean = false,
    val httpUnixEol: Boolean = false,
    val httpHostPad: Boolean = false,
    val httpHostExtraSpace: Boolean = false,
    val httpHostTab: Boolean = false,
)

data class RipDpiAdaptiveFallbackConfig(
    val enabled: Boolean = true,
    val torst: Boolean = true,
    val tlsErr: Boolean = true,
    val httpRedirect: Boolean = true,
    val connectFailure: Boolean = true,
    val autoSort: Boolean = true,
    val cacheTtlSeconds: Int = DefaultAdaptiveFallbackCacheTtlSeconds,
    val cachePrefixV4: Int = DefaultAdaptiveFallbackCachePrefixV4,
    val strategyEvolution: Boolean = false,
    val evolutionEpsilon: Double = DefaultEvolutionEpsilon,
    val evolutionExperimentTtlMs: Long = DefaultEvolutionExperimentTtlMs,
    val evolutionDecayHalfLifeMs: Long = DefaultEvolutionDecayHalfLifeMs,
    val evolutionCooldownAfterFailures: Int = DefaultEvolutionCooldownAfterFailures,
    val evolutionCooldownMs: Long = DefaultEvolutionCooldownMs,
)

data class RipDpiQuicConfig(
    val initialMode: String = QuicInitialModeRouteAndCache,
    val supportV1: Boolean = true,
    val supportV2: Boolean = true,
    val fakeProfile: String = QuicFakeProfileDisabled,
    val fakeHost: String = "",
)

data class RipDpiHostsConfig(
    val mode: Mode = Mode.Disable,
    val entries: String? = null,
) {
    enum class Mode {
        Disable,
        Blacklist,
        Whitelist,
        ;

        companion object {
            fun fromWireName(name: String): Mode =
                when (name) {
                    "disable" -> Disable
                    "blacklist" -> Blacklist
                    "whitelist" -> Whitelist
                    else -> throw IllegalArgumentException("Unknown hosts mode: $name")
                }
        }

        val wireName: String
            get() =
                when (this) {
                    Disable -> "disable"
                    Blacklist -> "blacklist"
                    Whitelist -> "whitelist"
                }
    }
}

data class RipDpiHostAutolearnConfig(
    val enabled: Boolean = false,
    val penaltyTtlHours: Int = DefaultHostAutolearnPenaltyTtlHours,
    val maxHosts: Int = DefaultHostAutolearnMaxHosts,
    val storePath: String? = null,
    val networkScopeKey: String? = null,
)

data class RipDpiWsTunnelConfig(
    val enabled: Boolean = false,
    val mode: String? = null,
    val fakeSni: String? = null,
    val allowInsecureSni: Boolean = false,
    val cloudflareWorkerUrl: String? = null,
    val cloudflareWorkerCredentialRef: String? = null,
    val cloudflareWorkerBearer: SecretString? = null,
)

@Serializable
data class RipDpiRelayFinalmaskConfig(
    val type: String = com.poyka.ripdpi.data.RelayFinalmaskTypeOff,
    val headerHex: String = "",
    val trailerHex: String = "",
    val randRange: String = "",
    val sudokuSeed: String = "",
    val fragmentPackets: Int = 0,
    val fragmentMinBytes: Int = 0,
    val fragmentMaxBytes: Int = 0,
)

@Serializable
data class RipDpiRelayConfig(
    val enabled: Boolean = false,
    val kind: String = RelayKindOff,
    val profileId: String = "",
    val outboundBindIp: String = "",
    val server: String = "",
    val serverPort: Int = 443,
    val serverName: String = "",
    val hysteriaPortHopping: com.poyka.ripdpi.data.relay.Hysteria2PortHopping? = null,
    val hysteriaRealm: com.poyka.ripdpi.data.relay.Hysteria2Realm? = null,
    val realityPublicKey: String = "",
    val realityShortId: String = "",
    val vlessFlow: String = com.poyka.ripdpi.data.relay.RelayVlessFlowVision,
    val vlessTransport: String = RelayVlessTransportRealityTcp,
    val xhttpPath: String = "",
    val xhttpHost: String = "",
    val xhttpMode: String = com.poyka.ripdpi.data.relay.RelayXhttpModeAuto,
    val xhttpMaxConnections: Int? = null,
    val vlessMuxProtocol: String = "",
    val vlessMuxMaxConcurrentStreams: Int = 0,
    val vlessMuxPerConnectionKbps: Int = 0,
    val vlessMuxPaddingMax: Int = 0,
    val cloudflareTunnelMode: String = com.poyka.ripdpi.data.RelayCloudflareTunnelModeConsumeExisting,
    val cloudflarePublishLocalOriginUrl: String = "",
    val cloudflareCredentialsRef: String = "",
    val chainEntryServer: String = "",
    val chainEntryPort: Int = 443,
    val chainEntryServerName: String = "",
    val chainEntryPublicKey: String = "",
    val chainEntryShortId: String = "",
    val chainEntryProfileId: String = "",
    val chainExitServer: String = "",
    val chainExitPort: Int = 443,
    val chainExitServerName: String = "",
    val chainExitPublicKey: String = "",
    val chainExitShortId: String = "",
    val chainExitProfileId: String = "",
    val chainMiddleProfileIds: List<String> = emptyList(),
    val masqueUrl: String = "",
    val masqueTcpProtocol: String = "http2",
    val masqueUseHttp2Fallback: Boolean = true,
    val masqueCloudflareGeohashEnabled: Boolean = false,
    val tuicZeroRtt: Boolean = false,
    val tuicCongestionControl: String = RelayCongestionControlBbr,
    val tuicRootCertificatePem: String? = null,
    val trojanRootCertificatePem: String? = null,
    val masqueRootCertificatePem: String? = null,
    val tuicAlpn: String? = null,
    val shadowTlsInnerProfileId: String = "",
    val naivePath: String = "",
    val mieruProtocol: String = com.poyka.ripdpi.data.RelayMieruProtocolTcp,
    val mieruMultiplexing: String = com.poyka.ripdpi.data.RelayMieruMultiplexingMiddle,
    val mieruMtu: Int = com.poyka.ripdpi.data.RelayMieruMtuDefault,
    val mieruHandshakeMode: String? = null,
    val mieruTrafficPattern: com.poyka.ripdpi.data.relay.MieruTrafficPattern? = null,
    val sshAuthType: String = com.poyka.ripdpi.data.RelaySshAuthTypePassword,
    val sshHostKeyFingerprint: String = "",
    val sshStrictHostKey: Boolean = false,
    val appsScriptScriptIds: List<String> = emptyList(),
    val appsScriptGoogleIp: String = "",
    val appsScriptFrontDomain: String = "",
    val appsScriptSniHosts: List<String> = emptyList(),
    val appsScriptVerifySsl: Boolean = com.poyka.ripdpi.data.DefaultRelayAppsScriptVerifySsl,
    val appsScriptParallelRelay: Boolean = false,
    val appsScriptDirectHosts: List<String> = emptyList(),
    val ptBridgeLine: String = "",
    val ptWebTunnelUrl: String = "",
    val ptSnowflakeBrokerUrl: String = "",
    val ptSnowflakeFrontDomain: String = "",
    val localSocksHost: String = DefaultRelayLocalSocksHost,
    val localSocksPort: Int = DefaultRelayLocalSocksPort,
    @Transient val localSocksCredentials: LocalSocksCredentials? = null,
    val udpEnabled: Boolean = false,
    val tcpFallbackEnabled: Boolean = true,
    val finalmask: RipDpiRelayFinalmaskConfig = RipDpiRelayFinalmaskConfig(),
)

@Serializable
data class RipDpiWarpManualEndpointConfig(
    val host: String = "",
    val ipv4: String = "",
    val ipv6: String = "",
    val port: Int = DefaultWarpManualEndpointPort,
)

@Serializable
data class RipDpiWarpAmneziaConfig(
    @Required
    val wireProfile: String = "awg-3.1-ranges-v1",
    @Required
    val enabled: Boolean = false,
    @Required
    val jc: Int = 0,
    @Required
    val jmin: Int = 0,
    @Required
    val jmax: Int = 0,
    @Required
    val h1: String = "1",
    @Required
    val h2: String = "2",
    @Required
    val h3: String = "3",
    @Required
    val h4: String = "4",
    @Required
    val s1: Int = 0,
    @Required
    val s2: Int = 0,
    @Required
    val s3: Int = 0,
    @Required
    val s4: Int = 0,
    val i1: String = "",
    val i2: String = "",
    val i3: String = "",
    val i4: String = "",
    val i5: String = "",
    val presharedKey: String = "",
    val persistentKeepalive: Int = 25,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val v3: AmneziaWgV3Parameters = AmneziaWgV3Parameters(),
)

@Serializable
data class RipDpiWarpConfig(
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val awgDnsServers: List<String> = emptyList(),
    val enabled: Boolean = false,
    val routeMode: String = WarpRouteModeOff,
    val routeHosts: String = "",
    val builtInRulesEnabled: Boolean = true,
    val endpointSelectionMode: String = WarpEndpointSelectionAutomatic,
    val manualEndpoint: RipDpiWarpManualEndpointConfig = RipDpiWarpManualEndpointConfig(),
    val scannerEnabled: Boolean = true,
    val scannerParallelism: Int = DefaultWarpScannerParallelism,
    val scannerMaxRttMs: Int = DefaultWarpScannerMaxRttMs,
    val amneziaPreset: String = WarpAmneziaPresetOff,
    val amnezia: RipDpiWarpAmneziaConfig = RipDpiWarpAmneziaConfig(),
    val localSocksHost: String = "127.0.0.1",
    val localSocksPort: Int = DefaultWarpLocalSocksPort,
)
