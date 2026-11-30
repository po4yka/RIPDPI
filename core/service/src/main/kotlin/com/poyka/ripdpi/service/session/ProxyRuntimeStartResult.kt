package com.poyka.ripdpi.service.session

import com.poyka.ripdpi.core.RipDpiProxyPreferences
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.service.session.config.ConsumedUpstreamConfiguration

internal data class ProxyRuntimeStartResult(
    val endpoint: LocalProxyEndpoint,
    val readySnapshot: NativeRuntimeSnapshot,
    val effectivePreferences: RipDpiProxyPreferences,
    val consumedUpstreams: List<ConsumedUpstreamConfiguration>,
    val requestedWarpPatch: com.poyka.ripdpi.service.provider.warp.RuntimeWarpProvisioningPatch?,
) {
    override fun toString(): String = "ProxyRuntimeStartResult([REDACTED])"
}
