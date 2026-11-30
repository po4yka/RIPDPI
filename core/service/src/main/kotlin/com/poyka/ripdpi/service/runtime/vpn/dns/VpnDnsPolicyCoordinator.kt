package com.poyka.ripdpi.service.runtime.vpn.dns

import com.poyka.ripdpi.service.runtime.session.VpnRuntimeSession
import com.poyka.ripdpi.service.vpn.dns.DnsTelemetrySource
import com.poyka.ripdpi.service.vpn.dns.VpnEncryptedDnsFailoverController

internal class VpnDnsPolicyCoordinator(
    private val resolverRefreshPlanner: VpnResolverRefreshPlanner,
    private val encryptedDnsFailoverController: VpnEncryptedDnsFailoverController,
) {
    suspend fun planRefresh(
        currentSignature: String?,
        currentDestinationRoutingDigest: String?,
        tunnelRunning: Boolean,
    ): ResolverRefreshPlan =
        resolverRefreshPlanner.plan(
            currentSignature = currentSignature,
            currentDestinationRoutingDigest = currentDestinationRoutingDigest,
            tunnelRunning = tunnelRunning,
        )

    suspend fun maybeRecoverEncryptedDns(
        session: VpnRuntimeSession,
        currentDnsSignature: String?,
        telemetry: com.poyka.ripdpi.data.NativeRuntimeSnapshot,
        dnsUsesSharedProxy: Boolean,
        nativeGeneration: Long?,
    ): Boolean =
        encryptedDnsFailoverController.evaluate(
            state = session.encryptedDnsFailoverState,
            activeDns = session.currentDns,
            currentDnsSignature = currentDnsSignature ?: session.currentDnsSignature,
            networkScopeKey = session.currentNetworkScopeKey,
            telemetry = telemetry,
            source = DnsTelemetrySource(dnsUsesSharedProxy, nativeGeneration),
        )
}
