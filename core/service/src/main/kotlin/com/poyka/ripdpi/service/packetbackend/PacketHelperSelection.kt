package com.poyka.ripdpi.service.packetbackend

import com.poyka.ripdpi.data.strategy.TcpChainStepKind
import com.poyka.ripdpi.data.strategy.TcpChainStepModel
import com.poyka.ripdpi.data.strategy.UdpChainStepKind
import com.poyka.ripdpi.data.strategy.UdpChainStepModel

private val helperTcpSteps =
    setOf(
        TcpChainStepKind.SeqOverlap,
        TcpChainStepKind.MultiDisorder,
        TcpChainStepKind.Fake,
        TcpChainStepKind.FakeSplit,
        TcpChainStepKind.FakeDisorder,
        TcpChainStepKind.HostFake,
        TcpChainStepKind.FakeRst,
        TcpChainStepKind.IpFrag2,
    )

internal fun requestsPacketHelper(
    tcp: List<TcpChainStepModel>,
    udp: List<UdpChainStepModel>,
): Boolean = tcp.any { it.kind in helperTcpSteps } || udp.any { it.kind == UdpChainStepKind.IpFrag2Udp }
