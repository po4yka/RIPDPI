package com.poyka.ripdpi.core.codec

import com.poyka.ripdpi.core.LocalProxySessionOverrides
import com.poyka.ripdpi.core.RipDpiConnectionConcurrencyPolicy
import com.poyka.ripdpi.core.RipDpiDirectPathCapability
import com.poyka.ripdpi.core.RipDpiEncryptedDnsContext
import com.poyka.ripdpi.core.RipDpiLogContext
import com.poyka.ripdpi.core.RipDpiMorphPolicy
import com.poyka.ripdpi.core.RipDpiRuntimeContext
import com.poyka.ripdpi.core.normalizeLogContext
import com.poyka.ripdpi.core.normalizeRuntimeContext
import com.poyka.ripdpi.data.network.DirectDnsClassification
import com.poyka.ripdpi.data.network.DirectModeOutcome
import com.poyka.ripdpi.data.network.DirectModeReasonCode
import com.poyka.ripdpi.data.network.DirectTransportClass
import com.poyka.ripdpi.data.network.DnsMode
import com.poyka.ripdpi.data.network.PreferredEdgeCandidate
import com.poyka.ripdpi.data.network.PreferredStack
import com.poyka.ripdpi.data.network.QuicMode
import com.poyka.ripdpi.data.network.TcpFamily
import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable

@Serializable
internal data class NativeEncryptedDnsContext(
    val resolverId: String? = null,
    val protocol: String,
    val host: String,
    val port: Int,
    val tlsServerName: String? = null,
    val bootstrapIps: List<String> = emptyList(),
    val dohUrl: String? = null,
    val dnscryptProviderName: String? = null,
    val dnscryptPublicKey: String? = null,
)

@Serializable
internal data class NativePreferredEdge(
    val ip: String,
    val transportKind: String,
    val ipVersion: String,
    val successCount: Int = 0,
    val failureCount: Int = 0,
    val lastValidatedAt: Long? = null,
    val lastFailedAt: Long? = null,
    val echCapable: Boolean = false,
    val cdnProvider: String? = null,
)

@Serializable
internal data class NativeRuntimeContext(
    val encryptedDns: NativeEncryptedDnsContext? = null,
    val protectPath: String? = null,
    val strategyChainYaml: String? = null,
    val luaScriptBaseDir: String? = null,
    val preferredEdges: Map<String, List<NativePreferredEdge>> = emptyMap(),
    val directPathCapabilities: List<NativeDirectPathCapability> = emptyList(),
    val morphPolicy: NativeMorphPolicy? = null,
    val connectionConcurrency: NativeConnectionConcurrencyPolicy? = null,
)

@Serializable
internal data class NativeConnectionConcurrencyPolicy(
    val selectedProfileId: String,
    val perProfileCaps: Map<String, Int> = emptyMap(),
)

@Serializable
internal data class NativeDirectPathCapability(
    val authority: String,
    val quicUsable: Boolean? = null,
    val udpUsable: Boolean? = null,
    val fallbackRequired: Boolean? = null,
    val repeatedHandshakeFailureClass: String? = null,
    val transportPolicyVersion: Int = 0,
    val ipSetDigest: String = "",
    val dnsClassification: DirectDnsClassification? = null,
    val quicMode: QuicMode = QuicMode.ALLOW,
    val preferredStack: PreferredStack = PreferredStack.H3,
    val dnsMode: DnsMode = DnsMode.SYSTEM,
    val tcpFamily: TcpFamily = TcpFamily.NONE,
    val outcome: DirectModeOutcome = DirectModeOutcome.TRANSPARENT_OK,
    val transportClass: DirectTransportClass? = null,
    val reasonCode: DirectModeReasonCode? = null,
    val cooldownUntil: Long? = null,
    val updatedAt: Long = 0L,
)

@Serializable
internal data class NativeMorphPolicy(
    val id: String,
    val firstFlightSizeMin: Int = 0,
    val firstFlightSizeMax: Int = 0,
    val paddingEnvelopeMin: Int = 0,
    val paddingEnvelopeMax: Int = 0,
    val entropyTargetPermil: Int = 0,
    val tcpBurstCadenceMs: List<Int> = emptyList(),
    val tlsBurstCadenceMs: List<Int> = emptyList(),
    val quicBurstProfile: String = "",
    val fakePacketShapeProfile: String = "",
)

@Serializable
internal data class NativeLogContext(
    val runtimeId: String? = null,
    val mode: String? = null,
    val policySignature: String? = null,
    val fingerprintHash: String? = null,
    val diagnosticsSessionId: String? = null,
)

