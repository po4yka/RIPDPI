package com.poyka.ripdpi.service.policy

import com.poyka.ripdpi.core.RipDpiProxyPreferences
import com.poyka.ripdpi.data.ActiveDnsSettings
import com.poyka.ripdpi.data.Mode
import com.poyka.ripdpi.data.NetworkFingerprint
import com.poyka.ripdpi.data.RememberedNetworkPolicyJson
import com.poyka.ripdpi.data.TemporaryResolverOverride
import com.poyka.ripdpi.data.VpnDnsPolicyJson
import com.poyka.ripdpi.data.diagnostics.RememberedNetworkPolicyEntity
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.service.policy.requested.RequestedRuntimeConfiguration
import com.poyka.ripdpi.service.vpn.dns.ValidatedSplitStrictDnsPolicy

internal data class ConnectionPolicyResolution(
    val settings: AppSettings,
    val proxyPreferences: RipDpiProxyPreferences,
    val activeDns: ActiveDnsSettings,
    val vpnDnsOverride: VpnDnsPolicyJson? = null,
    val matchedNetworkPolicy: RememberedNetworkPolicyEntity? = null,
    val rememberedPolicyAppliedByExactMatch: Boolean? = null,
    val appliedPolicy: RememberedNetworkPolicyJson? = null,
    val networkScopeKey: String? = null,
    val fingerprintHash: String? = null,
    val policySignature: String,
    val resolverFallbackReason: String? = null,
    val handoverClassification: String? = null,
    val splitStrictDnsPolicy: ValidatedSplitStrictDnsPolicy? = null,
    val destinationRoutingDigest: String = "",
    val localNetworkDependent: Boolean,
    val requestedConfiguration: RequestedRuntimeConfiguration,
    val catalogGeneration: Long,
    val samePhysicalRoute: Boolean = false,
    val physicalRouteSignature: String? = null,
)

/**
 * The connection-policy decision authority. `resolve` merges app settings, DNS
 * configuration, VPN options, and the network-specific remembered policy into
 * a single `ConnectionPolicyResolution`. Production uses
 * `RecoveringConnectionPolicyResolver` around `DefaultConnectionPolicyResolver`. See this module's `README.md`,
 * "Policy memory".
 */
internal interface ConnectionPolicyResolver {
    /** Permission policy only. This snapshot must not start a native runtime. */
    suspend fun resolveForPreflight(mode: Mode): ConnectionPolicyResolution = resolve(mode)

    suspend fun resolve(
        mode: Mode,
        resolverOverride: TemporaryResolverOverride? = null,
        fingerprint: NetworkFingerprint? = null,
        handoverClassification: String? = null,
    ): ConnectionPolicyResolution
}
