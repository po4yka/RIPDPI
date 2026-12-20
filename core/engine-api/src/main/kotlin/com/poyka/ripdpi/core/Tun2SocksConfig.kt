package com.poyka.ripdpi.core

import com.poyka.ripdpi.core.codec.RipDpiLogContext
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.TunnelStats
import kotlinx.serialization.Required
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

const val defaultTun2SocksTunnelMtu: Int = 1500

const val Tun2SocksConfigSchemaVersion: Int = 4

@Serializable
data class Tun2SocksConfig(
    val tunnelName: String = "tun0",
    val tunnelMtu: Int = defaultTun2SocksTunnelMtu,
    val multiQueue: Boolean = false,
    val tunnelIpv4: String? = null,
    val tunnelIpv6: String? = null,
    val socks5Address: String? = "127.0.0.1",
    val socks5Port: Int?,
    val socks5UnixPath: String? = null,
    val socks5Udp: String? = "udp",
    val socks5UdpAddress: String? = null,
    val socks5Pipeline: Boolean? = null,
    val username: String? = null,
    val password: String? = null,
    val mapdnsAddress: String? = null,
    val mapdnsPort: Int? = null,
    val mapdnsNetwork: String? = null,
    val mapdnsNetmask: String? = null,
    val mapdnsCacheSize: Int? = null,
    val encryptedDnsResolverId: String? = null,
    val encryptedDnsProtocol: String? = null,
    val encryptedDnsHost: String? = null,
    val encryptedDnsPort: Int? = null,
    val encryptedDnsTlsServerName: String? = null,
    val encryptedDnsBootstrapIps: List<String> = emptyList(),
    val encryptedDnsDohUrl: String? = null,
    val encryptedDnsDnscryptProviderName: String? = null,
    val encryptedDnsDnscryptPublicKey: String? = null,
    val encryptedDnsOdohProxyUrl: String? = null,
    val encryptedDnsOdohProxyOperatorId: String? = null,
    val encryptedDnsOdohTargetHost: String? = null,
    val encryptedDnsOdohTargetPath: String? = null,
    val encryptedDnsOdohTargetOperatorId: String? = null,
    val encryptedDnsOdohConfigSource: String? = null,
    val encryptedDnsOdohConfigsHex: String? = null,
    val encryptedDnsOdohConfigsRetrievedAtSecs: Long? = null,
    val encryptedDnsOdohConfigsTtlSecs: Long? = null,
    val encryptedDnsTlsRootsPem: String? = null,
    val dnsQueryTimeoutMs: Int? = null,
    val resolverFallbackActive: Boolean? = null,
    val resolverFallbackReason: String? = null,
    val routeDnsThroughSocks5: Boolean? = null,
    val splitDnsPolicy: Tun2SocksSplitDnsPolicy? = null,
    val strategyChainYaml: String? = null,
    val protectPath: String? = null,
    @Transient
    val packetBackendSocketPath: String? = null,
    val luaScriptBaseDir: String? = null,
    val luaSocketOwned: Boolean = false,
    val taskStackSize: Int = 81_920,
    val tcpBufferSize: Int? = null,
    val udpRecvBufferSize: Int? = null,
    val udpCopyBufferNums: Int? = null,
    val maxSessionCount: Int? = null,
    val connectTimeoutMs: Int? = null,
    val tcpReadWriteTimeoutMs: Int? = null,
    val udpReadWriteTimeoutMs: Int? = null,
    val logLevel: String = "warn",
    val limitNofile: Int? = null,
    val webrtcProtectionEnabled: Boolean = false,
    val uidPolicyMode: String = "disarmed",
    val uidPolicyUids: List<Int> = emptyList(),
    val uidPolicyAllowIcmp: Boolean = false,
    val logContext: RipDpiLogContext? = null,
    @Required
    val schemaVersion: Int = Tun2SocksConfigSchemaVersion,
) {
    override fun toString(): String {
        val upstream = if (socks5UnixPath != null) "unix" else "$socks5Address:$socks5Port"
        return "Tun2SocksConfig(upstream=$upstream, tunnelMtu=$tunnelMtu, credentials=[REDACTED])"
    }
}

@Serializable
data class TunForwardingEvidence(
    val tunReadPackets: Long = 0,
    val tunReadBytes: Long = 0,
    val tunWritePackets: Long = 0,
    val tunWriteBytes: Long = 0,
    val tunReadErrors: Long = 0,
    val tunWriteErrors: Long = 0,
    val tunParseFailures: Long = 0,
    val tunPolicyDrops: Long = 0,
    val tunInterceptorDrops: Long = 0,
    val tunQueueDrops: Long = 0,
    val firstTunWriteAtEpochMs: Long? = null,
    val lastTunWriteAtEpochMs: Long? = null,
    val socksPayloadReturns: Long = 0,
)

@Serializable
data class Tun2SocksSplitDnsPolicy(
    val canonicalDigest: String,
    val destinationRoutingDigest: String,
    val defaultAction: String,
    val rules: List<Tun2SocksSplitDnsRule>,
    val directResolverCandidates: List<String>,
    val bootstrapPins: List<String>,
    val geositeDbPath: String? = null,
    val coverageReason: String? = null,
)

@Serializable
data class Tun2SocksSplitDnsRule(
    val action: String,
    val network: String,
    val domains: List<Tun2SocksSplitDnsDomainMatcher>,
    val hasIpRanges: Boolean,
    val hasPorts: Boolean,
)

@Serializable
data class Tun2SocksSplitDnsDomainMatcher(
    val kind: String,
    val value: String,
)

interface Tun2SocksBridge {
    suspend fun start(
        config: Tun2SocksConfig,
        tunFd: Int,
        flowAttributionBridge: Any? = null,
    )

    suspend fun stop()

    suspend fun stats(): TunnelStats

    suspend fun telemetry(): NativeRuntimeSnapshot

    suspend fun forwardingEvidence(): TunForwardingEvidence = TunForwardingEvidence()

    suspend fun <T> withSessionHandle(block: suspend (Long) -> T): T? = null
}

interface Tun2SocksBridgeFactory {
    fun create(): Tun2SocksBridge
}