@Serializable
internal data class NativeSessionLocalProxyOverrides(
    val listenPortOverride: Int? = null,
    val authToken: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val listenUnixPath: String? = null,
) {
    override fun toString(): String = "NativeSessionLocalProxyOverrides([REDACTED])"
}

internal object SessionOverrideCodec {
    fun toNative(overrides: LocalProxySessionOverrides): NativeSessionLocalProxyOverrides? {
        val normalizedToken = overrides.authToken?.takeIf { it.isNotBlank() }
        val empty = overrides.listenPortOverride == null && overrides.listenUnixPath == null
        return if (empty && normalizedToken == null) {
            null
        } else {
            NativeSessionLocalProxyOverrides(
                listenPortOverride = overrides.listenPortOverride,
                authToken = normalizedToken,
                listenUnixPath = overrides.listenUnixPath,
            )
        }
    }

    fun merge(
        existing: NativeSessionLocalProxyOverrides?,
        overrides: LocalProxySessionOverrides,
    ): NativeSessionLocalProxyOverrides? =
        toNative(
            overrides.overlaid(
                LocalProxySessionOverrides(
                    listenPortOverride = existing?.listenPortOverride,
                    listenUnixPath = existing?.listenUnixPath,
                    authToken = existing?.authToken,
                ),
            ),
        )
}

internal object ProxyRuntimeContextCodec {
    fun toModel(value: NativeRuntimeContext?): RipDpiRuntimeContext? =
        normalizeRuntimeContext(
            value?.let {
                RipDpiRuntimeContext(
                    encryptedDns = it.encryptedDns?.let(::encryptedDnsToModel),
                    protectPath = it.protectPath,
                    strategyChainYaml = it.strategyChainYaml,
                    luaScriptBaseDir = it.luaScriptBaseDir,
                    preferredEdges =
                        it.preferredEdges.mapValues { (_, candidates) ->
                            candidates.map { edge ->
                                PreferredEdgeCandidate(
                                    ip = edge.ip,
                                    transportKind = edge.transportKind,
                                    ipVersion = edge.ipVersion,
                                    successCount = edge.successCount,
                                    failureCount = edge.failureCount,
                                    lastValidatedAt = edge.lastValidatedAt,
                                    lastFailedAt = edge.lastFailedAt,
                                    echCapable = edge.echCapable,
                                    cdnProvider = edge.cdnProvider,
                                )
                            }
                        },
                    directPathCapabilities =
                        it.directPathCapabilities.map { capability ->
                            RipDpiDirectPathCapability(
                                authority = capability.authority,
                                quicUsable = capability.quicUsable,
                                udpUsable = capability.udpUsable,
                                fallbackRequired = capability.fallbackRequired,
                                repeatedHandshakeFailureClass = capability.repeatedHandshakeFailureClass,
                                transportPolicyVersion = capability.transportPolicyVersion,
                                ipSetDigest = capability.ipSetDigest,
                                dnsClassification = capability.dnsClassification,
                                quicMode = capability.quicMode,
                                preferredStack = capability.preferredStack,
                                dnsMode = capability.dnsMode,
                                tcpFamily = capability.tcpFamily,
                                outcome = capability.outcome,
                                transportClass = capability.transportClass,
                                reasonCode = capability.reasonCode,
                                cooldownUntil = capability.cooldownUntil,
                                updatedAt = capability.updatedAt,
                            )
                        },
                    morphPolicy =
                        it.morphPolicy?.let { policy ->
                            RipDpiMorphPolicy(
                                id = policy.id,
                                firstFlightSizeMin = policy.firstFlightSizeMin,
                                firstFlightSizeMax = policy.firstFlightSizeMax,
                                paddingEnvelopeMin = policy.paddingEnvelopeMin,
                                paddingEnvelopeMax = policy.paddingEnvelopeMax,
                                entropyTargetPermil = policy.entropyTargetPermil,
                                tcpBurstCadenceMs = policy.tcpBurstCadenceMs,
                                tlsBurstCadenceMs = policy.tlsBurstCadenceMs,
                                quicBurstProfile = policy.quicBurstProfile,
                                fakePacketShapeProfile = policy.fakePacketShapeProfile,
                            )
                        },
                    connectionConcurrency =
                        it.connectionConcurrency?.let { policy ->
                            RipDpiConnectionConcurrencyPolicy(policy.selectedProfileId, policy.perProfileCaps)
                        },
                )
            },
        )

