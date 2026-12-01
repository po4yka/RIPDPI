package com.poyka.ripdpi.data.strategy

import com.poyka.ripdpi.data.externalPacketOperationsEnabled
import com.poyka.ripdpi.data.packetOperationUnavailable
import com.poyka.ripdpi.data.status.Mode

internal const val MaxSeqOverlapSize = 32

// Mirrors the UDP decoy ceiling MAX_FAKE_BURST_COUNT in native/rust ripdpi-config src/constants.rs.
private const val MaxFakeBurstCount = 64

// Mirrors MAX_QUIC_SNI_SPLIT_COUNT in native/rust ripdpi-config src/model/group.rs.
private const val MaxQuicSniSplitCount = 64

// Mirrors MAX_DUMMY_PREPEND_COUNT in native/rust ripdpi-config.
private const val MaxDummyPrependCount = 64

// Mirrors MAX_QUIC_PADDING_LADDER_COUNT in native/rust ripdpi-config: 31 rungs of 8 bytes fit 1200..1452.
private const val MaxQuicPaddingLadderCount = 31

// Mirrors MAX_QUIC_MULTI_INITIAL_COUNT in native/rust ripdpi-config src/model/group.rs.
private const val MaxQuicMultiInitialCount = 32
internal const val MaxHostLabelLength = 16
internal const val MaxDnsTlsRandRecFragmentSize = 4096

fun StrategyChainSet.usesIpFragmentation(): Boolean = usesIpFragmentation(tcpSteps = tcpSteps, udpSteps = udpSteps)

fun usesIpFragmentation(
    tcpSteps: List<TcpChainStepModel>,
    udpSteps: List<UdpChainStepModel>,
): Boolean =
    tcpSteps.any { it.kind == TcpChainStepKind.IpFrag2 } ||
        udpSteps.any { it.kind == UdpChainStepKind.IpFrag2Udp }

fun validateStrategyChainUsage(
    tcpSteps: List<TcpChainStepModel>,
    udpSteps: List<UdpChainStepModel>,
    mode: Mode,
    useCommandLineSettings: Boolean,
    externalPacketOperationsEnabled: Boolean,
) {
    validateTcpChain(tcpSteps)
    require(externalPacketOperationsEnabled || tcpSteps.none { it.kind == TcpChainStepKind.FakeRst }) {
        packetOperationUnavailable("fakerst")
    }
    validateUdpChain(udpSteps)
    if (usesIpFragmentation(tcpSteps = tcpSteps, udpSteps = udpSteps)) {
        require(mode == Mode.VPN) { "ipfrag2 is only supported in VPN mode" }
        require(!useCommandLineSettings) { "ipfrag2 is not supported while command line settings are enabled" }
        require(externalPacketOperationsEnabled) { packetOperationUnavailable("ipfrag2") }
    }
    require(
        tcpSteps.none {
            it.ipv6ExtensionProfile != StrategyIpv6ExtensionProfileNone && it.kind != TcpChainStepKind.IpFrag2
        },
    ) { "IPv6 extension profiles are only supported for tcp ipfrag2" }
    require(
        udpSteps.none {
            it.ipv6ExtensionProfile != StrategyIpv6ExtensionProfileNone && it.kind != UdpChainStepKind.IpFrag2Udp
        },
    ) { "IPv6 extension profiles are only supported for udp ipfrag2_udp" }
}

