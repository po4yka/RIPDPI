package com.poyka.ripdpi.service.testsupport

import com.poyka.ripdpi.core.OwnedRelayQuicMigrationConfig
import com.poyka.ripdpi.core.ProxyForwardingEvidence
import com.poyka.ripdpi.core.ProxyRuntimeConfig
import com.poyka.ripdpi.core.ResolvedRipDpiAmneziaWgConfig
import com.poyka.ripdpi.core.ResolvedRipDpiRelayConfig
import com.poyka.ripdpi.core.RipDpiAmneziaWgFactory
import com.poyka.ripdpi.core.RipDpiAmneziaWgRuntime
import com.poyka.ripdpi.core.RipDpiProxyFactory
import com.poyka.ripdpi.core.RipDpiProxyPreferences
import com.poyka.ripdpi.core.RipDpiProxyRuntime
import com.poyka.ripdpi.core.RipDpiProxyUIPreferences
import com.poyka.ripdpi.core.RipDpiRelayConfig
import com.poyka.ripdpi.core.RipDpiRelayFactory
import com.poyka.ripdpi.core.RipDpiRelayRuntime
import com.poyka.ripdpi.core.RipDpiWarpConfig
import com.poyka.ripdpi.core.RipDpiWarpFactory
import com.poyka.ripdpi.core.RipDpiWarpRuntime
import com.poyka.ripdpi.core.Tun2SocksBridge
import com.poyka.ripdpi.core.Tun2SocksBridgeFactory
import com.poyka.ripdpi.core.Tun2SocksConfig
import com.poyka.ripdpi.core.TunForwardingEvidence
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.ProxyGroup
import com.poyka.ripdpi.data.ProxyGroupRepository
import com.poyka.ripdpi.data.RelayCredentialRecord
import com.poyka.ripdpi.data.RelayCredentialStore
import com.poyka.ripdpi.data.RelayKindVlessReality
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.RelayProfileStore
import com.poyka.ripdpi.data.ServiceEvent
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.ServiceTelemetrySnapshot
import com.poyka.ripdpi.data.TunnelStats
import com.poyka.ripdpi.data.awg.AwgActivationRequest
import com.poyka.ripdpi.data.diagnostics.schema.policy.NetworkDnsPathPreferenceEntity
import com.poyka.ripdpi.data.diagnostics.schema.policy.NetworkEdgePreferenceEntity
import com.poyka.ripdpi.data.diagnostics.schema.policy.RememberedNetworkPolicyEntity
import com.poyka.ripdpi.data.diagnostics.store.NetworkDnsPathPreferenceStore
import com.poyka.ripdpi.data.diagnostics.store.NetworkEdgePreferenceStore
import com.poyka.ripdpi.data.diagnostics.store.RememberedNetworkPolicyStore
import com.poyka.ripdpi.data.dns.ActiveDnsSettings
import com.poyka.ripdpi.data.dns.TemporaryResolverOverride
import com.poyka.ripdpi.data.dns.activeDnsSettings
import com.poyka.ripdpi.data.network.CurrentTransportPolicyEnvelopeVersion
import com.poyka.ripdpi.data.network.NativeNetworkSnapshot
import com.poyka.ripdpi.data.network.NativeNetworkSnapshotProvider
import com.poyka.ripdpi.data.network.NetworkFingerprint
import com.poyka.ripdpi.data.network.NetworkFingerprintProvider
import com.poyka.ripdpi.data.network.RememberedNetworkPolicyJson
import com.poyka.ripdpi.data.network.RememberedNetworkPolicySource
import com.poyka.ripdpi.data.network.TransportPolicy
import com.poyka.ripdpi.data.network.TransportPolicyEnvelope
import com.poyka.ripdpi.data.network.WifiNetworkIdentityTuple
import com.poyka.ripdpi.data.network.derivedFallbackRequired
import com.poyka.ripdpi.data.network.derivedHandshakeFailureClass
import com.poyka.ripdpi.data.network.derivedQuicUsable
import com.poyka.ripdpi.data.network.derivedUdpUsable
import com.poyka.ripdpi.data.runtime.evidence.PolicyHandoverEvent
import com.poyka.ripdpi.data.runtime.evidence.PolicyHandoverEventStore
import com.poyka.ripdpi.data.runtime.evidence.ServerCapabilityObservation
import com.poyka.ripdpi.data.runtime.evidence.ServerCapabilityRecord
import com.poyka.ripdpi.data.runtime.evidence.ServerCapabilityScope
import com.poyka.ripdpi.data.runtime.evidence.ServerCapabilityStore
import com.poyka.ripdpi.data.runtime.evidence.effectiveTransportPolicyEnvelope
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.Sender
import com.poyka.ripdpi.data.subscription.singbox.PackageRoutingRule
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.service.lifecycle.permission.PermissionChangeEvent
import com.poyka.ripdpi.service.lifecycle.permission.PermissionWatchdog
import com.poyka.ripdpi.service.packetbackend.LocalPacketBackendRuntime
import com.poyka.ripdpi.service.platform.device.ScreenStateObserver
import com.poyka.ripdpi.service.platform.device.ServiceClock
import com.poyka.ripdpi.service.platform.network.NetworkHandoverEvent
import com.poyka.ripdpi.service.platform.network.NetworkHandoverMonitor
import com.poyka.ripdpi.service.policy.ConnectionPolicyResolution
import com.poyka.ripdpi.service.policy.ConnectionPolicyResolver
import com.poyka.ripdpi.service.policy.requested.RequestedRuntimeConfiguration
import com.poyka.ripdpi.service.policy.requested.RequestedRuntimeConfigurationCapture
import com.poyka.ripdpi.service.policy.requested.RuntimeConfigurationCatalogCapture
import com.poyka.ripdpi.service.policy.requested.connectionPolicyDnsMaterial
import com.poyka.ripdpi.service.policy.requested.connectionPolicyTransportMaterial
import com.poyka.ripdpi.service.protect.VpnProtectFailureEvent
import com.poyka.ripdpi.service.protect.VpnProtectFailureMonitor
import com.poyka.ripdpi.service.provider.awg.AmneziaWgRuntimeConfigResolver
import com.poyka.ripdpi.service.provider.awg.AwgEgressSelectionProvider
import com.poyka.ripdpi.service.provider.warp.WarpRuntimeConfigResolver
import com.poyka.ripdpi.service.provider.warp.endpoint.FakeWarpCredentialStore
import com.poyka.ripdpi.service.provider.warp.endpoint.FakeWarpEndpointStore
import com.poyka.ripdpi.service.provider.xray.FakeDurableXrayProfileStore
import com.poyka.ripdpi.service.relay.config.LocalNetworkAwareRelayConfigResolution
import com.poyka.ripdpi.service.relay.config.LocalNetworkAwareRelayRuntimeConfigResolver
import com.poyka.ripdpi.service.relay.config.RelayResolutionInputs
import com.poyka.ripdpi.service.relay.config.RelayRuntimeNetworkMode
import com.poyka.ripdpi.service.relay.config.SelectedSelectorRelay
import com.poyka.ripdpi.service.relay.config.SelectorRelayRuntimeProfileResolver
import com.poyka.ripdpi.service.relay.config.UpstreamRelayRuntimeConfigResolver
import com.poyka.ripdpi.service.relay.model.GoogleAppsScriptRelayRuntimeFactory
import com.poyka.ripdpi.service.relay.runtime.CloudflarePublishRuntimeFactory
import com.poyka.ripdpi.service.relay.runtime.NaiveProxyRuntimeFactory
import com.poyka.ripdpi.service.relay.runtime.PluggableTransportRuntimeFactory
import com.poyka.ripdpi.service.routing.app.VpnAppRoutingPlan
import com.poyka.ripdpi.service.routing.destination.DestinationRoutingPolicySource
import com.poyka.ripdpi.service.routing.destination.EmptyDestinationRoutingPolicySource
import com.poyka.ripdpi.service.runtime.receipt.AutolearnActivationReceiptPublisher
import com.poyka.ripdpi.service.runtime.receipt.AutolearnActivationRecorder
import com.poyka.ripdpi.service.runtime.session.VpnCoordinatorHost
import com.poyka.ripdpi.service.runtime.session.VpnTunnelBuilder
import com.poyka.ripdpi.service.runtime.session.VpnTunnelBuilderHost
import com.poyka.ripdpi.service.runtime.vpn.tunnel.VpnTunnelSessionProvider
import com.poyka.ripdpi.service.runtime.vpn.xray.FakeSelectionStore
import com.poyka.ripdpi.service.session.DirectDnsUnderlayAction
import com.poyka.ripdpi.service.session.ProxySessionSecretResolver
import com.poyka.ripdpi.service.session.ServiceCoordinatorHost
import com.poyka.ripdpi.service.session.config.RuntimeConfigurationIdentityFactory
import com.poyka.ripdpi.service.session.config.RuntimeExperimentSelection
import com.poyka.ripdpi.service.session.config.RuntimeExperimentSelectionProvider
import com.poyka.ripdpi.service.session.config.runtimeDnsSummary
import com.poyka.ripdpi.service.session.config.strategySummary
import com.poyka.ripdpi.service.session.config.vpnConfigurationMaterial
import com.poyka.ripdpi.service.telemetry.snapshot.TelemetryFingerprintHasher
import com.poyka.ripdpi.service.vpn.tunnel.VpnProfileInterface
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelConfigurationInput
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelNetworkParameters
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal class TestServiceClock(
    var now: Long = 1_000L,
) : ServiceClock {
    override fun nowMillis(): Long = now

    fun advanceBy(deltaMillis: Long) {
        now += deltaMillis
    }
}

