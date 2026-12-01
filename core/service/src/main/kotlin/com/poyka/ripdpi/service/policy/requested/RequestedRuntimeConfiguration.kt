package com.poyka.ripdpi.service.policy.requested

import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationDns
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationSelection
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationStrategy
import com.poyka.ripdpi.service.relay.config.RelayResolutionInputs
import com.poyka.ripdpi.service.session.config.RuntimeConfigurationIdentity
import com.poyka.ripdpi.service.session.config.RuntimeConfigurationIdentityFactory
import com.poyka.ripdpi.service.session.config.requestedWarpCredentialMaterial
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelConfigurationInput

/** Captured before remembered policy, endpoint bootstrap, learned DNS or initial relay racing. */
internal class RequestedRuntimeConfiguration(
    val identity: RuntimeConfigurationIdentity,
    val relayInputs: RelayResolutionInputs,
    val selection: RuntimeConfigurationSelection,
    val dns: RuntimeConfigurationDns,
    val strategy: RuntimeConfigurationStrategy,
    val tunnelInput: VpnTunnelConfigurationInput,
    val frozenTransportMaterial: List<String>,
    val frozenDnsMaterial: List<String>,
    val frozenWarpMaterial: List<String>?,
    val warpReference: com.poyka.ripdpi.service.provider.warp.RequestedWarpRuntimeReference?,
) {
    override fun toString(): String = "RequestedRuntimeConfiguration([REDACTED])"
}

internal fun RequestedRuntimeConfiguration.afterRuntimeProvisioning(
    patch: com.poyka.ripdpi.service.provider.warp.RuntimeWarpProvisioningPatch,
    identities: RuntimeConfigurationIdentityFactory,
): RuntimeConfigurationIdentity? {
    val captured = frozenWarpMaterial ?: return null
    val capturedProfile =
        patch.profileId == tunnelInput.settings.warpProfileId &&
            patch.before.profileId == patch.profileId && patch.after.profileId == patch.profileId
    val credentialsMatch =
        identities.capture(captured, emptyList()).transport.matches(
            identities.capture(requestedWarpCredentialMaterial(patch.before), emptyList()).transport,
        )
    return if (capturedProfile && credentialsMatch) {
        identities.capture(frozenTransportMaterial + requestedWarpCredentialMaterial(patch.after), frozenDnsMaterial)
    } else {
        null
    }
}
