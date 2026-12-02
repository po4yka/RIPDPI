package com.poyka.ripdpi.diagnostics.evidence.runtime

import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.DefaultServiceStateStore
import com.poyka.ripdpi.data.NativeRuntimeEvent
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.OrderedServiceStateStore
import com.poyka.ripdpi.data.ServiceHistoryEvent
import com.poyka.ripdpi.data.ServiceTelemetrySnapshot
import com.poyka.ripdpi.data.TunnelStats
import com.poyka.ripdpi.data.diagnostics.schema.policy.RememberedNetworkPolicyEntity
import com.poyka.ripdpi.data.diagnostics.store.ActiveConnectionPolicy
import com.poyka.ripdpi.data.diagnostics.store.ActiveConnectionPolicyStore
import com.poyka.ripdpi.data.diagnostics.store.DefaultRememberedNetworkPolicyStore
import com.poyka.ripdpi.data.network.NetworkFingerprintSummary
import com.poyka.ripdpi.data.network.NetworkPathAssociationActiveDefault
import com.poyka.ripdpi.data.network.NetworkPathAssociationServiceBinder
import com.poyka.ripdpi.data.network.NetworkPathObservation
import com.poyka.ripdpi.data.network.RememberedNetworkPolicyJson
import com.poyka.ripdpi.data.network.RememberedNetworkPolicyProofDurationMs
import com.poyka.ripdpi.data.network.RememberedNetworkPolicyProofTransferBytes
import com.poyka.ripdpi.data.network.RememberedNetworkPolicySource
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.FailureClass
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.RttBand
import com.poyka.ripdpi.data.status.RuntimeFieldTelemetry
import com.poyka.ripdpi.data.status.Sender
import com.poyka.ripdpi.diagnostics.evidence.context.DiagnosticsContextProvider
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsHistoryStores
import com.poyka.ripdpi.diagnostics.evidence.context.NetworkMetadataProvider
import com.poyka.ripdpi.diagnostics.evidence.context.TestDiagnosticsHistoryClock
import com.poyka.ripdpi.diagnostics.export.createRuntimeHistoryMonitor
import com.poyka.ripdpi.diagnostics.model.DeviceContextModel
import com.poyka.ripdpi.diagnostics.model.DiagnosticContextModel
import com.poyka.ripdpi.diagnostics.model.EnvironmentContextModel
import com.poyka.ripdpi.diagnostics.model.NetworkPathSnapshotPair
import com.poyka.ripdpi.diagnostics.model.NetworkPathValidationEvidence
import com.poyka.ripdpi.diagnostics.model.NetworkSnapshotModel
import com.poyka.ripdpi.diagnostics.model.PermissionContextModel
import com.poyka.ripdpi.diagnostics.model.ServiceContextModel
import com.poyka.ripdpi.proto.AppSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class RuntimeHistoryMonitorTest {
    @Test
    fun `headless runtime startup activates network callback source once`() =
        runTest {
            val source = CountingNetworkPathValidationSource()
            val monitor =
                createRuntimeHistoryMonitor(
                    appSettingsRepository = RecorderFakeAppSettingsRepository(),
                    stores = FakeDiagnosticsHistoryStores(),
                    networkMetadataProvider = RecorderFakeNetworkMetadataProvider(),
                    diagnosticsContextProvider = RecorderFakeDiagnosticsContextProvider(),
                    serviceStateStore = DefaultServiceStateStore(),
                    networkPathValidationSource = source,
                )

            monitor.start()
            monitor.start()

            assertEquals(1, source.accessCount)
        }

    @Test
    fun `failure without active session creates failed connection history`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val serviceStateStore = DefaultServiceStateStore()
            val monitor =
                createRuntimeHistoryMonitor(
                    appSettingsRepository = RecorderFakeAppSettingsRepository(),
                    stores = stores,
                    networkMetadataProvider = RecorderFakeNetworkMetadataProvider(),
                    diagnosticsContextProvider = RecorderFakeDiagnosticsContextProvider(),
                    serviceStateStore = serviceStateStore,
                )

            monitor.start()
            Thread.sleep(100)
            serviceStateStore.emitFailed(Sender.Proxy, FailureReason.NativeError("boom"))

            waitUntil {
                stores.usageSessionsState.value.isNotEmpty() &&
                    stores.nativeEventsState.value.isNotEmpty() &&
                    stores.telemetryState.value.isNotEmpty() &&
                    stores.snapshotsState.value.isNotEmpty() &&
                    stores.contextsState.value.isNotEmpty()
            }

            val session = stores.usageSessionsState.value.single()
            val event = stores.nativeEventsState.value.single { it.source == "proxy" }
            val telemetrySample = stores.telemetryState.value.single()
            val snapshot = stores.snapshotsState.value.single()
            val context = stores.contextsState.value.single()

            assertEquals("Failed", session.connectionState)
            assertEquals("boom", session.failureMessage)
            assertEquals("native_io", session.failureClass)
            assertNotNull(session.finishedAt)
            assertEquals(session.id, event.connectionSessionId)
            assertEquals("proxy", event.source)
            assertEquals("error", event.level)
            assertEquals("Failed", telemetrySample.connectionState)
            assertEquals("native_io", telemetrySample.failureClass)
            assertEquals(1, stores.failureArtifactBatchCount.get())
            assertEquals("failure", snapshot.snapshotKind)
            assertEquals("failure", context.contextKind)
            assertEquals(session.id, snapshot.connectionSessionId)
            assertEquals(session.id, context.connectionSessionId)
            assertEquals(session.id, telemetrySample.connectionSessionId)
            assertEquals(session.finishedAt, snapshot.capturedAt)
            assertEquals(snapshot.capturedAt, context.capturedAt)
            assertEquals(snapshot.capturedAt, telemetrySample.createdAt)
            assertEquals(snapshot.capturedAt, event.createdAt)
        }

    @Test
    fun `a blocked VPN records its failure and recovery in one open session`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val state = DefaultServiceStateStore()
            createRuntimeHistoryMonitor(
                appSettingsRepository = RecorderFakeAppSettingsRepository(),
                stores = stores,
                networkMetadataProvider = RecorderFakeNetworkMetadataProvider(),
                diagnosticsContextProvider = RecorderFakeDiagnosticsContextProvider(),
                serviceStateStore = state,
            ).start()
            state.setStatus(AppStatus.Running, Mode.VPN)
            waitUntil { stores.usageSessionsState.value.any { it.connectionState == "Running" } }
            val id =
                stores.usageSessionsState.value
                    .single()
                    .id
            state.setStatus(AppStatus.Blocked, Mode.VPN)
            state.emitFailed(Sender.Proxy, FailureReason.NativeError("handover failed"))
            waitUntil {
                stores.usageSessionsState.value.any {
                    it.connectionState == "Blocked" &&
                        it.failureMessage == "handover failed"
                }
            }
            val blocked = stores.usageSessionsState.value.single()
            assertEquals(id, blocked.id)
            assertNull(blocked.finishedAt)
            assertNull(blocked.endedReason)
            state.setStatus(AppStatus.Running, Mode.VPN)
            waitUntil { stores.usageSessionsState.value.any { it.connectionState == "Running" } }
            state.setStatus(AppStatus.Halted, Mode.VPN)
            waitUntil { stores.usageSessionsState.value.any { it.finishedAt != null } }
            val stopped = stores.usageSessionsState.value.single()
            assertEquals(id, stopped.id)
            assertEquals("Stopped", stopped.connectionState)
            assertNull(stopped.failureMessage)
        }

    @Test
    fun `failed batch leaves no partial session or evidence`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val serviceStateStore = DefaultServiceStateStore()
            val monitor =
                createRuntimeHistoryMonitor(
                    appSettingsRepository = RecorderFakeAppSettingsRepository(),
                    stores = stores,
                    networkMetadataProvider = RecorderFakeNetworkMetadataProvider(),
                    diagnosticsContextProvider = RecorderFakeDiagnosticsContextProvider(),
                    serviceStateStore = serviceStateStore,
                )
            stores.beforeInsertNativeSessionEvent = { error("forced monitor batch failure") }

            monitor.start()
            Thread.sleep(100)
            serviceStateStore.emitFailed(Sender.Proxy, FailureReason.NativeError("boom"))
            waitUntil { stores.failureArtifactBatchCount.get() == 1 }

            assertTrue(stores.usageSessionsState.value.isEmpty())
            assertTrue(stores.snapshotsState.value.isEmpty())
            assertTrue(stores.contextsState.value.isEmpty())
            assertTrue(stores.telemetryState.value.isEmpty())
            assertTrue(stores.nativeEventsState.value.isEmpty())
        }

    @Test
    fun `running session records sampled telemetry and deduplicated runtime events`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val serviceStateStore = DefaultServiceStateStore()
            val monitor =
                createRuntimeHistoryMonitor(
                    appSettingsRepository =
                        RecorderFakeAppSettingsRepository(
                            defaultAppSettings()
                                .toBuilder()
                                .setDiagnosticsSampleIntervalSeconds(5)
                                .build(),
                        ),
                    stores = stores,
                    networkMetadataProvider = RecorderFakeNetworkMetadataProvider(),
                    diagnosticsContextProvider = RecorderFakeDiagnosticsContextProvider(),
                    serviceStateStore = serviceStateStore,
                )

            monitor.start()
            serviceStateStore.setStatus(AppStatus.Running, Mode.VPN)
            emitRunningTelemetryWithCloudflare(serviceStateStore)

            waitUntil(timeoutMillis = 8_000) {
                stores.telemetryState.value.any { it.resolverId == "cloudflare" } &&
                    stores.snapshotsState.value.isNotEmpty() &&
                    stores.contextsState.value.isNotEmpty() &&
                    stores.nativeEventsState.value.count { it.source == "proxy" } == 1
            }

            val session = stores.usageSessionsState.value.single()
            val telemetrySample = stores.telemetryState.value.last { it.resolverId == "cloudflare" }
            assertRunningSessionFields(session)
            assertCloudflaretelemetrySampleFields(telemetrySample)
            assertEquals(1, stores.nativeEventsState.value.count { it.source == "proxy" })
            assertTrue(stores.snapshotsState.value.all { it.connectionSessionId == session.id })
            val connectionSamples = stores.snapshotsState.value.filter { it.snapshotKind == "connection_sample" }
            assertTrue(connectionSamples.isNotEmpty())
            assertEquals(stores.snapshotsState.value.size, connectionSamples.size)
            val storedNetwork =
                RuntimeHistoryJson.decodeFromString(
                    NetworkSnapshotModel.serializer(),
                    connectionSamples.last().payloadJson,
                )
            assertEquals(11L, storedNetwork.pathSnapshots?.captureGeneration)
            assertEquals(NetworkPathAssociationActiveDefault, storedNetwork.pathSnapshots?.vpn?.association)
            assertEquals(NetworkPathAssociationServiceBinder, storedNetwork.pathSnapshots?.underlay?.association)
            assertTrue(stores.contextsState.value.all { it.connectionSessionId == session.id })
            assertTrue(stores.telemetryState.value.all { it.connectionSessionId == session.id })

            serviceStateStore.setStatus(AppStatus.Halted, Mode.VPN)
            waitUntil {
                stores.usageSessionsState.value
                    .single()
                    .finishedAt != null
            }
            waitUntil {
                stores.telemetryState.value.any { sample ->
                    sample.connectionSessionId == session.id && sample.connectionState == "Stopped"
                }
            }
            val stoppedTelemetrySample =
                stores.telemetryState.value.last { sample ->
                    sample.connectionSessionId == session.id && sample.connectionState == "Stopped"
                }
            assertFalse(
                stores.usageSessionsState.value
                    .single()
                    .finishedAt == null,
            )
            assertEquals(1_024L, stoppedTelemetrySample.txBytes)
            assertEquals(2_048L, stoppedTelemetrySample.rxBytes)
        }

    private fun emitRunningTelemetryWithCloudflare(serviceStateStore: DefaultServiceStateStore) {
        serviceStateStore.updateTelemetry(
            ServiceTelemetrySnapshot(
                mode = Mode.VPN,
                status = AppStatus.Running,
                tunnelStats = TunnelStats(txPackets = 4, txBytes = 1_024, rxPackets = 5, rxBytes = 2_048),
                proxyTelemetry =
                    NativeRuntimeSnapshot(
                        source = "proxy",
                        state = "running",
                        health = "healthy",
                        routeChanges = 2,
                        lastFailureClass = "http_blockpage",
                        lastFallbackAction = "retry_with_matching_group",
                        nativeEvents =
                            listOf(
                                NativeRuntimeEvent(
                                    source = "proxy",
                                    level = "info",
                                    message = "accepted",
                                    createdAt = 100L,
                                ),
                            ),
                    ),
                tunnelTelemetry =
                    NativeRuntimeSnapshot(
                        source = "tunnel",
                        state = "running",
                        health = "healthy",
                        resolverId = "cloudflare",
                        resolverProtocol = "doh",
                        resolverEndpoint = "https://cloudflare-dns.com/dns-query",
                        resolverLatencyMs = 38,
                        dnsFailuresTotal = 2,
                        resolverFallbackActive = true,
                        resolverFallbackReason = "UDP DNS showed dns_substitution",
                        networkHandoverClass = "transport_switch",
                    ),
                runtimeFieldTelemetry =
                    RuntimeFieldTelemetry(
                        failureClass = FailureClass.DnsInterference,
                        telemetryNetworkFingerprintHash = "v1:abc123",
                        winningTcpStrategyFamily = "hostfake",
                        winningQuicStrategyFamily = "quic_burst",
                        proxyRttBand = RttBand.Between50And99,
                        resolverRttBand = RttBand.Lt50,
                        proxyRouteRetryCount = 2,
                        tunnelRecoveryRetryCount = 1,
                    ),
                serviceStartedAt = System.currentTimeMillis(),
                restartCount = 1,
                updatedAt = System.currentTimeMillis(),
            ),
        )
        serviceStateStore.updateTelemetry(
            serviceStateStore.telemetry.value.copy(
                proxyTelemetry =
                    serviceStateStore.telemetry.value.proxyTelemetry.copy(
                        nativeEvents =
                            listOf(
                                NativeRuntimeEvent(
                                    source = "proxy",
                                    level = "info",
                                    message = "accepted",
                                    createdAt = 100L,
                                ),
                            ),
                    ),
                updatedAt = System.currentTimeMillis(),
            ),
        )
    }

    private fun assertRunningSessionFields(
        session: com.poyka.ripdpi.data.diagnostics.schema.policy.BypassUsageSessionEntity,
    ) {
        assertEquals("Running", session.connectionState)
        assertEquals("VPN", session.serviceMode)
        assertEquals(1_024L, session.txBytes)
        assertEquals(2_048L, session.rxBytes)
        assertEquals("dns_interference", session.failureClass)
        assertEquals("v1:abc123", session.telemetryNetworkFingerprintHash)
        assertEquals("hostfake", session.winningTcpStrategyFamily)
        assertEquals("quic_burst", session.winningQuicStrategyFamily)
        assertEquals("50_99", session.proxyRttBand)
        assertEquals("lt50", session.resolverRttBand)
        assertEquals(2L, session.proxyRouteRetryCount)
        assertEquals(1L, session.tunnelRecoveryRetryCount)
    }

    private fun assertCloudflaretelemetrySampleFields(
        telemetrySample: com.poyka.ripdpi.data.diagnostics.schema.telemetry.TelemetrySampleEntity,
    ) {
        assertEquals("cloudflare", telemetrySample.resolverId)
        assertEquals("doh", telemetrySample.resolverProtocol)
        assertEquals("https://cloudflare-dns.com/dns-query", telemetrySample.resolverEndpoint)
        assertEquals(38L, telemetrySample.resolverLatencyMs)
        assertEquals(2, telemetrySample.dnsFailuresTotal)
        assertTrue(telemetrySample.resolverFallbackActive)
        assertEquals("UDP DNS showed dns_substitution", telemetrySample.resolverFallbackReason)
        assertEquals("transport_switch", telemetrySample.networkHandoverClass)
        assertEquals("dns_interference", telemetrySample.failureClass)
        assertEquals("http_blockpage", telemetrySample.lastFailureClass)
        assertEquals("retry_with_matching_group", telemetrySample.lastFallbackAction)
        assertEquals("v1:abc123", telemetrySample.telemetryNetworkFingerprintHash)
        assertEquals("hostfake", telemetrySample.winningTcpStrategyFamily)
        assertEquals("quic_burst", telemetrySample.winningQuicStrategyFamily)
        assertEquals("50_99", telemetrySample.proxyRttBand)
        assertEquals("lt50", telemetrySample.resolverRttBand)
        assertEquals(2L, telemetrySample.proxyRouteRetryCount)
        assertEquals(1L, telemetrySample.tunnelRecoveryRetryCount)
    }

    @Test
    fun `handover policy rotation keeps previous remembered policy neutral`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val clock = TestDiagnosticsHistoryClock(currentTime = 1_000L)
            val serviceStateStore = DefaultServiceStateStore()
            val activePolicyStore = FakeActiveConnectionPolicyStore()
            val rememberedPolicyStore = DefaultRememberedNetworkPolicyStore(stores, clock)
            val firstPolicy =
                rememberedPolicyStore.rememberValidatedPolicy(
                    policy = rememberedPolicyJson("fingerprint-a", Mode.VPN),
                    source = RememberedNetworkPolicySource.MANUAL_SESSION,
                    validatedAt = 100L,
                )
            val secondPolicy =
                rememberedPolicyStore.rememberValidatedPolicy(
                    policy = rememberedPolicyJson("fingerprint-b", Mode.VPN),
                    source = RememberedNetworkPolicySource.MANUAL_SESSION,
                    validatedAt = 200L,
                )
            val monitor =
                createRuntimeHistoryMonitor(
                    appSettingsRepository = RecorderFakeAppSettingsRepository(),
                    stores = stores,
                    rememberedNetworkPolicyStore = rememberedPolicyStore,
                    networkMetadataProvider = RecorderFakeNetworkMetadataProvider(),
                    diagnosticsContextProvider = RecorderFakeDiagnosticsContextProvider(),
                    serviceStateStore = serviceStateStore,
                    activeConnectionPolicyStore = activePolicyStore,
                )

            monitor.start()
            serviceStateStore.setStatus(AppStatus.Running, Mode.VPN)
            waitUntil { stores.usageSessionsState.value.isNotEmpty() }

            applyHandoverPolicies(activePolicyStore, stores, firstPolicy, secondPolicy)

            val firstPersisted =
                requireNotNull(stores.getRememberedNetworkPolicy("fingerprint-a", Mode.VPN.preferenceValue))
            val secondPersisted =
                requireNotNull(stores.getRememberedNetworkPolicy("fingerprint-b", Mode.VPN.preferenceValue))
            val session = stores.usageSessionsState.value.single()

            assertEquals(0, firstPersisted.failureCount)
            assertEquals(0, firstPersisted.consecutiveFailureCount)
            assertEquals(1_000L, firstPersisted.lastAppliedAt)
            assertEquals(2_000L, secondPersisted.lastAppliedAt)
            assertEquals("fingerprint-b", session.rememberedPolicyMatchedFingerprintHash)
            assertEquals(
                RememberedNetworkPolicySource.MANUAL_SESSION.encodeStorageValue(),
                session.rememberedPolicySource,
            )
            assertEquals(true, session.rememberedPolicyAppliedByExactMatch)
            assertEquals(1, session.rememberedPolicyPreviousSuccessCount)
            assertEquals(0, session.rememberedPolicyPreviousFailureCount)
            assertEquals(0, session.rememberedPolicyPreviousConsecutiveFailureCount)
        }

    private fun applyHandoverPolicies(
        activePolicyStore: FakeActiveConnectionPolicyStore,
        stores: FakeDiagnosticsHistoryStores,
        firstPolicy: com.poyka.ripdpi.data.diagnostics.schema.policy.RememberedNetworkPolicyEntity,
        secondPolicy: com.poyka.ripdpi.data.diagnostics.schema.policy.RememberedNetworkPolicyEntity,
    ) {
        activePolicyStore.set(
            ActiveConnectionPolicy(
                mode = Mode.VPN,
                policy = rememberedPolicyJson("fingerprint-a", Mode.VPN),
                matchedPolicy = firstPolicy,
                usedRememberedPolicy = true,
                fingerprintHash = "fingerprint-a",
                policySignature = "policy-signature-a",
                appliedAt = 1_000L,
            ),
        )
        waitUntil {
            stores.rememberedPoliciesState.value.any {
                it.fingerprintHash == "fingerprint-a" &&
                    it.mode == Mode.VPN.preferenceValue &&
                    it.lastAppliedAt == 1_000L
            }
        }
        activePolicyStore.set(
            ActiveConnectionPolicy(
                mode = Mode.VPN,
                policy = rememberedPolicyJson("fingerprint-b", Mode.VPN),
                matchedPolicy = secondPolicy,
                usedRememberedPolicy = true,
                fingerprintHash = "fingerprint-b",
                policySignature = "policy-signature-b",
                appliedAt = 2_000L,
                restartReason = "network_handover",
                handoverClassification = "transport_switch",
            ),
        )
        waitUntil {
            stores.rememberedPoliciesState.value.any {
                it.fingerprintHash == "fingerprint-b" &&
                    it.mode == Mode.VPN.preferenceValue &&
                    it.lastAppliedAt == 2_000L
            }
        }
        waitUntil {
            stores.usageSessionsState.value
                .singleOrNull()
                ?.rememberedPolicyMatchedFingerprintHash == "fingerprint-b"
        }
    }

    @Test
    fun `starting monitor twice does not duplicate failure handling`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val serviceStateStore = DefaultServiceStateStore()
            val monitor =
                createRuntimeHistoryMonitor(
                    appSettingsRepository = RecorderFakeAppSettingsRepository(),
                    stores = stores,
                    networkMetadataProvider = RecorderFakeNetworkMetadataProvider(),
                    diagnosticsContextProvider = RecorderFakeDiagnosticsContextProvider(),
                    serviceStateStore = serviceStateStore,
                )

            monitor.start()
            monitor.start()
            Thread.sleep(100)
            serviceStateStore.emitFailed(Sender.Proxy, FailureReason.NativeError("boom"))

            waitUntil {
                stores.usageSessionsState.value.isNotEmpty() &&
                    stores.nativeEventsState.value.isNotEmpty() &&
                    stores.telemetryState.value.isNotEmpty()
            }

            assertEquals(1, stores.usageSessionsState.value.size)
            assertEquals(1, stores.nativeEventsState.value.count { it.source == "proxy" })
            assertEquals(1, stores.telemetryState.value.size)
        }
}

