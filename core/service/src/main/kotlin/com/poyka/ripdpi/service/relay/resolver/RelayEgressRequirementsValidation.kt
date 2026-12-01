package com.poyka.ripdpi.service.relay.resolver

import co.touchlab.kermit.Logger
import com.poyka.ripdpi.core.ResolvedRipDpiRelayConfig
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.relay.relayProfileSupportsUdpAssociation
import com.poyka.ripdpi.data.status.InitialTransportSelectionException
import com.poyka.ripdpi.service.relay.kind.relayTransportCapabilities
import com.poyka.ripdpi.service.relay.model.EgressRequirements

internal fun validateRelayEgressRequirements(
    config: ResolvedRipDpiRelayConfig,
    requirements: EgressRequirements,
) {
    val capabilities = relayTransportCapabilities(config.kind)
    val missingCapability =
        when {
            requirements.tcpConnect && capabilities?.tcpConnect != true -> "TCP CONNECT"

            requirements.udpAssociate &&
                (
                    capabilities?.udpAssociate != true ||
                        !relayProfileSupportsUdpAssociation(
                            kindId = config.kind,
                            udpEnabled = config.udpEnabled,
                            vlessTransport = config.vlessTransport,
                            vlessFlow = config.vlessFlow,
                            shadowsocksMethod = config.shadowsocksMethod,
                        )
                ) -> "UDP ASSOCIATE"

            else -> null
        }
    if (missingCapability != null) {
        Logger.w(tag = LogTags.SERVICE) { "Relay transport kind=${config.kind} missingCapability=$missingCapability" }
        throw InitialTransportSelectionException(
            "Relay transport ${config.kind} is missing required capability $missingCapability",
        )
    }
}
