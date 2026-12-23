package com.poyka.ripdpi.service.policy.requested

import com.poyka.ripdpi.data.ProxyGroupRepository
import com.poyka.ripdpi.data.awg.AwgActivationRequest
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.subscription.singbox.PackageRoutingRuleOrigin
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.service.packetbackend.PacketBackendRuntime
import com.poyka.ripdpi.service.relay.config.RelayResolutionInputs
import com.poyka.ripdpi.service.routing.destination.DestinationRoutingPolicySource
import com.poyka.ripdpi.service.session.ProxySessionSecretResolver
import com.poyka.ripdpi.service.session.config.RuntimeConfigurationIdentityFactory
import com.poyka.ripdpi.service.session.config.RuntimeExperimentSelectionProvider
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelConfigurationInput
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
internal class RequestedRuntimeConfigurationCapture
    @Inject
    constructor(
        private val identities: RuntimeConfigurationIdentityFactory,
        private val catalogs: RuntimeConfigurationCatalogCapture,
        private val routing: DestinationRoutingPolicySource,
        private val secrets: ProxySessionSecretResolver,
        private val groups: ProxyGroupRepository,
        private val authority: com.poyka.ripdpi.data.runtime.PauseIntentAuthority,
        private val experiments: RuntimeExperimentSelectionProvider,
        packetBackend: PacketBackendRuntime,
    ) : RequestedRuntimeConfigurationSource {
        private val materialFactory = RequestedRuntimeConfigurationMaterialFactory(identities)
        private val policyCapture = RequestedRuntimePolicyCapture(routing, secrets, packetBackend)

        fun catalogGeneration(): Long = checkNotNull(authority.states.value).profileUtility.catalogGeneration

        override suspend fun capture(
            mode: Mode,
            settings: AppSettings,
            awg: AwgActivationRequest?,
        ): RequestedRuntimeConfiguration {
            val relayInputs = RelayResolutionInputs.capture(settings, experiments.current())
            val policy = policyCapture.capture(settings, awg)
            val preferences = policy.preferences
            val catalog = catalogs.capture(mode, settings, preferences, awg)
            val userRules =
                groups.list().flatMap { it.packageRoutingRules }.filter { it.origin == PackageRoutingRuleOrigin.User }
            val tunnelInput = VpnTunnelConfigurationInput(settings, userRules, policy.hasAppRules)
            val groupSelection = catalog.selection
            val transportPolicy =
                CapturedTransportPolicy(
                    relayInputs,
                    requestedTransportPolicyMaterial(mode, settings, policy, catalog.selection.provider, relayInputs),
                )
            return materialFactory.build(mode, settings, catalog, tunnelInput, groupSelection, transportPolicy)
        }
    }