class RuntimeHistoryMonitorPolicyOutcomeTest {
    @Test
    fun `used remembered policy records failure when session ends before proof`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val clock = TestDiagnosticsHistoryClock(currentTime = 1_000L)
            val serviceStateStore = DefaultServiceStateStore()
            val activePolicyStore = FakeActiveConnectionPolicyStore()
            val rememberedPolicyStore = DefaultRememberedNetworkPolicyStore(stores, clock)
            val policy =
                rememberedPolicyStore.rememberValidatedPolicy(
                    policy = rememberedPolicyJson("fingerprint-fail", Mode.VPN),
                    source = RememberedNetworkPolicySource.MANUAL_SESSION,
                    validatedAt = 100L,
                )
            val monitor =
                createRuntimeHistoryMonitor(
                    appSettingsRepository = RecorderFakeAppSettingsRepository(),
                    stores = stores,
                    rememberedNetworkPolicyStore = rememberedPolicyStore,
                    networkMetadataProvider = RecorderFakeNetworkMetadataProvider(),
                    diagnosticsContextProvider = RecorderFakeDiagnosticsContextProvider(),
                    serviceStateStore = serviceStateStore,
                    activeConnectionPolicyStore = activePolicyStore,
                )

            monitor.start()
            serviceStateStore.setStatus(AppStatus.Running, Mode.VPN)
            waitUntil { stores.usageSessionsState.value.isNotEmpty() }