internal fun testAutolearnActivationReceiptPublisher(
    recorder: AutolearnActivationRecorder = AutolearnActivationRecorder { },
): AutolearnActivationReceiptPublisher = AutolearnActivationReceiptPublisher(recorder)

internal class TestServiceStateStore(
    initialStatus: Pair<AppStatus, Mode> = AppStatus.Halted to Mode.VPN,
) : ServiceStateStore {
    private val statusState = MutableStateFlow(initialStatus)
    private val eventState = MutableSharedFlow<ServiceEvent>(extraBufferCapacity = 8)
    private val telemetryState = MutableStateFlow(ServiceTelemetrySnapshot())

    override val status: StateFlow<Pair<AppStatus, Mode>> = statusState.asStateFlow()
    override val events: SharedFlow<ServiceEvent> = eventState.asSharedFlow()
    override val telemetry: StateFlow<ServiceTelemetrySnapshot> = telemetryState.asStateFlow()

    val eventHistory = mutableListOf<ServiceEvent>()
    val statusHistory = mutableListOf(initialStatus)

    override fun setStatus(
        status: AppStatus,
        mode: Mode,
    ) {
        val previousStatus = statusState.value.first
        statusState.value = status to mode
        statusHistory += status to mode
        val currentTelemetry = telemetryState.value
        telemetryState.value =
            currentTelemetry.copy(
                mode = mode,
                status = status,
                serviceStartedAt =
                    when {
                        status == AppStatus.Running && previousStatus != AppStatus.Running -> System.currentTimeMillis()
                        status == AppStatus.Running -> currentTelemetry.serviceStartedAt
                        else -> null
                    },
                restartCount =
                    when {
                        status == AppStatus.Running && previousStatus != AppStatus.Running -> {
                            currentTelemetry.restartCount +
                                1
                        }

                        else -> {
                            currentTelemetry.restartCount
                        }
                    },
            )
    }

    override fun emitFailed(
        sender: Sender,
        reason: FailureReason,
    ) {
        val event = ServiceEvent.Failed(sender, reason)
        eventHistory += event
        eventState.tryEmit(event)
        telemetryState.value =
            telemetryState.value.copy(
                lastFailureSender = sender,
                lastFailureAt = System.currentTimeMillis(),
            )
    }

    override fun updateTelemetry(snapshot: ServiceTelemetrySnapshot) {
        val current = telemetryState.value
        telemetryState.value =
            snapshot.copy(
                serviceStartedAt = snapshot.serviceStartedAt ?: current.serviceStartedAt,
                restartCount = maxOf(snapshot.restartCount, current.restartCount),
                lastFailureSender = snapshot.lastFailureSender ?: current.lastFailureSender,
                lastFailureAt = snapshot.lastFailureAt ?: current.lastFailureAt,
            )
    }
}

internal class TestNetworkFingerprintProvider(
    var fingerprint: NetworkFingerprint? = null,
) : NetworkFingerprintProvider {
    override fun capture(): NetworkFingerprint? = fingerprint
}

internal class TestTelemetryFingerprintHasher(
    var hashValue: String? = null,
) : TelemetryFingerprintHasher {
    override fun hash(fingerprint: NetworkFingerprint?): String? = hashValue ?: fingerprint?.scopeKey()
}

internal class TestPolicyHandoverEventStore : PolicyHandoverEventStore {
    private val eventsState = MutableSharedFlow<PolicyHandoverEvent>(extraBufferCapacity = 8)
    override val events: SharedFlow<PolicyHandoverEvent> = eventsState.asSharedFlow()

    val published = mutableListOf<PolicyHandoverEvent>()
    val acknowledged = mutableListOf<String>()

    var publishFailure: Exception? = null

    override suspend fun publish(event: PolicyHandoverEvent) {
        publishFailure?.let { throw it }
        published += event
        eventsState.emit(event)
    }

    override suspend fun acknowledge(deliveryId: String) {
        acknowledged += deliveryId
    }

    override suspend fun isPending(deliveryId: String): Boolean =
        published.any { event -> event.deliveryId == deliveryId } && deliveryId !in acknowledged
}

internal class TestResolverOverrideStore(
    initial: TemporaryResolverOverride? = null,
) : com.poyka.ripdpi.data.dns.ResolverOverrideStore {
    private val state = MutableStateFlow(initial)
    override val override: StateFlow<TemporaryResolverOverride?> = state.asStateFlow()
    var setFailure: Exception? = null

    override fun setTemporaryOverride(override: TemporaryResolverOverride) {
        setFailure?.let { throw it }
        state.value = override
    }

    override fun clear() {
        state.value = null
    }
}

internal class TestRememberedNetworkPolicyStore : RememberedNetworkPolicyStore {
    val failures = mutableListOf<RememberedNetworkPolicyEntity>()
    var validatedMatch: RememberedNetworkPolicyEntity? = null
    var recordFailureError: Exception? = null

    override fun observePolicies(limit: Int): Flow<List<RememberedNetworkPolicyEntity>> = emptyFlow()

    override suspend fun findValidatedMatch(
        fingerprintHash: String,
        mode: Mode,
    ): RememberedNetworkPolicyEntity? = validatedMatch

    override suspend fun rememberValidatedPolicy(
        policy: RememberedNetworkPolicyJson,
        source: RememberedNetworkPolicySource,
        validatedAt: Long?,
    ): RememberedNetworkPolicyEntity = sampleRememberedPolicyEntity()

    override suspend fun recordApplied(
        policy: RememberedNetworkPolicyEntity,
        appliedAt: Long?,
    ): RememberedNetworkPolicyEntity = policy

    override suspend fun recordFailure(
        policy: RememberedNetworkPolicyEntity,
        failedAt: Long?,
        allowSuppression: Boolean,
    ): RememberedNetworkPolicyEntity {
        recordFailureError?.let { throw it }
        failures += policy
        return policy
    }

    override suspend fun deletePolicy(
        id: Long,
        fingerprintHash: String,
    ): Int = 0

    override suspend fun clearAll() = Unit
}

internal class TestNetworkDnsPathPreferenceStore : NetworkDnsPathPreferenceStore {
    private val preferences = linkedMapOf<String, com.poyka.ripdpi.data.dns.EncryptedDnsPathCandidate>()

    override suspend fun getPreferredPath(
        fingerprintHash: String,
    ): com.poyka.ripdpi.data.dns.EncryptedDnsPathCandidate? = preferences[fingerprintHash]

    override suspend fun clearAll() {
        preferences.clear()
    }

    override suspend fun deleteForFingerprint(fingerprintHash: String) {
        preferences.remove(fingerprintHash)
    }

    override suspend fun rememberPreferredPath(
        fingerprint: NetworkFingerprint,
        path: com.poyka.ripdpi.data.dns.EncryptedDnsPathCandidate,
        recordedAt: Long?,
    ): NetworkDnsPathPreferenceEntity {
        val fingerprintHash = fingerprint.scopeKey()
        preferences[fingerprintHash] = path
        return NetworkDnsPathPreferenceEntity(
            fingerprintHash = fingerprintHash,
            summaryJson = Json.encodeToString(fingerprint.summary()),
            pathJson = Json.encodeToString(path),
            updatedAt = recordedAt ?: 0L,
        )
    }