internal fun validateTcpChain(steps: List<TcpChainStepModel>) {
    var sawSendStep = false
    var sawIpFrag2 = false
    var sawSeqOverlap = false
    var sawSynData = false
    var sendStepCount = 0
    var multidisorderCount = 0
    steps.forEachIndexed { index, step ->
        when (step.kind) {
            TcpChainStepKind.TlsRec,
            TcpChainStepKind.TlsRandRec,
            -> {
                require(!sawSendStep) { "${step.kind.wireName} must be declared before tcp send steps" }
            }

            else -> {
                sawSendStep = true
                if (step.kind == TcpChainStepKind.SeqOverlap) {
                    require(!sawSeqOverlap) { "seqovl must appear at most once per tcp chain" }
                    require(sendStepCount == 0) { "seqovl must be the first tcp send step" }
                    sawSeqOverlap = true
                } else {
                    require(!sawSeqOverlap) { "seqovl must be the last tcp send step" }
                }
                if (step.kind == TcpChainStepKind.SynData) {
                    require(!sawSynData) { "syndata must appear at most once per tcp chain" }
                    require(sendStepCount == 0) { "syndata must be the first tcp send step" }
                    sawSynData = true
                }
                if (step.kind == TcpChainStepKind.MultiDisorder) {
                    multidisorderCount += 1
                } else {
                    require(multidisorderCount == 0) {
                        "multidisorder must be the only tcp send step family"
                    }
                }
                if (step.kind == TcpChainStepKind.IpFrag2) {
                    sawIpFrag2 = true
                    require(sendStepCount == 0 && index == steps.lastIndex) {
                        "ipfrag2 must be the only tcp send step"
                    }
                } else {
                    require(!sawIpFrag2) { "ipfrag2 must be the only tcp send step" }
                }
                sendStepCount += 1
            }
        }
        if (step.kind == TcpChainStepKind.FakeSplit || step.kind == TcpChainStepKind.FakeDisorder) {
            require(index == steps.lastIndex) {
                "${step.kind.wireName} must be the last tcp send step"
            }
        }
        validateTcpStepOptions(step)
    }
    if (multidisorderCount > 0) {
        require(sendStepCount == multidisorderCount) {
            "multidisorder must be the only tcp send step family"
        }
        require(multidisorderCount >= 2) {
            "multidisorder must declare at least two markers"
        }
        val markers = steps.filter { it.kind == TcpChainStepKind.MultiDisorder }
        val firstSet = parseTcpFlagMask(markers.first().tcpFlagsOrigSet)
        val firstUnset = parseTcpFlagMask(markers.first().tcpFlagsOrigUnset)
        require(
            markers.drop(1).all { step ->
                val set = parseTcpFlagMask(step.tcpFlagsOrigSet)
                val unset = parseTcpFlagMask(step.tcpFlagsOrigUnset)
                (set == 0 || set == firstSet) && (unset == 0 || unset == firstUnset)
            },
        ) { "multidisorder markers must inherit the first marker settings" }
    }
}

internal fun validateUdpChain(steps: List<UdpChainStepModel>) {
    val normalized = steps.map(::normalizeUdpChainStepModel)
    normalized.forEach(::validateUdpStepOptions)
    val quicSniSplitCount =
        normalized.sumOf {
            if (it.kind == UdpChainStepKind.QuicSniSplit) it.count.toLong() else 0L
        }
    require(quicSniSplitCount <= MaxQuicSniSplitCount) {
        "quic_sni_split total count must be at most $MaxQuicSniSplitCount"
    }
    require(
        normalized.sumOf { if (it.kind == UdpChainStepKind.QuicFakeVersion) it.count.toLong() else 0L } <=
            MaxFakeBurstCount,
    ) { "quic_fake_version total count must be at most $MaxFakeBurstCount" }
    require(
        normalized.sumOf { step ->
            if (step.kind == UdpChainStepKind.QuicCidChurn) step.count.toLong() else 0L
        } <= MaxFakeBurstCount,
    ) { "quic_cid_churn total count must be at most $MaxFakeBurstCount" }
    val dummyCount = normalized.filter { it.kind == UdpChainStepKind.DummyPrepend }.sumOf { it.count.toLong() }
    require(dummyCount <= MaxDummyPrependCount) { "dummy_prepend total count must be at most $MaxDummyPrependCount" }
    var remainingCryptoSplits = MaxFakeBurstCount
    for (step in normalized) {
        if (step.kind == UdpChainStepKind.QuicCryptoSplit) {
            require(step.count <= remainingCryptoSplits) {
                "quic_crypto_split combined count must be at most $MaxFakeBurstCount"
            }
            remainingCryptoSplits -= step.count
        }
    }
    var remainingGapPackets = MaxFakeBurstCount
    for (step in normalized) {
        if (step.kind != UdpChainStepKind.QuicPacketNumberGap) continue
        require(step.count <= remainingGapPackets) {
            "quic_packet_number_gap total count must be at most $MaxFakeBurstCount"
        }
        remainingGapPackets -= step.count
    }
    val versionDecoyCount =
        normalized.filter { it.kind == UdpChainStepKind.QuicVersionNegotiationDecoy }.sumOf { it.count.toLong() }
    require(versionDecoyCount <= MaxFakeBurstCount) {
        "quic_version_negotiation_decoy combined count must be at most $MaxFakeBurstCount"
    }
    var remainingMultiInitialPackets = MaxQuicMultiInitialCount
    normalized.forEach { step ->
        if (step.kind == UdpChainStepKind.QuicMultiInitialRealistic && step.count > 0) {
            val packets = step.count.coerceAtLeast(2)
            require(packets <= remainingMultiInitialPackets) {
                "quic_multi_initial_realistic packet total must be at most $MaxQuicMultiInitialCount"
            }
            remainingMultiInitialPackets -= packets
        }
    }
    if (normalized.any { it.kind == UdpChainStepKind.IpFrag2Udp }) {
        require(normalized.size == 1) { "ipfrag2_udp must be the only udp chain step" }
    }
}

