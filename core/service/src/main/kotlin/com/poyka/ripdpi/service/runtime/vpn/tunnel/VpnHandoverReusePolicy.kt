package com.poyka.ripdpi.service.runtime.vpn.tunnel

import com.poyka.ripdpi.core.RipDpiProxyPreferences
import com.poyka.ripdpi.core.RipDpiProxyUIPreferences
import com.poyka.ripdpi.service.policy.ConnectionPolicyResolution
import com.poyka.ripdpi.service.runtime.session.VpnRuntimeSession
import com.poyka.ripdpi.service.session.ProxyRuntimeStartResult
import com.poyka.ripdpi.service.vpn.dns.dnsSignature

internal class AppliedNativeVpnProxy(
    private val policy: ConnectionPolicyResolution,
    val start: ProxyRuntimeStartResult,
) {
    fun matches(resolution: ConnectionPolicyResolution): Boolean =
        resolution.samePhysicalRoute &&
            policy.physicalRouteSignature == resolution.physicalRouteSignature &&
            start.consumedUpstreams.isEmpty() &&
            policy.requestedConfiguration.frozenTransportMaterial ==
            resolution.requestedConfiguration.frozenTransportMaterial &&
            policy.requestedConfiguration.selection == resolution.requestedConfiguration.selection &&
            policy.proxyPreferences.handoverConfig() == resolution.proxyPreferences.handoverConfig() &&
            policy.destinationRoutingDigest == resolution.destinationRoutingDigest
}

private fun RipDpiProxyPreferences.handoverConfig(): String {
    val preferences =
        if (this is RipDpiProxyUIPreferences && !hostAutolearn.enabled && hostAutolearn.networkScopeKey != null) {
            withSessionOverrides(hostAutolearn = hostAutolearn.copy(networkScopeKey = null))
        } else {
            this
        }
    return preferences.toNativeConfigJson()
}

internal suspend fun VpnTunnelRuntime.requiresHandoverRefresh(
    session: VpnRuntimeSession,
    resolution: ConnectionPolicyResolution,
): Boolean {
    val applied = consumedConfiguration
    val requested = resolution.requestedConfiguration.tunnelInput
    return applied.settings != requested.settings || applied.packageRoutingRules != requested.packageRoutingRules ||
        applied.awaitFlowOwner != requested.awaitFlowOwner ||
        session.currentDns != resolution.activeDns ||
        currentDnsSignature != resolution.vpnDnsSignature() ||
        requiresInterfacePolicyRebuild()
}

internal fun ConnectionPolicyResolution.vpnDnsSignature(): String =
    dnsSignature(
        activeDns,
        resolverFallbackReason,
        splitStrictDnsPolicy?.canonicalDigest.orEmpty(),
        splitStrictDnsPolicy?.underlayLeaseGeneration,
    )