    fun setPreferredPath(
        fingerprintHash: String,
        path: com.poyka.ripdpi.data.dns.EncryptedDnsPathCandidate,
    ) {
        preferences[fingerprintHash] = path
    }
}

internal class TestNetworkDnsBlockedPathStore : com.poyka.ripdpi.data.diagnostics.store.NetworkDnsBlockedPathStore {
    private val blocked = mutableMapOf<String, MutableSet<String>>()
    val recorded = mutableListOf<Triple<String, String, String>>()

    override suspend fun getBlockedPathKeys(fingerprintHash: String): Set<String> = blocked[fingerprintHash].orEmpty()

    override suspend fun recordBlockedPath(
        fingerprintHash: String,
        pathKey: String,
        blockReason: String,
    ) {
        blocked.getOrPut(fingerprintHash) { mutableSetOf() }.add(pathKey)
        recorded.add(Triple(fingerprintHash, pathKey, blockReason))
    }

    override suspend fun clearAll() {
        blocked.clear()
        recorded.clear()
    }

    override suspend fun clearForFingerprint(fingerprintHash: String) {
        blocked.remove(fingerprintHash)
        recorded.removeAll { it.first == fingerprintHash }
    }
}

internal class TestServerCapabilityStore : ServerCapabilityStore {
    private val relayRecords = linkedMapOf<String, ServerCapabilityRecord>()
    private val directPathRecords = linkedMapOf<String, ServerCapabilityRecord>()

    override suspend fun relayCapabilitiesForFingerprint(fingerprintHash: String): List<ServerCapabilityRecord> =
        relayRecords.values
            .filter { it.fingerprintHash == fingerprintHash }
            .sortedByDescending(ServerCapabilityRecord::updatedAt)

    override suspend fun directPathCapabilitiesForFingerprint(fingerprintHash: String): List<ServerCapabilityRecord> =
        directPathRecords.values
            .filter { it.fingerprintHash == fingerprintHash }
            .sortedByDescending(ServerCapabilityRecord::updatedAt)

    override suspend fun rememberRelayObservation(
        fingerprint: NetworkFingerprint,
        authority: String,
        relayProfileId: String?,
        observation: ServerCapabilityObservation,
        source: String,
        recordedAt: Long?,
    ): ServerCapabilityRecord =
        rememberRecord(
            records = relayRecords,
            scope = ServerCapabilityScope.Relay,
            fingerprint = fingerprint,
            authority = authority,
            relayProfileId = relayProfileId,
            observation = observation,
            source = source,
            recordedAt = recordedAt,
        )

    override suspend fun rememberDirectPathObservation(
        fingerprint: NetworkFingerprint,
        authority: String,
        observation: ServerCapabilityObservation,
        source: String,
        recordedAt: Long?,
    ): ServerCapabilityRecord =
        rememberRecord(
            records = directPathRecords,
            scope = ServerCapabilityScope.DirectPath,
            fingerprint = fingerprint,
            authority = authority,
            relayProfileId = null,
            observation = observation,
            source = source,
            recordedAt = recordedAt,
        )

    override suspend fun clearAll() {
        relayRecords.clear()
        directPathRecords.clear()
    }

    private fun rememberRecord(
        records: MutableMap<String, ServerCapabilityRecord>,
        scope: ServerCapabilityScope,
        fingerprint: NetworkFingerprint,
        authority: String,
        relayProfileId: String?,
        observation: ServerCapabilityObservation,
        source: String,
        recordedAt: Long?,
    ): ServerCapabilityRecord {
        val normalizedAuthority = authority.trim().lowercase()
        val fingerprintHash = fingerprint.scopeKey()
        val recordKey = buildRecordKey(fingerprintHash, normalizedAuthority, observation.ipSetDigest, relayProfileId)
        val existing = records[recordKey]
        val existingEnvelope = existing?.effectiveTransportPolicyEnvelope()
        val envelope = buildEnvelope(observation, existingEnvelope)
        val record =
            ServerCapabilityRecord(
                scope = scope.wireValue,
                fingerprintHash = fingerprintHash,
                authority = normalizedAuthority,
                relayProfileId = relayProfileId ?: existing?.relayProfileId,
                quicUsable = observation.quicUsable ?: envelope?.derivedQuicUsable() ?: existing?.quicUsable,
                udpUsable = observation.udpUsable ?: envelope?.derivedUdpUsable() ?: existing?.udpUsable,
                authModeAccepted = observation.authModeAccepted ?: existing?.authModeAccepted,
                multiplexReusable = observation.multiplexReusable ?: existing?.multiplexReusable,
                shadowTlsCamouflageAccepted =
                    observation.shadowTlsCamouflageAccepted ?: existing?.shadowTlsCamouflageAccepted,
                naiveHttpsProxyAccepted =
                    observation.naiveHttpsProxyAccepted ?: existing?.naiveHttpsProxyAccepted,
                fallbackRequired =
                    observation.fallbackRequired ?: envelope?.derivedFallbackRequired()
                        ?: existing?.fallbackRequired,
                repeatedHandshakeFailureClass =
                    observation.repeatedHandshakeFailureClass
                        ?: envelope?.derivedHandshakeFailureClass()
                        ?: existing?.repeatedHandshakeFailureClass,
                transportPolicyEnvelope = envelope,
                policyConfirmedAt =
                    observation.policyConfirmedAt?.takeIf { it > 0L } ?: existing?.policyConfirmedAt,
                policyFailureCount = observation.policyFailureCount ?: existing?.policyFailureCount ?: 0,
                source = source,
                updatedAt = recordedAt ?: 0L,
            )
        records[recordKey] = record
        return record
    }

    private fun buildRecordKey(
        fingerprintHash: String,
        normalizedAuthority: String,
        ipSetDigest: String?,
        relayProfileId: String?,
    ): String =
        buildString {
            append(fingerprintHash)
            append('|')
            append(normalizedAuthority)
            ipSetDigest?.trim()?.takeIf { it.isNotEmpty() }?.let {
                append('|')
                append(it.lowercase())
            }
            append('|')
            append(relayProfileId.orEmpty())
        }

    private fun buildEnvelope(
        observation: ServerCapabilityObservation,
        existingEnvelope: TransportPolicyEnvelope?,
    ): TransportPolicyEnvelope? {
        val hasPolicyData =
            observation.transportPolicy != null ||
                observation.ipSetDigest != null ||
                observation.dnsClassification != null ||
                observation.transportClass != null ||
                observation.reasonCode != null ||
                observation.cooldownUntil != null
        if (!hasPolicyData) return existingEnvelope
        val observationPolicy = observation.transportPolicy
        return if (observationPolicy != null) {
            TransportPolicyEnvelope(
                version = CurrentTransportPolicyEnvelopeVersion,
                policy = observationPolicy,
                ipSetDigest = observation.ipSetDigest?.trim().orEmpty(),
                dnsClassification = observation.dnsClassification ?: existingEnvelope?.dnsClassification,
                transportClass = observation.transportClass,
                reasonCode = observation.reasonCode,
                cooldownUntil = observation.cooldownUntil?.takeIf { it > 0L },
            )
        } else {
            TransportPolicyEnvelope(
                version = CurrentTransportPolicyEnvelopeVersion,
                policy = existingEnvelope?.policy ?: TransportPolicy(),
                ipSetDigest =
                    observation.ipSetDigest
                        ?.trim()
                        .orEmpty()
                        .ifEmpty { existingEnvelope?.ipSetDigest.orEmpty() },
                dnsClassification = observation.dnsClassification ?: existingEnvelope?.dnsClassification,
                transportClass = observation.transportClass ?: existingEnvelope?.transportClass,
                reasonCode = observation.reasonCode ?: existingEnvelope?.reasonCode,
                cooldownUntil = observation.cooldownUntil?.takeIf { it > 0L } ?: existingEnvelope?.cooldownUntil,
            )
        }
    }
}

internal class TestNetworkEdgePreferenceStore : NetworkEdgePreferenceStore {
    private val preferences =
        linkedMapOf<Triple<String, String, String>, List<com.poyka.ripdpi.data.network.PreferredEdgeCandidate>>()

    override suspend fun getPreferredEdges(
        fingerprintHash: String,
        host: String,
        transportKind: String,
    ): List<com.poyka.ripdpi.data.network.PreferredEdgeCandidate> =
        preferences[Triple(fingerprintHash, host.lowercase(), transportKind.lowercase())].orEmpty()