            activePolicyStore.set(
                ActiveConnectionPolicy(
                    mode = Mode.VPN,
                    policy = rememberedPolicyJson("fingerprint-fail", Mode.VPN),
                    matchedPolicy = policy,
                    usedRememberedPolicy = true,
                    fingerprintHash = "fingerprint-fail",
                    policySignature = "policy-signature-fail",
                    appliedAt = System.currentTimeMillis() - 1_000L,
                ),
            )
            waitUntil {
                stores.rememberedPoliciesState.value.any {
                    it.fingerprintHash == "fingerprint-fail" &&
                        it.lastAppliedAt != null
                }
            }

            serviceStateStore.emitFailed(Sender.Proxy, FailureReason.NativeError("boom"))
            serviceStateStore.setStatus(AppStatus.Halted, Mode.VPN)

            waitUntil {
                stores.rememberedPoliciesState.value.any {
                    it.fingerprintHash == "fingerprint-fail" &&
                        it.mode == Mode.VPN.preferenceValue &&
                        it.failureCount == 1
                }
            }

            val persisted =
                requireNotNull(stores.getRememberedNetworkPolicy("fingerprint-fail", Mode.VPN.preferenceValue))
            assertEquals(stores.usageSessionsState.value.joinToString(), 1, stores.usageSessionsState.value.size)
            val session = stores.usageSessionsState.value.single()
            assertEquals(1, persisted.failureCount)
            assertEquals(1, persisted.consecutiveFailureCount)
            assertEquals("fingerprint-fail", session.rememberedPolicyMatchedFingerprintHash)
            assertEquals(1, session.rememberedPolicyPreviousSuccessCount)
            assertEquals(0, session.rememberedPolicyPreviousFailureCount)
            assertEquals(0, session.rememberedPolicyPreviousConsecutiveFailureCount)
        }

    @Test
    fun `a long busy ordinary session neither creates nor validates a remembered policy`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val clock = TestDiagnosticsHistoryClock(currentTime = 1_000L)
            val serviceStateStore = DefaultServiceStateStore()
            val activePolicyStore = FakeActiveConnectionPolicyStore()
            val rememberedPolicyStore = DefaultRememberedNetworkPolicyStore(stores, clock)
            val monitor =
                createRuntimeHistoryMonitor(
                    appSettingsRepository = RecorderFakeAppSettingsRepository(),
                    stores = stores,
                    rememberedNetworkPolicyStore = rememberedPolicyStore,
                    networkMetadataProvider = RecorderFakeNetworkMetadataProvider(),
                    diagnosticsContextProvider = RecorderFakeDiagnosticsContextProvider(),
                    serviceStateStore = serviceStateStore,
                    activeConnectionPolicyStore = activePolicyStore,
                )

            monitor.start()
            serviceStateStore.setStatus(AppStatus.Running, Mode.VPN)
            waitUntil { stores.usageSessionsState.value.isNotEmpty() }

            activePolicyStore.set(
                ActiveConnectionPolicy(
                    mode = Mode.VPN,
                    policy = rememberedPolicyJson("fingerprint-success", Mode.VPN),
                    usedRememberedPolicy = false,
                    fingerprintHash = "fingerprint-success",
                    policySignature = "policy-signature-success",
                    appliedAt = System.currentTimeMillis() - RememberedNetworkPolicyProofDurationMs - 1_000L,
                ),
            )
            serviceStateStore.updateTelemetry(
                runningTelemetry(
                    txBytes = RememberedNetworkPolicyProofTransferBytes / 2,
                    rxBytes = RememberedNetworkPolicyProofTransferBytes / 2,
                ),
            )
            serviceStateStore.setStatus(AppStatus.Halted, Mode.VPN)

            waitUntil {
                stores.usageSessionsState.value
                    .single()
                    .finishedAt != null
            }

            val session = stores.usageSessionsState.value.single()
            assertTrue(stores.rememberedPoliciesState.value.isEmpty())
            assertNull(session.rememberedPolicyMatchedFingerprintHash)
            assertNull(session.rememberedPolicySource)
            assertNull(session.rememberedPolicyAppliedByExactMatch)
        }

    @Test
    fun `fallback to non remembered policy keeps remembered policy audit on session`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val clock = TestDiagnosticsHistoryClock(currentTime = 1_000L)
            val serviceStateStore = DefaultServiceStateStore()
            val activePolicyStore = FakeActiveConnectionPolicyStore()
            val rememberedPolicyStore = DefaultRememberedNetworkPolicyStore(stores, clock)
            val rememberedPolicy =
                rememberedPolicyStore.rememberValidatedPolicy(
                    policy = rememberedPolicyJson("fingerprint-match", Mode.VPN),
                    source = RememberedNetworkPolicySource.AUTOMATIC_PROBING_BACKGROUND,
                    validatedAt = 100L,
                )
            val monitor =
                createRuntimeHistoryMonitor(
                    appSettingsRepository = RecorderFakeAppSettingsRepository(),
                    stores = stores,
                    rememberedNetworkPolicyStore = rememberedPolicyStore,
                    networkMetadataProvider = RecorderFakeNetworkMetadataProvider(),
                    diagnosticsContextProvider = RecorderFakeDiagnosticsContextProvider(),
                    serviceStateStore = serviceStateStore,
                    activeConnectionPolicyStore = activePolicyStore,
                )

            monitor.start()
            serviceStateStore.setStatus(AppStatus.Running, Mode.VPN)
            waitUntil { stores.usageSessionsState.value.isNotEmpty() }

            activePolicyStore.set(
                ActiveConnectionPolicy(
                    mode = Mode.VPN,
                    policy = rememberedPolicyJson("fingerprint-match", Mode.VPN),
                    matchedPolicy = rememberedPolicy,
                    usedRememberedPolicy = true,
                    rememberedPolicyAppliedByExactMatch = true,
                    fingerprintHash = "fingerprint-match",
                    policySignature = "policy-signature-match",
                    appliedAt = 1_000L,
                ),
            )
            waitUntil {
                stores.usageSessionsState.value
                    .single()
                    .rememberedPolicyMatchedFingerprintHash == "fingerprint-match"
            }

            activePolicyStore.set(
                ActiveConnectionPolicy(
                    mode = Mode.VPN,
                    policy = rememberedPolicyJson("fingerprint-manual", Mode.VPN),
                    usedRememberedPolicy = false,
                    fingerprintHash = "fingerprint-manual",
                    policySignature = "policy-signature-manual",
                    appliedAt = 2_000L,
                ),
            )
            serviceStateStore.setStatus(AppStatus.Halted, Mode.VPN)
            waitUntil {
                stores.usageSessionsState.value
                    .single()
                    .finishedAt != null
            }

            assertTrue(stores.rememberedPoliciesState.value.none { it.fingerprintHash == "fingerprint-manual" })
            val session = stores.usageSessionsState.value.single()
            assertEquals("fingerprint-match", session.rememberedPolicyMatchedFingerprintHash)
            assertEquals(
                RememberedNetworkPolicySource.AUTOMATIC_PROBING_BACKGROUND.encodeStorageValue(),
                session.rememberedPolicySource,
            )
            assertEquals(true, session.rememberedPolicyAppliedByExactMatch)
        }
}