internal fun validateTcpStepOptions(step: TcpChainStepModel) {
    require(!step.kind.usesSingleOffset || isValidSplitOffsetExpression(step.marker)) {
        "${step.kind.name.lowercase()} does not support repeated offsets or a non-zero skip"
    }
    validateTcpFlagMasks(
        kind = step.kind,
        tcpFlagsSet = step.tcpFlagsSet,
        tcpFlagsUnset = step.tcpFlagsUnset,
        tcpFlagsOrigSet = step.tcpFlagsOrigSet,
        tcpFlagsOrigUnset = step.tcpFlagsOrigUnset,
    )
    require(step.kind.supportsAdaptiveMarker || !isAdaptiveOffsetExpression(step.marker)) {
        "${step.kind.wireName} must not declare an adaptive marker"
    }
    require(step.kind != TcpChainStepKind.HostFake || !isAdaptiveOffsetExpression(step.midhostMarker)) {
        "hostfake must not declare an adaptive midhost marker"
    }
    if (step.kind.supportsFakeOrdering) {
        require(step.fakeOrder in SupportedFakeOrderValues) {
            "${step.kind.wireName} altorder must be 0, 1, 2, or 3"
        }
        require(
            step.fakeSeqMode == FakeSeqModeDuplicate || step.fakeSeqMode == FakeSeqModeSequential,
        ) { "${step.kind.wireName} seqmode must be duplicate or sequential" }
        require(
            step.kind != TcpChainStepKind.HostFake || step.fakeOrder == FakeOrderDefault ||
                step.midhostMarker.isNotBlank(),
        ) { "hostfake altorder requires midhost" }
    } else {
        require(step.fakeOrder == FakeOrderDefault) { "${step.kind.wireName} must not declare fakeOrder" }
        require(step.fakeSeqMode == FakeSeqModeDuplicate) { "${step.kind.wireName} must not declare fakeSeqMode" }
    }
    when (step.kind) {
        TcpChainStepKind.SeqOverlap -> {
            require(step.overlapSize in 1..MaxSeqOverlapSize) { "seqovl overlap must be between 1 and 32" }
            require(isValidSeqOverlapFakeMode(step.fakeMode)) {
                "seqovl fakeMode must be profile or rand"
            }
            require(step.fragmentCount == 0) { "seqovl must not declare fragmentCount" }
            require(step.minFragmentSize == 0) { "seqovl must not declare minFragmentSize" }
            require(step.maxFragmentSize == 0) { "seqovl must not declare maxFragmentSize" }
        }

        TcpChainStepKind.TlsRandRec -> {
            require(step.fragmentCount in 2..MaxHostLabelLength) { "tlsrandrec count must be between 2 and 16" }
            require(step.minFragmentSize in 1..MaxDnsTlsRandRecFragmentSize) {
                "tlsrandrec min must be between 1 and 4096"
            }
            require(step.maxFragmentSize in step.minFragmentSize..MaxDnsTlsRandRecFragmentSize) {
                "tlsrandrec max must be between min and 4096"
            }
            require(step.overlapSize == 0) { "tlsrandrec must not declare overlapSize" }
            require(step.ipv6ExtensionProfile == StrategyIpv6ExtensionProfileNone) {
                "tlsrandrec must not declare ipv6ExtensionProfile"
            }
        }

        else -> {
            require(step.overlapSize == 0) { "${step.kind.wireName} must not declare overlapSize" }
            require(step.fragmentCount == 0) { "${step.kind.wireName} must not declare fragmentCount" }
            require(step.minFragmentSize == 0) { "${step.kind.wireName} must not declare minFragmentSize" }
            require(step.maxFragmentSize == 0) { "${step.kind.wireName} must not declare maxFragmentSize" }
            require(
                step.kind == TcpChainStepKind.IpFrag2 || step.ipv6ExtensionProfile == StrategyIpv6ExtensionProfileNone,
            ) { "${step.kind.wireName} must not declare ipv6ExtensionProfile" }
        }
    }
}