    override suspend fun getPreferredEdgesForRuntime(
        fingerprintHash: String,
    ): Map<String, List<com.poyka.ripdpi.data.network.PreferredEdgeCandidate>> =
        preferences
            .filterKeys { (storedFingerprintHash, _, _) -> storedFingerprintHash == fingerprintHash }
            .entries
            .groupBy({ it.key.second }, { it.value })
            .mapValues { (_, value) -> value.flatten() }
            .filterValues { it.isNotEmpty() }

    override suspend fun clearAll() {
        preferences.clear()
    }

    override suspend fun rememberPreferredEdges(
        fingerprint: NetworkFingerprint,
        host: String,
        transportKind: String,
        edges: List<com.poyka.ripdpi.data.network.PreferredEdgeCandidate>,
        recordedAt: Long?,
    ): NetworkEdgePreferenceEntity {
        val key = Triple(fingerprint.scopeKey(), host.lowercase(), transportKind.lowercase())
        preferences[key] = edges
        return NetworkEdgePreferenceEntity(
            fingerprintHash = key.first,
            host = key.second,
            transportKind = key.third,
            summaryJson = Json.encodeToString(fingerprint.summary()),
            edgesJson = Json.encodeToString(edges),
            updatedAt = recordedAt ?: 0L,
        )
    }

    override suspend fun recordEdgeResult(
        fingerprint: NetworkFingerprint,
        host: String,
        transportKind: String,
        ip: String,
        success: Boolean,
        recordedAt: Long?,
        echCapable: Boolean,
        cdnProvider: String?,
    ): NetworkEdgePreferenceEntity {
        val key = Triple(fingerprint.scopeKey(), host.lowercase(), transportKind.lowercase())
        val existing = preferences[key].orEmpty()
        val updated =
            existing
                .toMutableList()
                .apply {
                    val index = indexOfFirst { it.ip == ip }
                    if (index >= 0) {
                        this[index] =
                            this[index].copy(
                                successCount = this[index].successCount + if (success) 1 else 0,
                                failureCount = this[index].failureCount + if (success) 0 else 1,
                                lastValidatedAt = if (success) recordedAt else this[index].lastValidatedAt,
                                lastFailedAt = if (success) this[index].lastFailedAt else recordedAt,
                                echCapable = this[index].echCapable || echCapable,
                                cdnProvider = cdnProvider ?: this[index].cdnProvider,
                            )
                    } else {
                        add(
                            com.poyka.ripdpi.data.network.PreferredEdgeCandidate(
                                ip = ip,
                                transportKind = key.third,
                                ipVersion = if (ip.contains(':')) "ipv6" else "ipv4",
                                successCount = if (success) 1 else 0,
                                failureCount = if (success) 0 else 1,
                                lastValidatedAt = if (success) recordedAt else null,
                                lastFailedAt = if (success) null else recordedAt,
                                echCapable = echCapable,
                                cdnProvider = cdnProvider,
                            ),
                        )
                    }
                }
        return rememberPreferredEdges(
            fingerprint = fingerprint,
            host = host,
            transportKind = transportKind,
            edges = updated,
            recordedAt = recordedAt,
        )
    }
}

internal class TestAppSettingsRepository(
    initial: AppSettings = AppSettingsSerializer.defaultValue,
) : AppSettingsRepository {
    private val state = MutableStateFlow(initial)
    var failNextUpdateAfterWrite = false

    override val settings: Flow<AppSettings> = state.asStateFlow()

    override suspend fun snapshot(): AppSettings = state.value

    override suspend fun update(transform: AppSettings.Builder.() -> Unit) {
        state.value =
            state.value
                .toBuilder()
                .apply(transform)
                .build()
        if (failNextUpdateAfterWrite) {
            failNextUpdateAfterWrite = false
            error("settings update failed after write")
        }
    }

    override suspend fun replace(settings: AppSettings) {
        state.value = settings
    }
}

internal class TestProxyGroupRepository(
    initial: List<ProxyGroup> = emptyList(),
) : ProxyGroupRepository {
    private val state = MutableStateFlow(initial)

    override suspend fun add(group: ProxyGroup) {
        state.value = state.value.filterNot { it.id == group.id } + group
    }

    override suspend fun update(group: ProxyGroup) {
        state.value = state.value.map { if (it.id == group.id) group else it }
    }

    override suspend fun compensateReplacement(groups: List<ProxyGroup>) {
        state.value = groups
    }

    override suspend fun delete(
        preparation: com.poyka.ripdpi.data.profile.ProfileMutationPreparation,
        id: String,
    ) {
        state.value = state.value.filterNot { it.id == id }
    }

    override suspend fun replaceAll(
        receipt: com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt,
        groups: List<ProxyGroup>,
    ) {
        state.value =
            groups
    }

    override suspend fun list(): List<ProxyGroup> = state.value

    override fun groups(): Flow<List<ProxyGroup>> = state.asStateFlow()
}

internal class TestConnectionPolicyResolver(
    initialResolution: ConnectionPolicyResolution = sampleResolution(),
) : ConnectionPolicyResolver {
    data class ResolveCall(
        val mode: Mode,
        val resolverOverride: TemporaryResolverOverride?,
        val fingerprint: NetworkFingerprint?,
        val handoverClassification: String?,
    )

    private val queuedResolutions = ArrayDeque<Result<ConnectionPolicyResolution>>()
    private var fallbackResolution: ConnectionPolicyResolution = initialResolution

    val calls = mutableListOf<ResolveCall>()
    var handoverFailure: Exception? = null

    fun enqueue(vararg resolutions: ConnectionPolicyResolution) {
        queuedResolutions.addAll(resolutions.map(Result.Companion::success))
        if (resolutions.isNotEmpty()) {
            fallbackResolution = resolutions.last()
        }
    }

    fun enqueueFailure(error: Exception) {
        queuedResolutions.add(Result.failure(error))
    }

    override suspend fun resolve(
        mode: Mode,
        resolverOverride: TemporaryResolverOverride?,
        fingerprint: NetworkFingerprint?,
        handoverClassification: String?,
    ): ConnectionPolicyResolution {
        calls += ResolveCall(mode, resolverOverride, fingerprint, handoverClassification)
        if (handoverClassification != null) handoverFailure?.let { throw it }
        queuedResolutions.removeFirstOrNull()?.let { return it.getOrThrow() }
        return if (resolverOverride != null) {
            fallbackResolution.copy(
                activeDns = resolverOverride.toActiveDnsSettings(),
                resolverFallbackReason = resolverOverride.reason,
            )
        } else {
            fallbackResolution
        }
    }
}

internal class StaticAwgEgressSelectionProvider(
    private val request: AwgActivationRequest?,
) : AwgEgressSelectionProvider {
    override suspend fun selectedAwgEgress(): AwgActivationRequest? = request
}

internal class TestNetworkHandoverMonitor : NetworkHandoverMonitor {
    private val eventsState = MutableSharedFlow<NetworkHandoverEvent>(extraBufferCapacity = 8)
    override val events: SharedFlow<NetworkHandoverEvent> = eventsState.asSharedFlow()

    suspend fun emit(event: NetworkHandoverEvent) {
        eventsState.emit(event)
    }
}

internal class TestNativeNetworkSnapshotProvider(
    var snapshot: NativeNetworkSnapshot = NativeNetworkSnapshot(transport = "wifi"),
    var captureFailure: Throwable? = null,
) : NativeNetworkSnapshotProvider {
    override fun capture(): NativeNetworkSnapshot {
        captureFailure?.let { throw it }
        return snapshot
    }
}

