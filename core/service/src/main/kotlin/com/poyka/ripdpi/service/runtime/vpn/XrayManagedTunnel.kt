package com.poyka.ripdpi.service.runtime.vpn

import com.poyka.ripdpi.core.xray.ManagedTunnel
import com.poyka.ripdpi.core.xray.TunnelUpstream
import com.poyka.ripdpi.service.provider.xray.XrayTunnelStartParams
import com.poyka.ripdpi.service.runtime.vpn.tunnel.VpnTunnelRuntime
import com.poyka.ripdpi.service.session.LocalProxyEndpoint

/**
 * Minimal driver seam over [VpnTunnelRuntime] so [XrayManagedTunnel] is unit
 * testable without constructing the full (native-linking) tunnel runtime.
 * Production binds this to the real [VpnTunnelRuntime] via [fromVpnTunnelRuntime].
 */
internal interface XrayTunnelDriver {
    val isRunning: Boolean

    suspend fun start(
        params: XrayTunnelStartParams,
        endpoint: LocalProxyEndpoint,
    )

    suspend fun quiesce()

    suspend fun stop()

    companion object {
        fun fromVpnTunnelRuntime(runtime: VpnTunnelRuntime): XrayTunnelDriver =
            object : XrayTunnelDriver {
                override val isRunning: Boolean
                    get() = runtime.isRunning

                override suspend fun start(
                    params: XrayTunnelStartParams,
                    endpoint: LocalProxyEndpoint,
                ) {
                    if (runtime.isRunning) {
                        runtime.rebuild(
                            activeDns = params.activeDns,
                            overrideReason = params.overrideReason,
                            logContext = params.logContext,
                            localProxyEndpoint = endpoint,
                            forceTunnelDns = params.forceTunnelDns,
                            splitStrictDnsPolicy = params.splitStrictDnsPolicy,
                            configurationInput = params.configurationInput,
                            sharedProxyPath = true,
                        )
                    } else {
                        runtime.start(
                            activeDns = params.activeDns,
                            overrideReason = params.overrideReason,
                            logContext = params.logContext,
                            localProxyEndpoint = endpoint,
                            forceTunnelDns = params.forceTunnelDns,
                            splitStrictDnsPolicy = params.splitStrictDnsPolicy,
                            configurationInput = params.configurationInput,
                            sharedProxyPath = true,
                        )
                    }
                }

                override suspend fun quiesce() {
                    runtime.retainFailClosedBarrier()
                }

                override suspend fun stop() {
                    runtime.stop()
                }
            }
    }
}

/**
 * [ManagedTunnel] adapter that bridges the [XrayProviderOrchestrator]'s tunnel
 * seam onto RIPDPI's existing [VpnTunnelRuntime] (decision 3).
 *
 * Maps [TunnelUpstream.Xray] -> [LocalProxyEndpoint] on the loopback inbound the
 * Xray engine listens on, then drives the tunnel via [XrayTunnelDriver], reusing
 * the native TUN-to-SOCKS data plane verbatim. The orchestrator guarantees Xray
 * is listening before this `start` runs (protect-first + readiness-before-tunnel),
 * so the forwarder never races a not-yet-bound inbound.
 *
 * [TunnelUpstream.Native] is a guard error: the native provider keeps its own
 * composition path in [VpnRuntimeCompositionCoordinator] (BYTE-IDENTICAL); it
 * never flows through this Xray tunnel.
 *
 * Idempotent stop mirrors [VpnTunnelRuntime.stop] (no-op when not running).
 */
internal class XrayManagedTunnel(
    private val driver: XrayTunnelDriver,
    private val startParamsProvider: () -> XrayTunnelStartParams,
) : ManagedTunnel {
    constructor(
        vpnTunnelRuntime: VpnTunnelRuntime,
        startParamsProvider: () -> XrayTunnelStartParams,
    ) : this(XrayTunnelDriver.fromVpnTunnelRuntime(vpnTunnelRuntime), startParamsProvider)

    override val isRunning: Boolean
        get() = driver.isRunning

    override suspend fun start(upstream: TunnelUpstream) {
        val xrayUpstream =
            when (upstream) {
                is TunnelUpstream.Xray -> {
                    upstream
                }

                TunnelUpstream.Native -> {
                    error(
                        "XrayManagedTunnel only bridges the Xray loopback inbound; " +
                            "the native provider uses VpnRuntimeCompositionCoordinator directly",
                    )
                }
            }

        // The Xray inbound binds loopback by construction (TunnelUpstream.Xray
        // enforces host == 127.0.0.1) and requires the session credentials.
        val params = startParamsProvider()
        val endpoint =
            LocalProxyEndpoint(
                host = xrayUpstream.host,
                port = xrayUpstream.port,
                username = params.inboundCredentials?.username,
                password = params.inboundCredentials?.password,
            )
        driver.start(params, endpoint)
    }

    override suspend fun quiesce() {
        driver.quiesce()
    }

    override suspend fun stop() {
        driver.stop()
    }
}
