package com.poyka.ripdpi.service.relay.kind

import com.poyka.ripdpi.data.RelayKindNaiveProxy
import com.poyka.ripdpi.service.relay.config.RelayKindResolver
import com.poyka.ripdpi.service.relay.config.RelayResolverRequest
import com.poyka.ripdpi.service.relay.config.RelayResolverResult
import com.poyka.ripdpi.service.relay.config.validateFinalmaskFeature
import com.poyka.ripdpi.service.relay.config.validateNaiveRelayCredentials
import com.poyka.ripdpi.service.relay.config.validateNaiveRelayFeatures
import com.poyka.ripdpi.service.relay.config.validateSharedRelayTransportFeatures
import javax.inject.Inject

internal class NaiveRelayKindResolver
    @Inject
    constructor() : RelayKindResolver {
        override fun supports(kind: String): Boolean = kind == RelayKindNaiveProxy

        override suspend fun resolve(request: RelayResolverRequest): RelayResolverResult {
            validateNaiveRelayCredentials(request.profileId, request.credentials)
            validateSharedRelayTransportFeatures(request.mergedConfig)
            validateNaiveRelayFeatures(
                config = request.mergedConfig,
                featureFlags = request.featureFlags,
            )
            validateFinalmaskFeature(request.mergedConfig, request.featureFlags)

            return RelayResolverResult(
                effectiveConfig = request.mergedConfig,
                effectiveTlsProfile = request.requestedTlsProfile,
            )
        }
    }