internal class TestProxyRuntime(
    internal val events: MutableList<String> = mutableListOf(),
) : RipDpiProxyRuntime {
    private var exitCode = CompletableDeferred<Int>()
    private val ready = CompletableDeferred<Unit>()

    var startFailure: Throwable? = null
    var awaitReadyFailure: Exception? = null
    var stopFailure: Throwable? = null
    var completeOnStopFailure: Boolean = false
    var keepRunningOnStop: Boolean = false
    var ignoreStartCancellation: Boolean = false
    var beforeReady: suspend () -> Unit = {}
    var beforeStop: suspend () -> Unit = {}
    var telemetryFailure: Throwable? = null
    var forwardingEvidenceFailure: Throwable? = null
    var beforeForwardingEvidence: suspend () -> Unit = {}
    var forwardingEvidence: ProxyForwardingEvidence = ProxyForwardingEvidence.Empty
    var telemetry: NativeRuntimeSnapshot =
        NativeRuntimeSnapshot(
            source = "proxy",
            state = "running",
            health = "healthy",
            listenerAddress = "127.0.0.1:1080",
        )
    var lastPreferences: RipDpiProxyPreferences? = null
        private set
    var stopCount: Int = 0
        private set
    var updatedSnapshots: Int = 0
        private set

    override suspend fun startProxy(preferences: ProxyRuntimeConfig): Int {
        check(preferences is RipDpiProxyPreferences)
        lastPreferences = preferences
        events += "proxy:start"
        startFailure?.let {
            ready.completeExceptionally(it)
            throw it
        }
        ready.complete(Unit)
        return if (ignoreStartCancellation) {
            withContext(NonCancellable) { exitCode.await() }
        } else {
            exitCode.await()
        }
    }

    override suspend fun awaitReady(timeoutMillis: Long) {
        beforeReady()
        awaitReadyFailure?.let { throw it }
        ready.await()
    }

    override suspend fun stopProxy() {
        stopCount += 1
        events += "proxy:stop"
        beforeStop()
        stopFailure?.let { failure ->
            if (completeOnStopFailure && !exitCode.isCompleted) exitCode.complete(0)
            throw failure
        }
        if (!keepRunningOnStop && !exitCode.isCompleted) {
            exitCode.complete(0)
        }
    }

    override suspend fun pollTelemetry(): NativeRuntimeSnapshot {
        telemetryFailure?.let { throw it }
        return telemetry
    }

    override suspend fun pollForwardingEvidence(): ProxyForwardingEvidence {
        beforeForwardingEvidence()
        forwardingEvidenceFailure?.let { throw it }
        return forwardingEvidence
    }

    override suspend fun updateNetworkSnapshot(snapshot: NativeNetworkSnapshot) {
        updatedSnapshots += 1
    }

    fun complete(code: Int) {
        if (!exitCode.isCompleted) {
            exitCode.complete(code)
        }
    }
}

internal class TestRipDpiProxyFactory(
    private val runtimeFactory: () -> TestProxyRuntime = { TestProxyRuntime() },
) : RipDpiProxyFactory {
    val runtimes = mutableListOf<TestProxyRuntime>()

    val lastRuntime: TestProxyRuntime
        get() = runtimes.last()

    override fun create(): RipDpiProxyRuntime =
        runtimeFactory().also { runtime ->
            runtimes += runtime
        }
}

internal class TestRelayRuntime(
    internal val events: MutableList<String> = mutableListOf(),
) : RipDpiRelayRuntime {
    private var exitCode = CompletableDeferred<Int>()
    private val ready = CompletableDeferred<Unit>()

    var startFailure: Throwable? = null
    var awaitReadyFailure: Exception? = null
    var stopFailure: Throwable? = null
    var keepRunningOnStop: Boolean = false
    var telemetryFailure: Throwable? = null
    var beforeTelemetry: () -> Unit = {}
    var telemetry: NativeRuntimeSnapshot =
        NativeRuntimeSnapshot(
            source = "relay",
            state = "running",
            health = "healthy",
            listenerAddress = "127.0.0.1:1080",
        )
    var lastConfig: ResolvedRipDpiRelayConfig? = null
        private set
    var stopCount: Int = 0
        private set

    override suspend fun start(config: ResolvedRipDpiRelayConfig): Int {
        lastConfig = config
        events += "relay:start"
        startFailure?.let {
            ready.completeExceptionally(it)
            throw it
        }
        ready.complete(Unit)
        return exitCode.await()
    }

    override suspend fun awaitReady(timeoutMillis: Long) {
        awaitReadyFailure?.let { throw it }
        ready.await()
    }

    override suspend fun stop() {
        stopCount += 1
        events += "relay:stop"
        stopFailure?.let { throw it }
        if (!keepRunningOnStop && !exitCode.isCompleted) {
            exitCode.complete(0)
        }
    }

    override suspend fun pollTelemetry(): NativeRuntimeSnapshot {
        beforeTelemetry()
        telemetryFailure?.let { throw it }
        return telemetry
    }

    fun complete(code: Int) {
        if (!exitCode.isCompleted) {
            exitCode.complete(code)
        }
    }

    fun fail(error: Exception) {
        exitCode.completeExceptionally(error)
    }
}

internal class TestRipDpiRelayFactory(
    private val runtimeFactory: () -> TestRelayRuntime = { TestRelayRuntime() },
) : RipDpiRelayFactory {
    val runtimes = mutableListOf<TestRelayRuntime>()

    val lastRuntime: TestRelayRuntime
        get() = runtimes.last()

    override fun create(): RipDpiRelayRuntime =
        runtimeFactory().also { runtime ->
            runtimes += runtime
        }
}

internal class TestNaiveProxyRuntimeFactory(
    private val runtimeFactory: () -> TestRelayRuntime = { TestRelayRuntime() },
) : NaiveProxyRuntimeFactory {
    val runtimes = mutableListOf<TestRelayRuntime>()

    override fun create(): RipDpiRelayRuntime =
        runtimeFactory().also { runtime ->
            runtimes += runtime
        }
}

internal class TestGoogleAppsScriptRelayRuntimeFactory(
    private val runtimeFactory: () -> TestRelayRuntime = { TestRelayRuntime() },
) : GoogleAppsScriptRelayRuntimeFactory {
    val runtimes = mutableListOf<TestRelayRuntime>()

    override fun create(): RipDpiRelayRuntime =
        runtimeFactory().also { runtime ->
            runtimes += runtime
        }
}

internal class TestCloudflarePublishRuntimeFactory(
    private val runtimeFactory: () -> TestRelayRuntime = { TestRelayRuntime() },
) : CloudflarePublishRuntimeFactory {
    val runtimes = mutableListOf<TestRelayRuntime>()

    override fun create(): RipDpiRelayRuntime =
        runtimeFactory().also { runtime ->
            runtimes += runtime
        }
}

internal class TestPluggableTransportRuntimeFactory(
    private val runtimeFactory: () -> TestRelayRuntime = { TestRelayRuntime() },
) : PluggableTransportRuntimeFactory {
    val runtimes = mutableListOf<TestRelayRuntime>()

    override fun create(): RipDpiRelayRuntime =
        runtimeFactory().also { runtime ->
            runtimes += runtime
        }
}

internal class TestRelayProfileStore : RelayProfileStore {
    val profiles = linkedMapOf<String, RelayProfileRecord>()

    override suspend fun load(profileId: String): RelayProfileRecord? = profiles[profileId]

    override suspend fun list(): List<RelayProfileRecord> = profiles.values.toList()

    override suspend fun save(profile: RelayProfileRecord) {
        profiles[profile.id] = profile
    }

    override suspend fun clear(profileId: String) {
        profiles.remove(profileId)
    }
}

internal class TestRelayCredentialStore : RelayCredentialStore {
    val credentials = linkedMapOf<String, RelayCredentialRecord>()

    override suspend fun load(profileId: String): RelayCredentialRecord? = credentials[profileId]

    override suspend fun save(credentials: RelayCredentialRecord) {
        this.credentials[credentials.profileId] = credentials
    }

    override suspend fun clear(profileId: String) {
        credentials.remove(profileId)
    }
}

internal class TestSelectorRelayRuntimeProfileResolver(
    var selected: SelectedSelectorRelay? = null,
) : SelectorRelayRuntimeProfileResolver {
    var resolveCalls: Int = 0
        private set

    override suspend fun resolve(): SelectedSelectorRelay? {
        resolveCalls += 1
        return selected
    }
}

internal class TestUpstreamRelayRuntimeConfigResolver(
    var resolvedConfig: ResolvedRipDpiRelayConfig = sampleResolvedRelayConfig(),
    var failure: Throwable? = null,
    var localNetworkDependent: Boolean = false,
) : UpstreamRelayRuntimeConfigResolver,
    LocalNetworkAwareRelayRuntimeConfigResolver {
    val requests = mutableListOf<Pair<RipDpiRelayConfig, OwnedRelayQuicMigrationConfig>>()

    override suspend fun resolve(
        config: RipDpiRelayConfig,
        inputs: RelayResolutionInputs,
        expectedSelection: com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationSelection?,
    ): ResolvedRipDpiRelayConfig {
        requests += config to inputs.quic
        failure?.let { throw it }
        return resolvedConfig
    }

    override suspend fun resolveWithLocalNetworkDependency(
        config: RipDpiRelayConfig,
        inputs: RelayResolutionInputs,
        expectedSelection: com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationSelection?,
    ): LocalNetworkAwareRelayConfigResolution =
        LocalNetworkAwareRelayConfigResolution(
            config = resolve(config, inputs, expectedSelection),
            localNetworkDependent = localNetworkDependent,
        )
}