    private fun encryptedDnsToModel(dns: NativeEncryptedDnsContext): RipDpiEncryptedDnsContext =
        RipDpiEncryptedDnsContext(
            resolverId = dns.resolverId,
            protocol = dns.protocol,
            host = dns.host,
            port = dns.port,
            tlsServerName = dns.tlsServerName,
            bootstrapIps = dns.bootstrapIps,
            dohUrl = dns.dohUrl,
            dnscryptProviderName = dns.dnscryptProviderName,
            dnscryptPublicKey = dns.dnscryptPublicKey,
        )

    fun toNative(value: RipDpiRuntimeContext?): NativeRuntimeContext? =
        normalizeRuntimeContext(value)?.let { context ->
            NativeRuntimeContext(
                encryptedDns =
                    context.encryptedDns?.let {
                        NativeEncryptedDnsContext(
                            resolverId = it.resolverId,
                            protocol = it.protocol,
                            host = it.host,
                            port = it.port,
                            tlsServerName = it.tlsServerName,
                            bootstrapIps = it.bootstrapIps,
                            dohUrl = it.dohUrl,
                            dnscryptProviderName = it.dnscryptProviderName,
                            dnscryptPublicKey = it.dnscryptPublicKey,
                        )
                    },
                protectPath = context.protectPath,
                strategyChainYaml = context.strategyChainYaml,
                luaScriptBaseDir = context.luaScriptBaseDir,
                preferredEdges =
                    context.preferredEdges.mapValues { (_, candidates) ->
                        candidates.map { edge ->
                            NativePreferredEdge(
                                ip = edge.ip,
                                transportKind = edge.transportKind,
                                ipVersion = edge.ipVersion,
                                successCount = edge.successCount,
                                failureCount = edge.failureCount,
                                lastValidatedAt = edge.lastValidatedAt,
                                lastFailedAt = edge.lastFailedAt,
                                echCapable = edge.echCapable,
                                cdnProvider = edge.cdnProvider,
                            )
                        }
                    },
                directPathCapabilities =
                    context.directPathCapabilities.map { capability ->
                        NativeDirectPathCapability(
                            authority = capability.authority,
                            quicUsable = capability.quicUsable,
                            udpUsable = capability.udpUsable,
                            fallbackRequired = capability.fallbackRequired,
                            repeatedHandshakeFailureClass = capability.repeatedHandshakeFailureClass,
                            transportPolicyVersion = capability.transportPolicyVersion,
                            ipSetDigest = capability.ipSetDigest,
                            dnsClassification = capability.dnsClassification,
                            quicMode = capability.quicMode,
                            preferredStack = capability.preferredStack,
                            dnsMode = capability.dnsMode,
                            tcpFamily = capability.tcpFamily,
                            outcome = capability.outcome,
                            transportClass = capability.transportClass,
                            reasonCode = capability.reasonCode,
                            cooldownUntil = capability.cooldownUntil,
                            updatedAt = capability.updatedAt,
                        )
                    },
                morphPolicy =
                    context.morphPolicy?.let { policy ->
                        NativeMorphPolicy(
                            id = policy.id,
                            firstFlightSizeMin = policy.firstFlightSizeMin,
                            firstFlightSizeMax = policy.firstFlightSizeMax,
                            paddingEnvelopeMin = policy.paddingEnvelopeMin,
                            paddingEnvelopeMax = policy.paddingEnvelopeMax,
                            entropyTargetPermil = policy.entropyTargetPermil,
                            tcpBurstCadenceMs = policy.tcpBurstCadenceMs,
                            tlsBurstCadenceMs = policy.tlsBurstCadenceMs,
                            quicBurstProfile = policy.quicBurstProfile,
                            fakePacketShapeProfile = policy.fakePacketShapeProfile,
                        )
                    },
                connectionConcurrency =
                    context.connectionConcurrency?.let { policy ->
                        NativeConnectionConcurrencyPolicy(policy.selectedProfileId, policy.perProfileCaps)
                    },
            )
        }
}

internal object ProxyLogContextCodec {
    fun toModel(value: NativeLogContext?): RipDpiLogContext? =
        normalizeLogContext(
            value?.let {
                RipDpiLogContext(
                    runtimeId = it.runtimeId,
                    mode = it.mode,
                    policySignature = it.policySignature,
                    fingerprintHash = it.fingerprintHash,
                    diagnosticsSessionId = it.diagnosticsSessionId,
                )
            },
        )

    fun toNative(value: RipDpiLogContext?): NativeLogContext? =
        normalizeLogContext(value)?.let {
            NativeLogContext(
                runtimeId = it.runtimeId,
                mode = it.mode,
                policySignature = it.policySignature,
                fingerprintHash = it.fingerprintHash,
                diagnosticsSessionId = it.diagnosticsSessionId,
            )
        }
}
