package com.poyka.ripdpi.services

import com.poyka.ripdpi.core.RipDpiProxyPreferences
import com.poyka.ripdpi.data.NativeRuntimeSnapshot

internal data class ProxyRuntimeStartResult(
    val endpoint: LocalProxyEndpoint,
    val readySnapshot: NativeRuntimeSnapshot,
    val effectivePreferences: RipDpiProxyPreferences,
    val consumedUpstreams: List<ConsumedUpstreamConfiguration>,
    val requestedWarpPatch: com.poyka.ripdpi.service.warp.RuntimeWarpProvisioningPatch?,
) {
    override fun toString(): String = "ProxyRuntimeStartResult([REDACTED])"
}