internal const val TestVlessRealityPublicKey = "q6urq6urq6urq6urq6urq6urq6urq6urq6urq6urq6s="
internal const val TestVlessRealityShortId = "abcd1234"
internal const val TestVlessRealityEntryShortId = "11112222"
internal const val TestVlessRealityExitShortId = "22223333"

internal fun sampleResolvedRelayConfig(
    kind: String = RelayKindVlessReality,
    profileId: String = "edge",
): ResolvedRipDpiRelayConfig =
    ResolvedRipDpiRelayConfig(
        enabled = true,
        kind = kind,
        profileId = profileId,
        server = "relay.example",
        serverPort = 443,
        serverName = "relay.example",
        realityPublicKey = TestVlessRealityPublicKey,
        realityShortId = TestVlessRealityShortId,
        chainEntryServer = "",
        chainEntryPort = 0,
        chainEntryServerName = "",
        chainEntryPublicKey = "",
        chainEntryShortId = "",
        chainExitServer = "",
        chainExitPort = 0,
        chainExitServerName = "",
        chainExitPublicKey = "",
        chainExitShortId = "",
        masqueUrl = "",
        masqueUseHttp2Fallback = false,
        localSocksHost = "127.0.0.1",
        localSocksPort = 1080,
        udpEnabled = false,
        tcpFallbackEnabled = false,
        tlsFingerprintProfile = "chrome_stable",
    )

internal class TestWarpRuntime(
    internal val events: MutableList<String> = mutableListOf(),
) : RipDpiWarpRuntime {
    private var exitCode = CompletableDeferred<Int>()
    private val ready = CompletableDeferred<Unit>()

    var startFailure: Throwable? = null
    var awaitReadyFailure: Exception? = null
    var beforeReady: suspend () -> Unit = {}
    var stopFailure: Throwable? = null
    var telemetryFailure: Throwable? = null
    var telemetry: NativeRuntimeSnapshot =
        NativeRuntimeSnapshot(
            source = "warp",
            state = "running",
            health = "healthy",
        )
    var lastConfig: com.poyka.ripdpi.core.ResolvedRipDpiWarpConfig? = null
        private set
    var stopCount: Int = 0
        private set

    override suspend fun start(config: com.poyka.ripdpi.core.ResolvedRipDpiWarpConfig): Int {
        lastConfig = config
        events += "warp:start"
        startFailure?.let {
            ready.completeExceptionally(it)
            throw it
        }
        ready.complete(Unit)
        return exitCode.await()
    }

    override suspend fun awaitReady(timeoutMillis: Long) {
        awaitReadyFailure?.let { throw it }
        ready.await()
        beforeReady()
    }

    override suspend fun stop() {
        stopCount += 1
        events += "warp:stop"
        stopFailure?.let { throw it }
        if (!exitCode.isCompleted) {
            exitCode.complete(0)
        }
    }

    override suspend fun pollTelemetry(): NativeRuntimeSnapshot {
        telemetryFailure?.let { throw it }
        return telemetry
    }

    fun complete(code: Int) {
        if (!exitCode.isCompleted) {
            exitCode.complete(code)
        }
    }
}

internal class TestRipDpiWarpFactory(
    private val runtimeFactory: () -> TestWarpRuntime = { TestWarpRuntime() },
) : RipDpiWarpFactory {
    val runtimes = mutableListOf<TestWarpRuntime>()

    val lastRuntime: TestWarpRuntime
        get() = runtimes.last()

    override fun create(): RipDpiWarpRuntime =
        runtimeFactory().also { runtime ->
            runtimes += runtime
        }
}

internal class TestWarpRuntimeConfigResolver : WarpRuntimeConfigResolver {
    var lastConfig: RipDpiWarpConfig? = null
        private set

    override suspend fun resolve(
        config: RipDpiWarpConfig,
        requestedReference: com.poyka.ripdpi.service.provider.warp.RequestedWarpRuntimeReference?,
        networkScopeKey: String?,
        networkMode: RelayRuntimeNetworkMode,
    ): com.poyka.ripdpi.service.provider.warp.ResolvedWarpRuntimeStart {
        lastConfig = config
        return com.poyka.ripdpi.service.provider.warp.ResolvedWarpRuntimeStart(
            com.poyka.ripdpi.core.ResolvedRipDpiWarpConfig(
                enabled = config.enabled,
                profileId = "warp-test",
                accountKind = "consumer_free",
                deviceId = "device-1",
                accessToken = "token-1",
                clientId = "AQID",
                privateKey = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
                publicKey = "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB=",
                peerPublicKey = "CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC=",
                interfaceAddressV4 = "172.16.0.2/32",
                interfaceAddressV6 = null,
                endpoint =
                    com.poyka.ripdpi.core.ResolvedRipDpiWarpEndpoint(
                        host = "162.159.192.1",
                        ipv4 = "162.159.192.1",
                        ipv6 = null,
                        port = 2408,
                        source = "test",
                    ),
                routeMode = config.routeMode,
                routeHosts = config.routeHosts,
                builtInRulesEnabled = config.builtInRulesEnabled,
                endpointSelectionMode = config.endpointSelectionMode,
                manualEndpoint = config.manualEndpoint,
                scannerEnabled = config.scannerEnabled,
                scannerParallelism = config.scannerParallelism,
                scannerMaxRttMs = config.scannerMaxRttMs,
                amnezia = config.amnezia,
                localSocksHost = config.localSocksHost,
                localSocksPort = config.localSocksPort,
                localSocksAuth = config.localSocksAuth,
            ),
            requestedPatch = null,
        )
    }
}

internal class TestTun2SocksBridge(
    internal val events: MutableList<String> = mutableListOf(),
) : Tun2SocksBridge {
    var startedConfig: Tun2SocksConfig? = null
        private set
    val startedConfigs = mutableListOf<Tun2SocksConfig>()
    var startedTunFd: Int? = null
        private set
    var startedFlowAttributionBridge: Any? = null
        private set
    var stopCount: Int = 0
        private set
    var beforeStart: (suspend () -> Unit)? = null
    var beforeStop: suspend () -> Unit = {}
    var startFailure: Throwable? = null
    var stopFailure: Throwable? = null
    var telemetryFailure: Throwable? = null
    var forwardingEvidenceFailure: Throwable? = null
    var beforeForwardingEvidence: suspend () -> Unit = {}
    var forwardingEvidence: TunForwardingEvidence = TunForwardingEvidence()
    var telemetry: NativeRuntimeSnapshot =
        NativeRuntimeSnapshot(
            source = "tunnel",
            state = "running",
            health = "healthy",
        )
    var statsValue: TunnelStats = TunnelStats()

    override suspend fun start(
        config: Tun2SocksConfig,
        tunFd: Int,
        flowAttributionBridge: Any?,
    ) {
        events += "tunnel:start"
        startedConfig = config
        startedConfigs += config
        startedTunFd = tunFd
        startedFlowAttributionBridge = flowAttributionBridge
        beforeStart?.invoke()
        startFailure?.let { throw it }
    }

    override suspend fun stop() {
        stopCount += 1
        events += "tunnel:stop"
        beforeStop()
        stopFailure?.let { throw it }
    }

    override suspend fun stats(): TunnelStats = statsValue

    override suspend fun telemetry(): NativeRuntimeSnapshot {
        telemetryFailure?.let { throw it }
        return telemetry.copy(tunnelStats = statsValue)
    }

    override suspend fun forwardingEvidence(): TunForwardingEvidence {
        beforeForwardingEvidence()
        forwardingEvidenceFailure?.let { throw it }
        return forwardingEvidence
    }
}

