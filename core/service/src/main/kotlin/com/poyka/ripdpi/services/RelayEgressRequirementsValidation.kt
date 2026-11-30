package com.poyka.ripdpi.services

import co.touchlab.kermit.Logger
import com.poyka.ripdpi.core.ResolvedRipDpiRelayConfig
import com.poyka.ripdpi.data.InitialTransportSelectionException
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.relayProfileSupportsUdpAssociation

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