class RuntimeHistoryMonitorOrderingTest {
    @Test
    fun `delayed monitor attaches current telemetry to queued running session exactly once`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val serviceStateStore = DefaultServiceStateStore()
            serviceStateStore.setStatus(AppStatus.Running, Mode.VPN)
            serviceStateStore.updateTelemetry(queuedRunningTelemetry())
            val orderedStore = TelemetryBeforeRunningServiceStateStore(serviceStateStore)
            val monitor =
                createRuntimeHistoryMonitor(
                    appSettingsRepository = RecorderFakeAppSettingsRepository(),
                    stores = stores,
                    networkMetadataProvider = RecorderFakeNetworkMetadataProvider(),
                    diagnosticsContextProvider = RecorderFakeDiagnosticsContextProvider(),
                    serviceStateStore = orderedStore,
                )

            monitor.start()

            waitUntil(timeoutMillis = 8_000) {
                stores.usageSessionsState.value.size == 1 &&
                    stores.telemetryState.value.any { it.resolverId == "cloudflare" } &&
                    stores.nativeEventsState.value.count { it.source == "proxy" } == 1
            }
            val session = stores.usageSessionsState.value.single()
            assertTrue(stores.telemetryState.value.all { it.connectionSessionId == session.id })
            assertTrue(stores.nativeEventsState.value.all { it.connectionSessionId == session.id })
            assertEquals(1, stores.nativeEventsState.value.count { it.source == "proxy" })
        }

    private fun queuedRunningTelemetry(): ServiceTelemetrySnapshot =
        ServiceTelemetrySnapshot(
            mode = Mode.VPN,
            status = AppStatus.Running,
            proxyTelemetry =
                NativeRuntimeSnapshot(
                    source = "proxy",
                    nativeEvents =
                        listOf(
                            NativeRuntimeEvent(
                                source = "proxy",
                                level = "info",
                                message = "accepted",
                                createdAt = 100L,
                            ),
                        ),
                ),
            tunnelTelemetry =
                NativeRuntimeSnapshot(
                    source = "tunnel",
                    resolverId = "cloudflare",
                    resolverProtocol = "doh",
                ),
            updatedAt = System.currentTimeMillis(),
        )
}

