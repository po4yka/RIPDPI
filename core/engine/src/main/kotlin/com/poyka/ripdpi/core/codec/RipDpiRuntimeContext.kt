package com.poyka.ripdpi.core.codec

import com.poyka.ripdpi.data.StrategyPackMorphPolicy
import com.poyka.ripdpi.data.dns.ActiveDnsSettings
import com.poyka.ripdpi.data.dns.DnsModeEncrypted
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDnsCrypt
import com.poyka.ripdpi.data.dns.EncryptedDnsProtocolDoh
import com.poyka.ripdpi.data.network.DirectDnsClassification
import com.poyka.ripdpi.data.network.DirectModeOutcome
import com.poyka.ripdpi.data.network.DirectModeReasonCode
import com.poyka.ripdpi.data.network.DirectTransportClass
import com.poyka.ripdpi.data.network.DnsMode
import com.poyka.ripdpi.data.network.PreferredEdgeCandidate
import com.poyka.ripdpi.data.network.PreferredStack
import com.poyka.ripdpi.data.network.QuicMode
import com.poyka.ripdpi.data.network.TcpFamily
import com.poyka.ripdpi.data.network.normalizePreferredEdgeCandidates
import kotlinx.serialization.Serializable
import java.util.Locale

private const val MaxConnectionConcurrency = 8

