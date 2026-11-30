package com.poyka.ripdpi.service.relay.model

import java.net.InetSocketAddress

const val AmneziaWgEgressKind = "amneziawg"

enum class InitialRelayTransportClass(
    val wireValue: String,
) {
    TlsMimicry("tls_mimicry"),
    UdpObfuscation("udp_obfuscation"),
}

data class EgressRequirements(
    val tcpConnect: Boolean = true,
    val udpAssociate: Boolean = true,
    val udpAssociateTarget: InetSocketAddress? = null,
)

data class InitialRelayCandidate(
    val transportClass: InitialRelayTransportClass,
    val profileId: String,
    val relayKind: String,
)

data class InitialRelayRaceResult(
    val selectedCandidate: InitialRelayCandidate,
    val usedCachedFallback: Boolean,
    val latencyMs: Long?,
    val verificationInconclusive: Boolean = false,
)