private class CountingNetworkPathValidationSource : NetworkPathValidationSource {
    private val state = MutableStateFlow(NetworkPathValidationEvidence(captureStatus = "test_unavailable"))
    var accessCount = 0
        private set

    override val evidence: StateFlow<NetworkPathValidationEvidence>
        get() {
            accessCount += 1
            return state
        }
}

private fun rememberedPolicyJson(
    fingerprintHash: String,
    mode: Mode,
): RememberedNetworkPolicyJson =
    RememberedNetworkPolicyJson(
        fingerprintHash = fingerprintHash,
        mode = mode.preferenceValue,
        summary =
            NetworkFingerprintSummary(
                transport = "wifi",
                networkState = "validated",
                identityKind = "wifi",
                privateDnsMode = "system",
                dnsServerCount = 1,
            ),
        proxyConfigJson = """{"kind":"ui","listen_port":1080}""",
        winningTcpStrategyFamily = "hostfake",
        winningQuicStrategyFamily = "quic_burst",
        winningDnsStrategyFamily = "dns_doh",
    )

private class RecorderFakeAppSettingsRepository(
    initialSettings: AppSettings = defaultAppSettings(),
) : AppSettingsRepository {
    private val state = MutableStateFlow(initialSettings)

    override val settings: Flow<AppSettings> = state

    override suspend fun snapshot(): AppSettings = state.value

    override suspend fun update(transform: AppSettings.Builder.() -> Unit) {
        state.value =
            state.value
                .toBuilder()
                .apply(transform)
                .build()
    }

    override suspend fun replace(settings: AppSettings) {
        state.value = settings
    }
}

