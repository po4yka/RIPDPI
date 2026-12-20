package com.poyka.ripdpi.service.runtime.vpn

import com.poyka.ripdpi.core.Tun2SocksBridgeFactory
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.ProxyGroupRepository
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.diagnostics.store.NetworkDnsBlockedPathStore
import com.poyka.ripdpi.data.diagnostics.store.NetworkDnsPathPreferenceStore
import com.poyka.ripdpi.data.dns.ResolverOverrideStore
import com.poyka.ripdpi.data.network.NetworkFingerprintProvider
import com.poyka.ripdpi.service.runtime.status.ServiceStatusReporterFactory
import com.poyka.ripdpi.service.runtime.vpn.dns.VpnResolverRefreshPlanner
import com.poyka.ripdpi.service.runtime.vpn.tunnel.VpnTunnelSessionProvider
import com.poyka.ripdpi.service.telemetry.snapshot.TelemetryFingerprintHasher
import javax.inject.Inject

internal class VpnServiceRuntimeDependencies
    @Inject
    constructor(
        val appSettingsRepository: AppSettingsRepository,
        val proxyGroupRepository: ProxyGroupRepository,
        val tun2SocksBridgeFactory: Tun2SocksBridgeFactory,
        val vpnTunnelSessionProvider: VpnTunnelSessionProvider,
        val resolverOverrideStore: ResolverOverrideStore,
        val dnsDependencies: VpnServiceRuntimeDnsDependencies,
    )

internal class VpnServiceRuntimeDnsDependencies
    @Inject
    constructor(
        val networkDnsPathPreferenceStore: NetworkDnsPathPreferenceStore,
        val networkDnsBlockedPathStore: NetworkDnsBlockedPathStore,
        val resolverRefreshPlanner: VpnResolverRefreshPlanner,
    )

internal class VpnServiceRuntimeStatusDependencies
    @Inject
    constructor(
        val serviceStateStore: ServiceStateStore,
        val networkFingerprintProvider: NetworkFingerprintProvider,
        val telemetryFingerprintHasher: TelemetryFingerprintHasher,
        val serviceStatusReporterFactory: ServiceStatusReporterFactory,
    )