internal class TestTun2SocksBridgeFactory(
    val bridge: TestTun2SocksBridge = TestTun2SocksBridge(),
    additionalBridges: List<TestTun2SocksBridge> = emptyList(),
) : Tun2SocksBridgeFactory {
    private val queuedBridges =
        ArrayDeque<TestTun2SocksBridge>().apply {
            add(bridge)
            addAll(additionalBridges)
        }

    override fun create(): Tun2SocksBridge = if (queuedBridges.isNotEmpty()) queuedBridges.removeFirst() else bridge
}

internal class TestVpnTunnelSession(
    override val tunFd: Int = 7,
    private val events: MutableList<String> = mutableListOf(),
) : VpnTunnelSession {
    var closed: Boolean = false
        private set
    var beforeClose: (() -> Unit)? = null

    override fun close() {
        beforeClose?.invoke()
        closed = true
        events += "vpn:session-close"
    }
}

internal class TestVpnTunnelSessionProvider(
    private val events: MutableList<String> = mutableListOf(),
    var session: TestVpnTunnelSession = TestVpnTunnelSession(events = events),
) : VpnTunnelSessionProvider {
    var beforeEstablish: (() -> Unit)? = null
    var establishFailure: Throwable? = null
    var lastDns: String? = null
        private set
    var lastIpv6: Boolean? = null
        private set
    var lastAppRoutingPlan: VpnAppRoutingPlan? = null
        private set
    var lastInterfaceSettings: AppSettings? = null
        private set
    var lastProfileInterface: VpnProfileInterface? = null
    var lastNetworkParameters: VpnTunnelNetworkParameters? = null
        private set
    var lastHttpProxyPort: Int? = null
        private set

    override suspend fun establish(
        host: VpnTunnelBuilderHost,
        dns: String,
        ipv6: Boolean,
        appRoutingPlan: VpnAppRoutingPlan,
        interfaceSettings: AppSettings,
        httpProxyPort: Int?,
        networkParameters: VpnTunnelNetworkParameters,
        profileInterface: VpnProfileInterface?,
    ): VpnTunnelSession {
        lastDns = dns
        lastIpv6 = ipv6
        lastAppRoutingPlan = appRoutingPlan
        lastInterfaceSettings = interfaceSettings
        lastHttpProxyPort = httpProxyPort
        lastNetworkParameters = networkParameters
        lastProfileInterface = profileInterface
        events += "vpn:establish"
        beforeEstablish?.invoke()
        establishFailure?.let { throw it }
        return session
    }
}

internal class TestProxyServiceHost(
    override val serviceScope: CoroutineScope,
) : ServiceCoordinatorHost {
    val notifications = mutableListOf<TunnelStats>()
    val stopRequests = mutableListOf<Int?>()
    var stopsAfterQueuedCommands = 0
        private set

    override fun updateNotification(
        tunnelStats: TunnelStats,
        interactive: Boolean,
    ) {
        notifications += tunnelStats
    }

    override fun requestStopSelf(stopSelfStartId: Int?) {
        stopRequests += stopSelfStartId
    }

    override fun requestStopAfterQueuedCommands() {
        stopsAfterQueuedCommands += 1
    }
}

internal class TestVpnServiceHost(
    override val serviceScope: CoroutineScope,
    private val lifecycleEvents: MutableList<String>? = null,
) : VpnCoordinatorHost {
    private val installedPackagesState = MutableStateFlow<Set<String>>(emptySet())
    val notifications = mutableListOf<TunnelStats>()
    val stopRequests = mutableListOf<Int?>()
    var stopsAfterQueuedCommands = 0
        private set
    var vpnConsentRevoked = true

    override fun isVpnConsentRevoked(): Boolean = vpnConsentRevoked

    var underlyingNetworkSyncs: Int = 0
    var directDnsApplyCount: Int = 0
    var directDnsApplyResult: Boolean = false
    var directDnsLeaseGeneration: Long = 0L
    var lastDirectDnsCandidates: List<String> = emptyList()
    var lastDirectDnsNetworkHandle: Long? = null
    var builderSession: VpnTunnelSession? = TestVpnTunnelSession()
    var tunnelNetworkParameters: VpnTunnelNetworkParameters = VpnTunnelNetworkParameters()
    var appRoutingPlan: VpnAppRoutingPlan = VpnAppRoutingPlan.Disallow(emptySet())
    var appRoutingPlanResolver:
        ((AppSettings, Collection<PackageRoutingRule>, Set<String>) -> VpnAppRoutingPlan)? = null
    var lastPackageRoutingRules: Collection<PackageRoutingRule> = emptyList()
        private set
    var lastInstalledPackages: Set<String> = emptySet()
        private set
    var appRoutingPlanResolutions: Int = 0
        private set
    var lastBuilderAppRoutingPlan: VpnAppRoutingPlan? = null
        private set

    override fun updateNotification(
        tunnelStats: TunnelStats,
        interactive: Boolean,
    ) {
        notifications += tunnelStats
    }

    override fun requestStopSelf(stopSelfStartId: Int?) {
        stopRequests += stopSelfStartId
    }

    override fun requestStopAfterQueuedCommands() {
        stopsAfterQueuedCommands += 1
    }

    override fun prepareDirectDnsUnderlay(
        candidates: List<String>,
        leaseGeneration: Long?,
    ): Long {
        underlyingNetworkSyncs += 1
        lastDirectDnsCandidates = candidates
        lastDirectDnsNetworkHandle = leaseGeneration
        lifecycleEvents?.add("dns:prepare")
        return directDnsPrepareToken
    }

    var directDnsPrepareToken: Long = 1L

    override fun finishDirectDnsUnderlay(
        token: Long,
        action: DirectDnsUnderlayAction,
    ): Boolean {
        when (action) {
            DirectDnsUnderlayAction.Commit -> {
                directDnsApplyCount += 1
                directDnsLeaseGeneration = token
            }

            DirectDnsUnderlayAction.FailClosed -> {
                directDnsLeaseGeneration = 0L
            }

            DirectDnsUnderlayAction.Abort -> {}
        }
        lifecycleEvents?.add("dns:${action.name.lowercase()}:$token")
        return action == DirectDnsUnderlayAction.Commit && directDnsApplyResult
    }

    override fun currentTunnelNetworkParameters(): VpnTunnelNetworkParameters = tunnelNetworkParameters

    override fun currentInstalledPackages(): Set<String> = installedPackagesState.value

    override fun observeInstalledPackages(): Flow<Set<String>> = installedPackagesState.asStateFlow()

    fun updateInstalledPackages(packages: Set<String>) {
        installedPackagesState.value = packages
    }

    override suspend fun resolveAppRoutingPlan(
        settings: AppSettings,
        packageRoutingRules: Collection<PackageRoutingRule>,
        installedPackages: Set<String>,
    ): VpnAppRoutingPlan {
        appRoutingPlanResolutions += 1
        lastPackageRoutingRules = packageRoutingRules
        lastInstalledPackages = installedPackages
        return appRoutingPlanResolver?.invoke(settings, packageRoutingRules, installedPackages) ?: appRoutingPlan
    }

    override suspend fun createTunnelBuilder(
        dns: String,
        ipv6: Boolean,
        appRoutingPlan: VpnAppRoutingPlan,
        interfaceSettings: AppSettings,
        httpProxyPort: Int?,
        networkParameters: VpnTunnelNetworkParameters,
        profileInterface: VpnProfileInterface?,
    ): VpnTunnelBuilder =
        object : VpnTunnelBuilder {
            override fun establish(): VpnTunnelSession? = builderSession
        }.also { lastBuilderAppRoutingPlan = appRoutingPlan }
}

internal fun sampleFingerprint(
    dnsServers: List<String> = listOf("1.1.1.1"),
    transport: String = "wifi",
): NetworkFingerprint =
    NetworkFingerprint(
        transport = transport,
        networkValidated = true,
        captivePortalDetected = false,
        privateDnsMode = "system",
        dnsServers = dnsServers,
        wifi =
            WifiNetworkIdentityTuple(
                ssid = "home",
                bssid = "00:11:22:33:44:55",
                gateway = "192.168.1.1",
            ),
    )

internal fun sampleRememberedPolicyJson(mode: Mode = Mode.Proxy): RememberedNetworkPolicyJson =
    RememberedNetworkPolicyJson(
        fingerprintHash = "fingerprint",
        mode = mode.preferenceValue,
        summary = sampleFingerprint().summary(),
        proxyConfigJson = "{}",
        winningTcpStrategyFamily = "tcp-family",
    )