private fun defaultAppSettings(): AppSettings =
    AppSettings
        .newBuilder()
        .setRipdpiMode("vpn")
        .setProxyIp("127.0.0.1")
        .setProxyPort(1080)
        .setDiagnosticsMonitorEnabled(true)
        .setDiagnosticsSampleIntervalSeconds(15)
        .setDiagnosticsActiveProfileId("default")
        .setDiagnosticsHistoryRetentionDays(14)
        .setDiagnosticsExportIncludeHistory(true)
        .build()

private class RecorderFakeNetworkMetadataProvider : NetworkMetadataProvider {
    override suspend fun captureSnapshot(includePublicIp: Boolean): NetworkSnapshotModel =
        NetworkSnapshotModel(
            transport = "wifi",
            capabilities = listOf("validated"),
            dnsServers = listOf("1.1.1.1"),
            privateDnsMode = "system",
            mtu = 1_500,
            localAddresses = listOf("192.0.2.10"),
            publicIp = "198.51.100.8",
            publicAsn = "AS64500",
            captivePortalDetected = false,
            networkValidated = true,
            pathSnapshots =
                NetworkPathSnapshotPair(
                    captureGeneration = 11L,
                    vpn =
                        NetworkPathObservation(
                            association = NetworkPathAssociationActiveDefault,
                            generation = 3L,
                            transport = "vpn",
                        ),
                    underlay =
                        NetworkPathObservation(
                            association = NetworkPathAssociationServiceBinder,
                            generation = 7L,
                            transport = "wifi",
                        ),
                ),
            capturedAt = System.currentTimeMillis(),
        )
}