@Serializable
data class RipDpiEncryptedDnsContext(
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
data class RipDpiLogContext(
    val runtimeId: String? = null,
    val mode: String? = null,
    val policySignature: String? = null,
    val fingerprintHash: String? = null,
    val diagnosticsSessionId: String? = null,
)

@Serializable
data class RipDpiDirectPathCapability(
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
data class RipDpiMorphPolicy(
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
data class RipDpiRuntimeContext(
    val encryptedDns: RipDpiEncryptedDnsContext? = null,
    val protectPath: String? = null,
    val strategyChainYaml: String? = null,
    val luaScriptBaseDir: String? = null,
    val preferredEdges: Map<String, List<PreferredEdgeCandidate>> = emptyMap(),
    val directPathCapabilities: List<RipDpiDirectPathCapability> = emptyList(),
    val morphPolicy: RipDpiMorphPolicy? = null,
    val connectionConcurrency: RipDpiConnectionConcurrencyPolicy? = null,
)

@Serializable
data class RipDpiConnectionConcurrencyPolicy(
    val selectedProfileId: String,
    val perProfileCaps: Map<String, Int> = emptyMap(),
)

fun StrategyPackMorphPolicy.toRipDpiMorphPolicy(): RipDpiMorphPolicy =
    RipDpiMorphPolicy(
        id = id,
        firstFlightSizeMin = firstFlightSizeMin,
        firstFlightSizeMax = firstFlightSizeMax,
        paddingEnvelopeMin = paddingEnvelopeMin,
        paddingEnvelopeMax = paddingEnvelopeMax,
        entropyTargetPermil = entropyTargetPermil,
        tcpBurstCadenceMs = tcpBurstCadenceMs.map { it.coerceAtLeast(0) },
        tlsBurstCadenceMs = tlsBurstCadenceMs.map { it.coerceAtLeast(0) },
        quicBurstProfile = quicBurstProfile.trim(),
        fakePacketShapeProfile = fakePacketShapeProfile.trim(),
    )

internal fun normalizeLogContext(logContext: RipDpiLogContext?): RipDpiLogContext? =
    logContext?.let { value ->
        val runtimeId = value.runtimeId?.trim()?.takeIf { it.isNotEmpty() }
        val mode =
            value.mode
                ?.trim()
                ?.lowercase()
                ?.takeIf { it.isNotEmpty() }
        val policySignature = value.policySignature?.trim()?.takeIf { it.isNotEmpty() }
        val fingerprintHash = value.fingerprintHash?.trim()?.takeIf { it.isNotEmpty() }
        val diagnosticsSessionId = value.diagnosticsSessionId?.trim()?.takeIf { it.isNotEmpty() }
        if (listOfNotNull(runtimeId, mode, policySignature, fingerprintHash, diagnosticsSessionId).isEmpty()) {
            null
        } else {
            RipDpiLogContext(
                runtimeId = runtimeId,
                mode = mode,
                policySignature = policySignature,
                fingerprintHash = fingerprintHash,
                diagnosticsSessionId = diagnosticsSessionId,
            )
        }
    }

@Suppress("LongMethod")
internal fun normalizeRuntimeContext(runtimeContext: RipDpiRuntimeContext?): RipDpiRuntimeContext? =
    runtimeContext?.let { ctx ->
        val encryptedDns = ctx.encryptedDns?.let(::normalizeEncryptedDnsContext)
        val protectPath = ctx.protectPath?.trim()?.takeIf { it.isNotEmpty() }
        val strategyChainYaml = ctx.strategyChainYaml?.takeIf { it.isNotBlank() }
        val luaScriptBaseDir = ctx.luaScriptBaseDir?.trim()?.takeIf { it.isNotEmpty() }
        val preferredEdges =
            ctx.preferredEdges
                .mapNotNull { (host, candidates) ->
                    val normalizedHost = host.trim().lowercase().takeIf { it.isNotEmpty() }
                    val normalizedCandidates = normalizePreferredEdgeCandidates(candidates)
                    if (normalizedHost == null || normalizedCandidates.isEmpty()) {
                        null
                    } else {
                        normalizedHost to normalizedCandidates
                    }
                }.toMap()
        val directPathCapabilities =
            ctx.directPathCapabilities
                .mapNotNull { capability ->
                    val authority =
                        capability.authority
                            .trim()
                            .trimEnd('.')
                            .lowercase(Locale.US)
                            .takeIf { it.isNotEmpty() }
                            ?: return@mapNotNull null
                    RipDpiDirectPathCapability(
                        authority = authority,
                        quicUsable = capability.quicUsable,
                        udpUsable = capability.udpUsable,
                        fallbackRequired = capability.fallbackRequired,
                        repeatedHandshakeFailureClass =
                            capability.repeatedHandshakeFailureClass
                                ?.trim()
                                ?.takeIf { it.isNotEmpty() },
                        transportPolicyVersion = capability.transportPolicyVersion.coerceAtLeast(0),
                        ipSetDigest = capability.ipSetDigest.trim(),
                        dnsClassification = capability.dnsClassification,
                        quicMode = capability.quicMode,
                        preferredStack = capability.preferredStack,
                        dnsMode = capability.dnsMode,
                        tcpFamily = capability.tcpFamily,
                        outcome = capability.outcome,
                        transportClass = capability.transportClass,
                        reasonCode = capability.reasonCode,
                        cooldownUntil = capability.cooldownUntil?.takeIf { it > 0L },
                        updatedAt = capability.updatedAt.coerceAtLeast(0L),
                    )
                }.distinctBy { capability ->
                    capability.authority to capability.ipSetDigest
                }.applyQuicHostWideEscalation()
        val morphPolicy =
            ctx.morphPolicy?.let { policy ->
                val normalizedId = policy.id.trim().takeIf { it.isNotEmpty() } ?: return@let null
                val firstFlightMin = policy.firstFlightSizeMin.coerceAtLeast(0)
                val firstFlightMax = policy.firstFlightSizeMax.coerceAtLeast(firstFlightMin)
                val paddingMin = policy.paddingEnvelopeMin.coerceAtLeast(0)
                val paddingMax = policy.paddingEnvelopeMax.coerceAtLeast(paddingMin)
                RipDpiMorphPolicy(
                    id = normalizedId,
                    firstFlightSizeMin = firstFlightMin,
                    firstFlightSizeMax = firstFlightMax,
                    paddingEnvelopeMin = paddingMin,
                    paddingEnvelopeMax = paddingMax,
                    entropyTargetPermil = policy.entropyTargetPermil.coerceAtLeast(0),
                    tcpBurstCadenceMs = policy.tcpBurstCadenceMs.map { it.coerceAtLeast(0) }.distinct(),
                    tlsBurstCadenceMs = policy.tlsBurstCadenceMs.map { it.coerceAtLeast(0) }.distinct(),
                    quicBurstProfile = policy.quicBurstProfile.trim().lowercase(Locale.US),
                    fakePacketShapeProfile = policy.fakePacketShapeProfile.trim().lowercase(Locale.US),
                )
            }
        val connectionConcurrency =
            ctx.connectionConcurrency?.let { policy ->
                val selectedProfile =
                    policy.selectedProfileId
                        .trim()
                        .lowercase(Locale.US)
                        .takeIf { it.isNotEmpty() }
                        ?: return@let null
                RipDpiConnectionConcurrencyPolicy(
                    selectedProfileId = selectedProfile,
                    perProfileCaps =
                        policy.perProfileCaps
                            .mapNotNull { (profile, cap) ->
                                profile.trim().lowercase(Locale.US).takeIf { it.isNotEmpty() }?.let {
                                    it to cap.coerceIn(1, MaxConnectionConcurrency)
                                }
                            }.toMap(),
                )
            }
        RipDpiRuntimeContext(
            encryptedDns = encryptedDns,
            protectPath = protectPath,
            strategyChainYaml = strategyChainYaml,
            luaScriptBaseDir = luaScriptBaseDir,
            preferredEdges = preferredEdges,
            directPathCapabilities = directPathCapabilities,
            morphPolicy = morphPolicy,
            connectionConcurrency = connectionConcurrency,
        ).takeIf {
            encryptedDns != null ||
                protectPath != null ||
                strategyChainYaml != null ||
                luaScriptBaseDir != null ||
                preferredEdges.isNotEmpty() ||
                directPathCapabilities.isNotEmpty() ||
                morphPolicy != null ||
                connectionConcurrency != null
        }
    }

fun ActiveDnsSettings.toRipDpiRuntimeContext(): RipDpiRuntimeContext? {
    val normalizedHost = encryptedDnsHost.trim()
    if (mode != DnsModeEncrypted || normalizedHost.isEmpty()) {
        return null
    }
    val normalizedProtocol =
        when (encryptedDnsProtocol.trim().lowercase()) {
            EncryptedDnsProtocolDnsCrypt -> EncryptedDnsProtocolDnsCrypt
            EncryptedDnsProtocolDoh -> EncryptedDnsProtocolDoh
            else -> encryptedDnsProtocol.trim().lowercase()
        }
    return normalizeRuntimeContext(
        RipDpiRuntimeContext(
            encryptedDns =
                RipDpiEncryptedDnsContext(
                    resolverId = providerId.takeIf { it.isNotBlank() },
                    protocol = normalizedProtocol,
                    host = normalizedHost,
                    port = encryptedDnsPort.takeIf { it > 0 } ?: 443,
                    tlsServerName = encryptedDnsTlsServerName.takeIf { it.isNotBlank() },
                    bootstrapIps = encryptedDnsBootstrapIps,
                    dohUrl = encryptedDnsDohUrl.takeIf { it.isNotBlank() },
                    dnscryptProviderName = encryptedDnsDnscryptProviderName.takeIf { it.isNotBlank() },
                    dnscryptPublicKey = encryptedDnsDnscryptPublicKey.takeIf { it.isNotBlank() },
                ),
        ),
    )
}

/**
 * Escalates all per-tuple capabilities for any host that has at least one
 * [QuicMode.HARD_DISABLE] tuple to [QuicMode.HARD_DISABLE] host-wide.
 *
 * This implements the "hard-disable tightens to the entire host" policy: once
 * a host is persistently confirmed as QUIC-broken across any IP set, there is
 * no value in attempting QUIC on other IP sets for the same authority.
 * Per-tuple [QuicMode.SOFT_DISABLE] entries are subsumed by the host-wide
 * decision.  Hosts with no HARD_DISABLE tuple are untouched.
 */
private fun List<RipDpiDirectPathCapability>.applyQuicHostWideEscalation(): List<RipDpiDirectPathCapability> {
    val hardDisabledHosts =
        asSequence()
            .filter { it.quicMode == QuicMode.HARD_DISABLE }
            .map { it.authority }
            .toHashSet()
    if (hardDisabledHosts.isEmpty()) return this
    return map { capability ->
        if (capability.authority in hardDisabledHosts && capability.quicMode != QuicMode.HARD_DISABLE) {
            capability.copy(quicMode = QuicMode.HARD_DISABLE)
        } else {
            capability
        }
    }
}

private fun normalizeEncryptedDnsContext(value: RipDpiEncryptedDnsContext): RipDpiEncryptedDnsContext? {
    val host = value.host.trim().takeIf { it.isNotEmpty() } ?: return null
    return RipDpiEncryptedDnsContext(
        resolverId = value.resolverId?.trim()?.takeIf { it.isNotEmpty() },
        protocol = value.protocol.trim().lowercase(),
        host = host,
        port = value.port.takeIf { it > 0 } ?: 443,
        tlsServerName = value.tlsServerName?.trim()?.takeIf { it.isNotEmpty() },
        bootstrapIps = value.bootstrapIps.map(String::trim).filter { it.isNotEmpty() },
        dohUrl = value.dohUrl?.trim()?.takeIf { it.isNotEmpty() },
        dnscryptProviderName = value.dnscryptProviderName?.trim()?.takeIf { it.isNotEmpty() },
        dnscryptPublicKey = value.dnscryptPublicKey?.trim()?.takeIf { it.isNotEmpty() },
    )
}