internal fun sampleRememberedPolicyEntity(mode: Mode = Mode.Proxy): RememberedNetworkPolicyEntity =
    RememberedNetworkPolicyEntity(
        fingerprintHash = "fingerprint",
        mode = mode.preferenceValue,
        summaryJson = Json.encodeToString(sampleFingerprint().summary()),
        proxyConfigJson = "{}",
        winningTcpStrategyFamily = "tcp-family",
        source = RememberedNetworkPolicySource.AUTOMATIC_PROBING_BACKGROUND.encodeStorageValue(),
        status = "validated",
        firstObservedAt = 1L,
        updatedAt = 1L,
    )

internal fun sampleResolution(
    mode: Mode = Mode.Proxy,
    settings: AppSettings = AppSettingsSerializer.defaultValue,
    activeDns: ActiveDnsSettings = settings.activeDnsSettings(),
    proxyPreferences: RipDpiProxyPreferences = RipDpiProxyUIPreferences(),
    policySignature: String = "policy-signature",
    appliedPolicy: RememberedNetworkPolicyJson? = sampleRememberedPolicyJson(mode),
    matchedPolicy: RememberedNetworkPolicyEntity? = null,
    networkScopeKey: String? = sampleFingerprint().scopeKey(),
    resolverFallbackReason: String? = null,
    localNetworkDependent: Boolean = false,
): ConnectionPolicyResolution =
    ConnectionPolicyResolution(
        catalogGeneration = 0,
        requestedConfiguration = sampleRequestedConfiguration(mode, settings, proxyPreferences, activeDns),
        settings = settings,
        proxyPreferences = proxyPreferences,
        activeDns = activeDns,
        matchedNetworkPolicy = matchedPolicy,
        appliedPolicy = appliedPolicy,
        networkScopeKey = networkScopeKey,
        fingerprintHash = networkScopeKey,
        policySignature = policySignature,
        resolverFallbackReason = resolverFallbackReason,
        localNetworkDependent = localNetworkDependent,
    )

internal class TestPermissionWatchdog : PermissionWatchdog {
    private val changeFlow = MutableSharedFlow<PermissionChangeEvent>(extraBufferCapacity = 8)

    override val changes: SharedFlow<PermissionChangeEvent> = changeFlow.asSharedFlow()

    fun emit(event: PermissionChangeEvent) {
        changeFlow.tryEmit(event)
    }
}

internal class TestVpnProtectFailureMonitor : VpnProtectFailureMonitor {
    private val eventFlow = MutableSharedFlow<VpnProtectFailureEvent>(extraBufferCapacity = 8)

    override val events: SharedFlow<VpnProtectFailureEvent> = eventFlow.asSharedFlow()

    override fun report(event: VpnProtectFailureEvent) {
        eventFlow.tryEmit(event)
    }
}

internal class TestScreenStateObserver(
    interactive: Boolean = true,
) : ScreenStateObserver {
    override val isInteractive: StateFlow<Boolean> = MutableStateFlow(interactive)
}

internal class NoOpRipDpiAmneziaWgFactory(
    private val runtimeFactory: () -> NoOpRipDpiAmneziaWgRuntime = { NoOpRipDpiAmneziaWgRuntime() },
) : RipDpiAmneziaWgFactory {
    val runtimes = mutableListOf<NoOpRipDpiAmneziaWgRuntime>()
    val lastRuntime: NoOpRipDpiAmneziaWgRuntime
        get() = runtimes.last()

    override fun create(): RipDpiAmneziaWgRuntime =
        runtimeFactory().also { runtime ->
            runtimes += runtime
        }
}

internal class NoOpRipDpiAmneziaWgRuntime(
    private val events: MutableList<String> = mutableListOf(),
) : RipDpiAmneziaWgRuntime {
    private val exitCode = CompletableDeferred<Int>()
    var lastConfig: ResolvedRipDpiAmneziaWgConfig? = null
        private set

    override suspend fun start(config: ResolvedRipDpiAmneziaWgConfig): Int {
        lastConfig = config
        events += "awg:start"
        return exitCode.await()
    }

    override suspend fun awaitReady(timeoutMillis: Long) = Unit

    override suspend fun stop() {
        events += "awg:stop"
        if (!exitCode.isCompleted) exitCode.complete(0)
    }

    override suspend fun pollTelemetry(): NativeRuntimeSnapshot = NativeRuntimeSnapshot.idle(source = "amneziawg")

    fun complete(code: Int) {
        if (!exitCode.isCompleted) {
            exitCode.complete(code)
        }
    }
}

internal class TestAmneziaWgRuntimeConfigResolver : AmneziaWgRuntimeConfigResolver {
    override fun resolve(request: AwgActivationRequest): ResolvedRipDpiAmneziaWgConfig =
        ResolvedRipDpiAmneziaWgConfig(
            enabled = false,
            profileId = request.profileId,
            privateKey = request.privateKey,
            peerPublicKey = request.peerPublicKey,
            endpointHost = request.endpointHost,
            endpointPort = request.endpointPort,
            interfaceAddressV4 = request.interfaceAddressV4,
            localSocksHost = "127.0.0.1",
            localSocksPort = 10808,
        )
}

private val SampleRuntimeConfigurationIdentities = RuntimeConfigurationIdentityFactory()

internal fun sampleRequestedConfiguration(
    mode: Mode = Mode.Proxy,
    settings: AppSettings = AppSettingsSerializer.defaultValue,
    preferences: RipDpiProxyPreferences = RipDpiProxyUIPreferences.fromSettings(settings),
    dns: ActiveDnsSettings = settings.activeDnsSettings(),
): RequestedRuntimeConfiguration {
    val relayInputs = RelayResolutionInputs.capture(settings, RuntimeExperimentSelection())
    val transport =
        connectionPolicyTransportMaterial(mode, preferences) +
            vpnConfigurationMaterial(mode, settings) + listOf(settings.strategyChainYaml) +
            relayInputs.identityMaterial()
    val dnsMaterial = connectionPolicyDnsMaterial(dns)
    return RequestedRuntimeConfiguration(
        SampleRuntimeConfigurationIdentities.capture(transport, dnsMaterial),
        relayInputs,
        com.poyka.ripdpi.data.runtime.state
            .RuntimeConfigurationSelection("native"),
        dns.runtimeDnsSummary(),
        settings.strategySummary(),
        VpnTunnelConfigurationInput(settings, emptyList()),
        transport,
        dnsMaterial,
        null,
        null,
    )
}

internal fun testRequestedRuntimeConfigurationCapture(
    secrets: ProxySessionSecretResolver = ProxySessionSecretResolver(EmptyWsTunnelWorkerCredentialStore),
    routing: DestinationRoutingPolicySource = EmptyDestinationRoutingPolicySource,
    groups: ProxyGroupRepository = TestProxyGroupRepository(),
): RequestedRuntimeConfigurationCapture {
    val context = org.robolectric.RuntimeEnvironment.getApplication()
    val credentials = FakeWarpCredentialStore()
    val mutations =
        TestProfileMutationCoordinator(
            TestAppSettingsRepository(AppSettingsSerializer.defaultValue),
            com.poyka.ripdpi.data.profile
                .SharedPreferencesWarpProfileStore(context),
            credentials,
            FakeWarpEndpointStore(),
        )
    val authority =
        com.poyka.ripdpi.data
            .testPauseAuthority()
    return RequestedRuntimeConfigurationCapture(
        RuntimeConfigurationIdentityFactory(),
        RuntimeConfigurationCatalogCapture(
            mutations,
            TestRelayProfileStore(),
            TestRelayCredentialStore(),
            credentials,
            FakeDurableXrayProfileStore(),
            FakeSelectionStore(),
            object : SelectorRelayRuntimeProfileResolver {
                override suspend fun resolve(): SelectedSelectorRelay? = null
            },
        ),
        routing,
        secrets,
        groups,
        authority,
        object : RuntimeExperimentSelectionProvider {
            override fun current() = RuntimeExperimentSelection()
        },
        LocalPacketBackendRuntime,
    )
}

internal fun testRelayResolutionInputs(
    quic: OwnedRelayQuicMigrationConfig = OwnedRelayQuicMigrationConfig(),
    tlsProfile: String = com.poyka.ripdpi.data.strategy.TlsFingerprintProfileChromeStable,
    featureFlags: Map<String, Boolean> = emptyMap(),
): RelayResolutionInputs = RelayResolutionInputs(tlsProfile, featureFlags, quic)
