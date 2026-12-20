package com.poyka.ripdpi.core.xray

import com.poyka.ripdpi.data.status.VpnProviderKind
import com.poyka.ripdpi.data.status.XrayProviderConfig

interface ManagedTunnel {
    suspend fun start(upstream: TunnelUpstream)

    suspend fun quiesce()

    suspend fun stop()

    val isRunning: Boolean
}

data class ProviderRoute(
    val kind: VpnProviderKind,
    val xrayConfig: XrayProviderConfig = XrayProviderConfig(),
)

sealed interface HandoffOutcome {
    data class Running(
        val upstream: TunnelUpstream,
    ) : HandoffOutcome

    data object Stopped : HandoffOutcome

    data class Failed(
        val reason: String,
    ) : HandoffOutcome
}
