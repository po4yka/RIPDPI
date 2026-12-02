package com.poyka.ripdpi.ui.screens.connection.state

import com.poyka.ripdpi.data.DefaultRelayProfileId
import com.poyka.ripdpi.data.ServiceTelemetrySnapshot
import com.poyka.ripdpi.data.network.NetworkFingerprintProvider
import com.poyka.ripdpi.data.runtime.AppCoroutineDispatchers
import com.poyka.ripdpi.data.runtime.evidence.ServerCapabilityRecord
import com.poyka.ripdpi.data.runtime.evidence.ServerCapabilityStore
import com.poyka.ripdpi.ui.feature.connection.ConnectionDraft
import com.poyka.ripdpi.ui.feature.connection.config.buildDirectPathCapabilityObservation
import com.poyka.ripdpi.ui.feature.connection.config.buildRelayCapabilityObservation
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ConnectionCapabilityObserver
    @Inject
    constructor(
        private val networkFingerprintProvider: NetworkFingerprintProvider,
        private val serverCapabilityStore: ServerCapabilityStore,
        private val dispatchers: AppCoroutineDispatchers,
    ) {
        suspend fun relayCapabilitiesForCurrentNetwork(): List<ServerCapabilityRecord> =
            withContext(dispatchers.io) {
                runCatching {
                    networkFingerprintProvider
                        .capture()
                        ?.let { fingerprint ->
                            serverCapabilityStore.relayCapabilitiesForFingerprint(fingerprint.scopeKey())
                        }.orEmpty()
                }.getOrDefault(emptyList())
            }

        suspend fun rememberCapabilityEvidence(
            draft: ConnectionDraft,
            telemetry: ServiceTelemetrySnapshot,
        ) = withContext(dispatchers.io) {
            val fingerprint = runCatching { networkFingerprintProvider.capture() }.getOrNull() ?: return@withContext
            buildRelayCapabilityObservation(draft, telemetry)?.let { (authority, observation) ->
                serverCapabilityStore.rememberRelayObservation(
                    fingerprint = fingerprint,
                    authority = authority,
                    relayProfileId = draft.relayProfileId.ifBlank { DefaultRelayProfileId },
                    observation = observation,
                    source = "config_viewmodel",
                )
            }
            buildDirectPathCapabilityObservation(telemetry)?.let { (authority, observation) ->
                serverCapabilityStore.rememberDirectPathObservation(
                    fingerprint = fingerprint,
                    authority = authority,
                    observation = observation,
                    source = "config_viewmodel",
                )
            }
        }
    }
