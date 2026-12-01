package com.poyka.ripdpi.service.policy.requested

import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.service.relay.config.RelayResolutionInputs
import com.poyka.ripdpi.service.session.config.RuntimeConfigurationIdentity
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelConfigurationInput

/** Captured proxy and relay policy facet used unchanged in the requested identity. */
internal fun requestedTransportPolicyMaterial(
    mode: Mode,
    settings: AppSettings,
    policy: RequestedRuntimePolicy,
    provider: String,
    relayInputs: RelayResolutionInputs,
): List<String> =
    (
        if (provider == "xray") {
            listOf(mode.preferenceValue)
        } else {
            connectionPolicyTransportMaterial(mode, policy.preferences, policy.destinationDigest) +
                listOf(settings.strategyChainYaml)
        }
    ) + relayInputs.identityMaterial()

/** Keeps the exact engine inputs paired with their canonical policy material through assembly. */
internal class CapturedTransportPolicy(
    private val inputs: RelayResolutionInputs,
    val material: List<String>,
) {
    fun configuration(
        identity: RuntimeConfigurationIdentity,
        selection: com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationSelection,
        dns: com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationDns,
        strategy: com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationStrategy,
        tunnelInput: VpnTunnelConfigurationInput,
        transportMaterial: List<String>,
        dnsMaterial: List<String>,
        warpMaterial: List<String>?,
        warpReference: com.poyka.ripdpi.service.provider.warp.RequestedWarpRuntimeReference?,
    ) = RequestedRuntimeConfiguration(
        identity,
        inputs,
        selection,
        dns,
        strategy,
        tunnelInput,
        transportMaterial,
        dnsMaterial,
        warpMaterial,
        warpReference,
    )
}
