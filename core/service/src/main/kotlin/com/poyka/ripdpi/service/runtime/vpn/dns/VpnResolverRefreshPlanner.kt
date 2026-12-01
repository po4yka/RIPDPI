package com.poyka.ripdpi.service.runtime.vpn.dns

import com.poyka.ripdpi.data.dns.ResolverOverrideStore
import com.poyka.ripdpi.data.dns.TemporaryResolverOverride
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.service.policy.ConnectionPolicyResolution
import com.poyka.ripdpi.service.policy.ConnectionPolicyResolver
import com.poyka.ripdpi.service.runtime.policy.DeferredPacketBackend
import com.poyka.ripdpi.service.vpn.dns.EffectiveDnsResolution
import com.poyka.ripdpi.service.vpn.dns.dnsSignature
import com.poyka.ripdpi.service.vpn.dns.resolveEffectiveDns
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
internal class VpnResolverRefreshPlanner
    @Inject
    constructor(
        private val connectionPolicyResolver: ConnectionPolicyResolver,
        private val resolverOverrideStore: ResolverOverrideStore,
    ) {
        suspend fun plan(
            currentSignature: String?,
            currentDestinationRoutingDigest: String? = null,
            tunnelRunning: Boolean,
        ): ResolverRefreshPlan {
            val resolverOverride = resolverOverrideStore.override.value
            val backend = DeferredPacketBackend()
            val connectionPolicy =
                withContext(backend) {
                    connectionPolicyResolver.resolve(mode = Mode.VPN, resolverOverride = resolverOverride)
                }
            val overrideScope = resolverOverride?.networkScopeKey
            if (overrideScope != null && overrideScope != connectionPolicy.networkScopeKey) {
                // A failover choice belongs to the network that failed; elsewhere use the user's resolver.
                resolverOverrideStore.clear()
                return plan(currentSignature, currentDestinationRoutingDigest, tunnelRunning)
            }
            val resolution = resolveEffectiveDns(connectionPolicy.settings, resolverOverride)
            if (resolution.shouldClearOverride && resolverOverride != null) {
                resolverOverrideStore.clear()
            }
            val signature =
                dnsSignature(
                    activeDns = connectionPolicy.activeDns,
                    overrideReason = connectionPolicy.resolverFallbackReason,
                    destinationRoutingDigest = connectionPolicy.splitStrictDnsPolicy?.canonicalDigest.orEmpty(),
                    underlayLeaseGeneration = connectionPolicy.splitStrictDnsPolicy?.underlayLeaseGeneration,
                )
            return ResolverRefreshPlan(
                resolution = resolution,
                signature = signature,
                requiresTunnelRebuild = tunnelRunning && currentSignature != signature,
                requiresRuntimeRecompose =
                    currentDestinationRoutingDigest != null &&
                        currentDestinationRoutingDigest != connectionPolicy.destinationRoutingDigest,
                connectionPolicy = connectionPolicy,
                packetBackend = backend,
            )
        }
    }

internal data class ResolverRefreshPlan(
    val resolution: EffectiveDnsResolution,
    val signature: String,
    val requiresTunnelRebuild: Boolean,
    val requiresRuntimeRecompose: Boolean = false,
    val connectionPolicy: ConnectionPolicyResolution? = null,
    val packetBackend: DeferredPacketBackend? = null,
)

internal fun planResolverRefresh(
    settings: AppSettings,
    override: TemporaryResolverOverride?,
    currentSignature: String?,
    tunnelRunning: Boolean,
): ResolverRefreshPlan {
    val resolution = resolveEffectiveDns(settings, override)
    val signature = dnsSignature(resolution.activeDns, resolution.override?.reason)
    return ResolverRefreshPlan(
        resolution = resolution,
        signature = signature,
        requiresTunnelRebuild = tunnelRunning && currentSignature != signature,
    )
}