internal fun validateUdpStepOptions(step: UdpChainStepModel) {
    validateNoTcpStatePredicates(step.activationFilter, "${step.kind.wireName} activationFilter")
    require(step.kind != UdpChainStepKind.QuicCryptoSplit || step.count <= MaxFakeBurstCount) {
        "quic_crypto_split count must be at most $MaxFakeBurstCount"
    }
    if (step.kind == UdpChainStepKind.QuicVersionNegotiationDecoy) {
        require(step.count in 0..MaxFakeBurstCount) {
            "quic_version_negotiation_decoy count must be between 0 and $MaxFakeBurstCount"
        }
    }
    when (step.kind) {
        UdpChainStepKind.FakeBurst,
        UdpChainStepKind.QuicFakeVersion,
        UdpChainStepKind.DummyPrepend,
        UdpChainStepKind.QuicPaddingLadder,
        UdpChainStepKind.QuicPacketNumberGap,
        -> {
            val maxCount =
                when (step.kind) {
                    UdpChainStepKind.DummyPrepend -> MaxDummyPrependCount
                    UdpChainStepKind.QuicPaddingLadder -> MaxQuicPaddingLadderCount
                    else -> MaxFakeBurstCount
                }
            require(step.count in 0..maxCount) {
                "${step.kind.wireName} count must be between 0 and $maxCount"
            }
            require(step.splitBytes == 0) { "${step.kind.wireName} must not declare splitBytes" }
            require(step.ipv6ExtensionProfile == StrategyIpv6ExtensionProfileNone) {
                "${step.kind.wireName} must not declare ipv6ExtensionProfile"
            }
        }

        UdpChainStepKind.QuicSniSplit,
        UdpChainStepKind.QuicCryptoSplit,
        UdpChainStepKind.QuicCidChurn,
        UdpChainStepKind.QuicVersionNegotiationDecoy,
        UdpChainStepKind.QuicMultiInitialRealistic,
        -> {
            require(step.count >= 0) { "${step.kind.wireName} count must be non-negative" }
            require(step.kind != UdpChainStepKind.QuicMultiInitialRealistic || step.count <= MaxQuicMultiInitialCount) {
                "quic_multi_initial_realistic count must be at most $MaxQuicMultiInitialCount"
            }
            require(step.splitBytes == 0) { "${step.kind.wireName} must not declare splitBytes" }
            require(step.ipv6ExtensionProfile == StrategyIpv6ExtensionProfileNone) {
                "${step.kind.wireName} must not declare ipv6ExtensionProfile"
            }
        }

        UdpChainStepKind.IpFrag2Udp -> {
            require(step.count == 0) { "ipfrag2_udp must not declare count" }
            require(step.splitBytes > 0) { "ipfrag2_udp splitBytes must be greater than zero" }
        }
    }
}
