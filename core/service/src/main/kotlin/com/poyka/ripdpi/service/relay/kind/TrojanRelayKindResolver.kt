package com.poyka.ripdpi.service.relay.kind

import com.poyka.ripdpi.data.RelayKindTrojan
import com.poyka.ripdpi.service.relay.config.RelayKindResolver
import com.poyka.ripdpi.service.relay.config.RelayResolverRequest
import com.poyka.ripdpi.service.relay.config.RelayResolverResult
import com.poyka.ripdpi.service.relay.config.validateFinalmaskFeature
import com.poyka.ripdpi.service.relay.config.validateSharedRelayTransportFeatures
import com.poyka.ripdpi.service.relay.config.validateTrojanRelayCredentials
import com.poyka.ripdpi.service.relay.config.validateTrojanRelayFeatures
import javax.inject.Inject

internal class TrojanRelayKindResolver
    @Inject
    constructor() : RelayKindResolver {
        override fun supports(kind: String): Boolean = kind == RelayKindTrojan

        override suspend fun resolve(request: RelayResolverRequest): RelayResolverResult {
            validateTrojanRelayCredentials(request.profileId, request.credentials)
            validateSharedRelayTransportFeatures(request.mergedConfig)
            validateTrojanRelayFeatures(request.mergedConfig)
            validateFinalmaskFeature(request.mergedConfig, request.featureFlags)

            return RelayResolverResult(
                effectiveConfig = request.mergedConfig,
                effectiveTlsProfile = request.requestedTlsProfile,
            )
        }
    }
