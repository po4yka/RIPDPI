package com.poyka.ripdpi.service.vpn.tunnel

import com.poyka.ripdpi.core.TunKernelIdentityNativeBindings
import java.io.File

internal data class VpnTunnelRuntimeCallbacks(
    val afterForwardingLeaseAcquired: suspend () -> Unit = {},
    val onTunnelReady: () -> Unit = {},
    val onTunnelTelemetry: (com.poyka.ripdpi.data.NativeRuntimeSnapshot) -> Unit = {},
)

internal data class VpnTunnelRuntimeEnvironment(
    val protectPath: String? = null,
    val proxySocketDirectory: File? = null,
    val luaScriptBaseDir: String? = null,
    val packetBackendSocketPathProvider: () -> String? = { null },
    val geositeDbPath: String? = null,
    val tunIdentityReader: (Int) -> PrivateTunIdentity? =
        TunKernelIdentityReader(TunKernelIdentityNativeBindings())::read,
)