private class TelemetryBeforeRunningServiceStateStore(
    delegate: OrderedServiceStateStore,
) : OrderedServiceStateStore by delegate {
    private val initialTelemetryHandled = CompletableDeferred<Unit>()

    override val telemetry: StateFlow<ServiceTelemetrySnapshot> =
        SignallingStateFlow(delegate.telemetry) { initialTelemetryHandled.complete(Unit) }

    override val historyEvents: Flow<ServiceHistoryEvent> =
        flow {
            delegate.historyEvents.collect { event ->
                if (event is ServiceHistoryEvent.StatusChanged && event.status == AppStatus.Running) {
                    initialTelemetryHandled.await()
                }
                emit(event)
            }
        }
}

@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
private class SignallingStateFlow<T>(
    private val delegate: StateFlow<T>,
    private val onFirstValueHandled: () -> Unit,
) : StateFlow<T> by delegate {
    override suspend fun collect(collector: FlowCollector<T>): Nothing {
        var first = true
        delegate.collect { value ->
            collector.emit(value)
            if (first) {
                first = false
                onFirstValueHandled()
            }
        }
    }
}

private class RecorderFakeDiagnosticsContextProvider : DiagnosticsContextProvider {
    override suspend fun captureContext(): DiagnosticContextModel =
        DiagnosticContextModel(
            service =
                ServiceContextModel(
                    serviceStatus = "Running",
                    configuredMode = "VPN",
                    activeMode = "VPN",
                    selectedProfileId = "default",
                    selectedProfileName = "Default",
                    configSource = "ui",
                    proxyEndpoint = "127.0.0.1:1080",
                    desyncMethod = "split",
                    chainSummary = "tcp: split",
                    routeGroup = "1",
                    sessionUptimeMs = 1_000L,
                    lastNativeErrorHeadline = "none",
                    restartCount = 1,
                    hostAutolearnEnabled = "disabled",
                    learnedHostCount = 0,
                    penalizedHostCount = 0,
                    lastAutolearnHost = "",
                    lastAutolearnGroup = "",
                    lastAutolearnAction = "",
                ),
            permissions =
                PermissionContextModel(
                    vpnPermissionState = "enabled",
                    notificationPermissionState = "enabled",
                    batteryOptimizationState = "disabled",
                    dataSaverState = "disabled",
                ),
            device =
                DeviceContextModel(
                    appVersionName = "0.0.1",
                    appVersionCode = 1,
                    buildType = "debug",
                    androidVersion = "16",
                    apiLevel = 36,
                    manufacturer = "Google",
                    model = "Pixel",
                    primaryAbi = "arm64-v8a",
                    locale = "en-US",
                    timezone = "UTC",
                ),
            environment =
                EnvironmentContextModel(
                    batterySaverState = "disabled",
                    powerSaveModeState = "disabled",
                    networkMeteredState = "disabled",
                    roamingState = "disabled",
                ),
        )
}

