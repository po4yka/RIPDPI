package com.poyka.ripdpi.service.policy.requested

import com.poyka.ripdpi.data.dns.activeDnsSettings
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationSelection
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.subscription.singbox.PackageRoutingRule
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.serialization.RipDpiEncodeDefaultsJson
import com.poyka.ripdpi.service.session.config.RuntimeConfigurationIdentityFactory
import com.poyka.ripdpi.service.session.config.runtimeDnsSummary
import com.poyka.ripdpi.service.session.config.strategySummary
import com.poyka.ripdpi.service.session.config.vpnConfigurationMaterial
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelConfigurationInput

internal class RequestedRuntimeConfigurationMaterialFactory(
    private val identities: RuntimeConfigurationIdentityFactory,
) {
    fun build(
        mode: Mode,
        settings: AppSettings,
        catalog: RuntimeConfigurationCatalogMaterial,
        tunnelInput: VpnTunnelConfigurationInput,
        groupSelection: RuntimeConfigurationSelection,
        transportPolicy: CapturedTransportPolicy,
    ): RequestedRuntimeConfiguration {
        val dns = settings.activeDnsSettings()
        val transportMaterial =
            transportPolicy.material +
                vpnConfigurationMaterial(mode, settings) + catalog.material +
                tunnelInput.packageRoutingRules.filter { mode == Mode.VPN }.map {
                    RipDpiEncodeDefaultsJson.encodeToString(PackageRoutingRule.serializer(), it)
                }
        val dnsMaterial =
            connectionPolicyDnsMaterial(dns) +
                if (dns.isEncrypted) listOf(settings.encryptedDnsTlsRootsPem) else emptyList()
        return transportPolicy.configuration(
            identity = identities.capture(transportMaterial + catalog.warpMaterial.orEmpty(), dnsMaterial),
            selection = groupSelection,
            dns = dns.runtimeDnsSummary(),
            strategy = settings.strategySummary(),
            tunnelInput = tunnelInput,
            transportMaterial = transportMaterial,
            dnsMaterial = dnsMaterial,
            warpMaterial = catalog.warpMaterial,
            warpReference = catalog.warpReference,
        )
    }
}
