package com.poyka.ripdpi.service.relay.kind

import com.poyka.ripdpi.data.RelayKindMasque
import com.poyka.ripdpi.data.RelayMasqueAuthModePrivacyPass
import com.poyka.ripdpi.service.relay.config.MasquePrivacyPassProvider
import com.poyka.ripdpi.service.relay.config.RelayKindResolver
import com.poyka.ripdpi.service.relay.config.RelayResolverRequest
import com.poyka.ripdpi.service.relay.config.RelayResolverResult
import com.poyka.ripdpi.service.relay.config.resolveMasqueAuthModeSupport
import com.poyka.ripdpi.service.relay.config.validateFinalmaskFeature
import com.poyka.ripdpi.service.relay.config.validateMasqueRelayCredentials
import com.poyka.ripdpi.service.relay.config.validateMasqueRelayFeatures
import com.poyka.ripdpi.service.relay.config.validateMasqueTcpProtocolSupport
import com.poyka.ripdpi.service.relay.config.validateSharedRelayTransportFeatures
import javax.inject.Inject

internal class MasqueRelayKindResolver
    @Inject
    constructor(
        private val masquePrivacyPassProvider: MasquePrivacyPassProvider,
    ) : RelayKindResolver {
        override fun supports(kind: String): Boolean = kind == RelayKindMasque

        override suspend fun resolve(request: RelayResolverRequest): RelayResolverResult {
            val effectiveConfig = request.mergedConfig
            validateMasqueTcpProtocolSupport(effectiveConfig)
            val masqueAuthMode = resolveMasqueAuthModeSupport(request.credentials)
            val privacyPassReadiness =
                if (masqueAuthMode == RelayMasqueAuthModePrivacyPass) {
                    masquePrivacyPassProvider.readinessFor(effectiveConfig, request.credentials)
                } else {
                    null
                }
            val privacyPassRuntime =
                if (masqueAuthMode == RelayMasqueAuthModePrivacyPass) {
                    masquePrivacyPassProvider.resolve(request.profileId, effectiveConfig, request.credentials)
                } else {
                    null
                }

            validateMasqueRelayCredentials(request.profileId, masqueAuthMode, request.credentials)
            validateSharedRelayTransportFeatures(effectiveConfig)
            validateMasqueRelayFeatures(
                profileId = request.profileId,
                config = effectiveConfig,
                masqueAuthMode = masqueAuthMode,
                privacyPassRuntime = privacyPassRuntime,
                privacyPassReadiness = privacyPassReadiness,
            )
            validateFinalmaskFeature(effectiveConfig, request.featureFlags)

            return RelayResolverResult(
                effectiveConfig = effectiveConfig,
                effectiveTlsProfile = request.requestedTlsProfile,
                masqueAuthMode = masqueAuthMode,
                privacyPassRuntime = privacyPassRuntime,
            )
        }
    }