private fun waitUntil(
    timeoutMillis: Long = 2_000,
    predicate: () -> Boolean,
) {
    val startedAt = System.nanoTime()
    val timeoutNanos = TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
    while (System.nanoTime() - startedAt < timeoutNanos) {
        if (predicate()) {
            return
        }
        Thread.sleep(25)
    }
    assertTrue("Timed out waiting for condition", predicate())
}

private class FakeActiveConnectionPolicyStore : ActiveConnectionPolicyStore {
    private val state = MutableStateFlow<Map<Mode, ActiveConnectionPolicy>>(emptyMap())

    override val activePolicies = state

    fun set(policy: ActiveConnectionPolicy) {
        state.value = state.value + (policy.mode to policy)
    }

    fun clear(mode: Mode) {
        state.value = state.value - mode
    }
}

private fun runningTelemetry(
    txBytes: Long,
    rxBytes: Long,
): ServiceTelemetrySnapshot {
    val now = System.currentTimeMillis()
    return ServiceTelemetrySnapshot(
        mode = Mode.VPN,
        status = AppStatus.Running,
        tunnelStats = TunnelStats(txPackets = 4, txBytes = txBytes, rxPackets = 5, rxBytes = rxBytes),
        proxyTelemetry =
            NativeRuntimeSnapshot(
                source = "proxy",
                state = "running",
                health = "healthy",
            ),
        tunnelTelemetry =
            NativeRuntimeSnapshot(
                source = "tunnel",
                state = "running",
                health = "healthy",
            ),
        serviceStartedAt = now,
        restartCount = 1,
        updatedAt = now,
    )
}
