package com.poyka.ripdpi.service.runtime.vpn.tunnel

import com.poyka.ripdpi.core.awgConfigOrNull
import com.poyka.ripdpi.core.codec.RipDpiLogContext
import com.poyka.ripdpi.core.relayConfigOrNull
import com.poyka.ripdpi.service.policy.ConnectionPolicyResolution
import com.poyka.ripdpi.service.session.ProxyRuntimeStartResult
import com.poyka.ripdpi.service.vpn.dns.forceTunnelDnsForRelay
import com.poyka.ripdpi.service.vpn.tunnel.vpnProfileInterface

private fun ConnectionPolicyResolution.forceTunnelDns(): Boolean =
    proxyPreferences.awgConfigOrNull()?.dnsServers?.isEmpty()
        ?: (forceTunnelDnsForRelay(settings) && proxyPreferences.relayConfigOrNull() != null)

internal suspend fun VpnTunnelRuntime.rebuildForProxy(
    resolution: ConnectionPolicyResolution,
    logContext: RipDpiLogContext,
    proxyStartResult: ProxyRuntimeStartResult,
) {
    rebuild(
        configurationInput = resolution.requestedConfiguration.tunnelInput,
        activeDns = resolution.activeDns,
        overrideReason = resolution.resolverFallbackReason,
        logContext = logContext,
        localProxyEndpoint = proxyStartResult.endpoint,
        sharedProxyPath = proxyStartResult.consumedUpstreams.isNotEmpty(),
        forceTunnelDns = resolution.forceTunnelDns(),
        splitStrictDnsPolicy = resolution.splitStrictDnsPolicy,
        profileInterface = resolution.proxyPreferences.awgConfigOrNull()?.vpnProfileInterface(),
    )
}

internal suspend fun VpnTunnelRuntime.startForProxy(
    resolution: ConnectionPolicyResolution,
    logContext: RipDpiLogContext,
    proxyStartResult: ProxyRuntimeStartResult,
) {
    start(
        configurationInput = resolution.requestedConfiguration.tunnelInput,
        activeDns = resolution.activeDns,
        overrideReason = resolution.resolverFallbackReason,
        logContext = logContext,
        localProxyEndpoint = proxyStartResult.endpoint,
        sharedProxyPath = proxyStartResult.consumedUpstreams.isNotEmpty(),
        forceTunnelDns = resolution.forceTunnelDns(),
        splitStrictDnsPolicy = resolution.splitStrictDnsPolicy,
        profileInterface = resolution.proxyPreferences.awgConfigOrNull()?.vpnProfileInterface(),
    )
}
