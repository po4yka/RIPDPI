package com.poyka.ripdpi.service.runtime.receipt

import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.subscription.singbox.PackageRoutingRule
import com.poyka.ripdpi.serialization.RipDpiEncodeDefaultsJson
import com.poyka.ripdpi.service.policy.applied.RuntimeStartEvidence
import com.poyka.ripdpi.service.policy.applied.RuntimeTunnelReadyEvidence
import com.poyka.ripdpi.service.policy.applied.dnsMaterial
import com.poyka.ripdpi.service.policy.applied.runtimeTunnelDnsMaterial
import com.poyka.ripdpi.service.provider.xray.XrayProviderRouteBuilder
import com.poyka.ripdpi.service.provider.xray.XraySelectedProfile
import com.poyka.ripdpi.service.provider.xray.XrayTunnelStartParams
import com.poyka.ripdpi.service.session.config.CandidateConfigurationProofs
import com.poyka.ripdpi.service.session.config.RuntimeConfigurationIdentity
import com.poyka.ripdpi.service.session.config.RuntimeConfigurationIdentityFactory
import com.poyka.ripdpi.service.session.config.vpnConfigurationMaterial
import com.poyka.ripdpi.service.vpn.tunnel.vpnTunnelDnsPlan

/** Exact immutable provider and tunnel input; display preferences and log context are excluded. */
internal fun RuntimeConfigurationIdentityFactory.providerInput(
    rendered: String,
    profileId: String?,
    params: XrayTunnelStartParams,
): RuntimeConfigurationIdentity =
    capture(
        listOf("provider-xray", rendered, profileId.orEmpty()) +
            vpnConfigurationMaterial(Mode.VPN, params.configurationInput.settings) +
            params.configurationInput.packageRoutingRules.map {
                RipDpiEncodeDefaultsJson.encodeToString(PackageRoutingRule.serializer(), it)
            },
        runtimeTunnelDnsMaterial(
            vpnTunnelDnsPlan(params.activeDns, params.forceTunnelDns, params.splitStrictDnsPolicy).resolverDns,
            params.configurationInput,
            params.forceTunnelDns,
            params.splitStrictDnsPolicy,
        ),
    )

internal fun RuntimeConfigurationIdentityFactory.providerReadyInput(
    rendered: String,
    profileId: String?,
    ready: RuntimeTunnelReadyEvidence,
): RuntimeConfigurationIdentity =
    capture(
        listOf("provider-xray", rendered, profileId.orEmpty()) +
            vpnConfigurationMaterial(Mode.VPN, ready.configurationInput.settings) +
            listOf(ready.interfacePolicySignature) +
            ready.configurationInput.packageRoutingRules.map {
                RipDpiEncodeDefaultsJson.encodeToString(PackageRoutingRule.serializer(), it)
            },
        ready.dnsMaterial(),
    )

/** A provider no-op is valid only while its consumed payload and live tunnel facets still match. */
internal fun RuntimeConfigurationIdentityFactory.isCurrentProviderInput(
    incoming: RuntimeConfigurationIdentity,
    consumed: RuntimeConfigurationIdentity?,
    tunnelReady: () -> RuntimeTunnelReadyEvidence,
): Boolean {
    if (consumed?.matches(incoming) != true) return false
    return try {
        capture(emptyList(), tunnelReady().dnsMaterial()).dns.matches(incoming.dns)
    } catch (_: IllegalStateException) {
        false
    }
}

internal fun RuntimeConfigurationIdentityFactory.providerReadyConfiguration(
    selected: XraySelectedProfile,
    resolved: XrayProviderRouteBuilder.Result.Resolved,
    tunnel: RuntimeTunnelReadyEvidence,
): RuntimeStartEvidence.ProviderReady =
    RuntimeStartEvidence.ProviderReady(
        com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationSelection(
            provider = "xray",
            profileId = selected.selection.activeProfileId,
            transport =
                selected.profile
                    ?.outbound
                    ?.network
                    ?.name
                    ?.lowercase(),
        ),
        providerReadyInput(resolved.renderedConfig, selected.selection.activeProfileId, tunnel),
        tunnel,
        CandidateConfigurationProofs.xray(resolved.renderedConfig),
    )
