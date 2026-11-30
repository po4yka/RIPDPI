package com.poyka.ripdpi.services

import com.poyka.ripdpi.data.InitialTransportRaceSnapshot
import dagger.BindsOptionalOf
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

data class InitialRelayRacePlan(
    val probePlan: RelayProbePlan,
    val candidates: List<InitialRelayCandidate>,
    val requirements: EgressRequirements,
    val healthScope: RelayHealthScope,
    val cachedFallbackProfileId: String? = null,
)

internal data class PromotedRelayRuntime(
    val endpoint: LocalProxyEndpoint,
    val result: InitialRelayRaceResult,
    val udpEnabled: Boolean,
)

interface InitialRelayRacePolicy {
    suspend fun plan(
        configuredRelayProfileId: String?,
        configuredRelayKind: String?,
        networkScopeKey: String?,
        requirements: EgressRequirements,
    ): InitialRelayRacePlan?

    fun onStateChanged(state: InitialTransportRaceSnapshot)

    fun onSelected(result: InitialRelayRaceResult)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class InitialRelayRacePolicyModule {
    @BindsOptionalOf
    abstract fun bindOptionalInitialRelayRacePolicy(): InitialRelayRacePolicy
}
