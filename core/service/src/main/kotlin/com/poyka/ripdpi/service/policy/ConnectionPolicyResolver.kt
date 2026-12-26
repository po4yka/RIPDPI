package com.poyka.ripdpi.service.policy

import com.poyka.ripdpi.core.RipDpiProxyPreferences
import com.poyka.ripdpi.data.diagnostics.schema.policy.RememberedNetworkPolicyEntity
import com.poyka.ripdpi.data.dns.ActiveDnsSettings
import com.poyka.ripdpi.data.dns.TemporaryResolverOverride
import com.poyka.ripdpi.data.network.NetworkFingerprint
import com.poyka.ripdpi.data.network.RememberedNetworkPolicyJson
import com.poyka.ripdpi.data.network.VpnDnsPolicyJson
import com.poyka.ripdpi.data.status.Mode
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
) {
    val hasDestinationRules: Boolean get() = destinationRoutingDigest.isNotEmpty()
}

internal interface ConnectionPolicyResolver {
    suspend fun resolveForPreflight(mode: Mode): ConnectionPolicyResolution = resolve(mode)

    suspend fun resolve(
        mode: Mode,
        resolverOverride: TemporaryResolverOverride? = null,
        fingerprint: NetworkFingerprint? = null,
        handoverClassification: String? = null,
    ): ConnectionPolicyResolution
}
