package com.poyka.ripdpi.service.relay.kind

import com.poyka.ripdpi.data.RelayKindCloudflareTunnel
import com.poyka.ripdpi.data.RelayVlessTransportXhttp
import com.poyka.ripdpi.data.strategy.TlsFingerprintProfileChromeStable
import com.poyka.ripdpi.service.relay.config.RelayKindResolver
import com.poyka.ripdpi.service.relay.config.RelayResolverRequest
import com.poyka.ripdpi.service.relay.config.RelayResolverResult
import com.poyka.ripdpi.service.relay.config.validateCloudflareTunnelCredentials
import com.poyka.ripdpi.service.relay.config.validateCloudflareTunnelFeatures
import com.poyka.ripdpi.service.relay.config.validateFinalmaskFeature
import com.poyka.ripdpi.service.relay.config.validateSharedRelayTransportFeatures
import javax.inject.Inject

internal class CloudflareTunnelRelayKindResolver
    @Inject
    constructor() : RelayKindResolver {
        override fun supports(kind: String): Boolean = kind == RelayKindCloudflareTunnel

        override suspend fun resolve(request: RelayResolverRequest): RelayResolverResult {
            val effectiveConfig =
                request.mergedConfig.copy(
                    vlessTransport = RelayVlessTransportXhttp,
                    udpEnabled = false,
                )

            validateCloudflareTunnelCredentials(request.profileId, request.credentials)
            validateSharedRelayTransportFeatures(effectiveConfig)
            validateCloudflareTunnelFeatures(
                config = effectiveConfig,
                credentials = request.credentials,
                tlsFingerprintProfile = request.requestedTlsProfile,
                featureFlags = request.featureFlags,
            )
            validateFinalmaskFeature(effectiveConfig, request.featureFlags)

            return RelayResolverResult(
                effectiveConfig = effectiveConfig,
                effectiveTlsProfile = TlsFingerprintProfileChromeStable,
            )
        }
    }
