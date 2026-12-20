package com.poyka.ripdpi.service.runtime.activation

import com.poyka.ripdpi.core.OwnedRelayQuicMigrationConfig
import com.poyka.ripdpi.core.ResolvedRipDpiRelayConfig
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.RelayCredentialRecord
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.service.relay.resolver.DefaultUpstreamRelayRuntimeConfigResolver
import com.poyka.ripdpi.service.session.config.RuntimeExperimentSelectionProvider
import javax.inject.Inject
import javax.inject.Singleton

/** Captures relevant runtime inputs and builds a transient candidate with the canonical configuration builder. */
@Singleton
internal class CandidateRelayProbeConfiguration
    @Inject
    constructor(
        private val resolver: DefaultUpstreamRelayRuntimeConfigResolver,
        private val stateStore: ServiceStateStore,
        private val settings: AppSettingsRepository,
        private val experiments: RuntimeExperimentSelectionProvider,
    ) {
        suspend fun capture(): CandidateRelayProbeEnvironment {
            val status = stateStore.status.value
            return CandidateRelayProbeEnvironment.capture(
                status.first != AppStatus.Halted && status.second == Mode.VPN,
                settings.snapshot(),
                experiments.current().featureFlags,
            )
        }

        suspend fun prepare(
            profile: RelayProfileRecord,
            credentials: RelayCredentialRecord,
            environment: CandidateRelayProbeEnvironment,
        ): ResolvedRipDpiRelayConfig =
            resolver.resolveTransient(
                profile,
                credentials,
                OwnedRelayQuicMigrationConfig(environment.quicBindLowPort, environment.quicMigrateAfterHandshake),
                environment.tlsProfile,
                environment.featureFlags,
            )
    }
