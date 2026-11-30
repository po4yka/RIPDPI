package com.poyka.ripdpi.service.relay.kind

import com.poyka.ripdpi.service.relay.config.RelayKindResolver
import com.poyka.ripdpi.service.relay.config.RelayResolverRequest
import com.poyka.ripdpi.service.relay.config.RelayResolverResult
import com.poyka.ripdpi.service.relay.config.validateDefaultRelayCredentials
import com.poyka.ripdpi.service.relay.config.validateDefaultRelayFeatures
import com.poyka.ripdpi.service.relay.config.validateFinalmaskFeature
import com.poyka.ripdpi.service.relay.config.validateSharedRelayTransportFeatures
import javax.inject.Inject

internal class DefaultRelayKindResolver
    @Inject
    constructor() : RelayKindResolver {
        override fun supports(kind: String): Boolean = true

        override suspend fun resolve(request: RelayResolverRequest): RelayResolverResult {
            validateDefaultRelayCredentials(
                profileId = request.profileId,
                relayKind = request.mergedConfig.kind,
                credentials = request.credentials,
            )
            validateSharedRelayTransportFeatures(request.mergedConfig, request.credentials?.shadowsocksMethod)
            validateDefaultRelayFeatures(request.mergedConfig)
            validateFinalmaskFeature(request.mergedConfig, request.featureFlags)

            return RelayResolverResult(
                effectiveConfig = request.mergedConfig,
                effectiveTlsProfile = request.requestedTlsProfile,
            )
        }
    }
