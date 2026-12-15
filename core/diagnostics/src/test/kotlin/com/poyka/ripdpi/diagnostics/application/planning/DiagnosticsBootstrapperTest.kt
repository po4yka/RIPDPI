package com.poyka.ripdpi.diagnostics.application.planning

import com.poyka.ripdpi.data.diagnostics.schema.scan.ScanSessionEntity
import com.poyka.ripdpi.data.diagnostics.schema.telemetry.TelemetrySampleEntity
import com.poyka.ripdpi.data.diagnostics.store.DefaultRememberedNetworkPolicyStore
import com.poyka.ripdpi.data.runtime.evidence.PolicyHandoverEvent
import com.poyka.ripdpi.data.runtime.evidence.PolicyHandoverEventStore
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.diagnostics.application.DefaultDiagnosticsBootstrapper
import com.poyka.ripdpi.diagnostics.application.automatic.AutomaticProbeScheduler
import com.poyka.ripdpi.diagnostics.application.execution.AutomaticProbeLaunchOutcome
import com.poyka.ripdpi.diagnostics.application.execution.AutomaticProbeLauncher
import com.poyka.ripdpi.diagnostics.application.home.stage.EmptyBundledDiagnosticsCatalogOverrideSource
import com.poyka.ripdpi.diagnostics.contract.profile.BundledDiagnosticProfileWire
import com.poyka.ripdpi.diagnostics.contract.profile.BundledDiagnosticsCatalogWire
import com.poyka.ripdpi.diagnostics.contract.profile.BundledDiagnosticsPackWire
import com.poyka.ripdpi.diagnostics.contract.profile.ProfileExecutionPolicyWire
import com.poyka.ripdpi.diagnostics.contract.profile.ProfileSpecWire
import com.poyka.ripdpi.diagnostics.evidence.context.FakeAppSettingsRepository
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsHistoryStores
import com.poyka.ripdpi.diagnostics.evidence.context.FakePolicyHandoverEventStore
import com.poyka.ripdpi.diagnostics.evidence.context.TestDiagnosticsHistoryClock
import com.poyka.ripdpi.diagnostics.evidence.context.defaultDiagnosticsAppSettings
import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsTestJson
import com.poyka.ripdpi.diagnostics.evidence.runtime.RuntimeHistoryStartup
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveExporter
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveRequest
import com.poyka.ripdpi.diagnostics.finalization.RawPathSettlementBarrier
import com.poyka.ripdpi.diagnostics.model.DiagnosticsArchive
import com.poyka.ripdpi.diagnostics.model.DomainTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import javax.inject.Provider

@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticsBootstrapperTest {
    private val json = diagnosticsTestJson()

    @Test
    fun `initialize starts runtime history only once`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            val runtimeHistoryStartup = RecordingRuntimeHistoryStartup()
            val archiveExporter = RecordingArchiveExporter()
            val bootstrapper =
                createBootstrapper(
                    stores = stores,
                    runtimeHistoryStartup = runtimeHistoryStartup,
                    archiveExporter = archiveExporter,
                    importBundledProfilesOnInitialize = false,
                    scope = backgroundScope,
                )

            bootstrapper.initialize()
            bootstrapper.initialize()

            assertEquals(1, runtimeHistoryStartup.startCalls)
            assertEquals(0, archiveExporter.cleanupCalls)

            runCurrent()

            assertEquals(1, archiveExporter.cleanupCalls)
        }

    @Test
    fun `initialize registers only one automatic probe subscription`() =
        runTest {
            val stores =
                FakeDiagnosticsHistoryStores().also { history ->
                    history.telemetryState.value =
                        listOf(
                            telemetrySample(createdAt = System.currentTimeMillis()),
                        )
                }
            val runtimeHistoryStartup = RecordingRuntimeHistoryStartup()
            val archiveExporter = RecordingArchiveExporter()
            val handoverStore = FakePolicyHandoverEventStore()
            val launcher = BootstrapperRecordingAutomaticProbeLauncher()
            val bootstrapper =
                createBootstrapper(
                    stores = stores,
                    runtimeHistoryStartup = runtimeHistoryStartup,
                    archiveExporter = archiveExporter,
                    policyHandoverEventStore = handoverStore,
                    automaticProbeLauncher = launcher,
                    importBundledProfilesOnInitialize = false,
                    scope = backgroundScope,
                )

            bootstrapper.initialize()
            bootstrapper.initialize()
            runCurrent()
            handoverStore.publish(handoverEvent())
            advanceTimeBy(100L)
            runCurrent()

            assertEquals(1, launcher.events.size)
            assertEquals("fingerprint-b", launcher.events.single().currentFingerprintHash)
        }

    @Test
    fun `runtime history startup failure does not abort diagnostics bootstrap`() =
        runTest {
            val stores =
                FakeDiagnosticsHistoryStores().also { history ->
                    history.telemetryState.value =
                        listOf(
                            telemetrySample(createdAt = System.currentTimeMillis()),
                        )
                }
            val runtimeHistoryStartup =
                RecordingRuntimeHistoryStartup(
                    failure = IllegalStateException("boom"),
                )
            val archiveExporter = RecordingArchiveExporter()
            val handoverStore = FakePolicyHandoverEventStore()
            val launcher = BootstrapperRecordingAutomaticProbeLauncher()
            val bootstrapper =
                createBootstrapper(
                    stores = stores,
                    runtimeHistoryStartup = runtimeHistoryStartup,
                    archiveExporter = archiveExporter,
                    policyHandoverEventStore = handoverStore,
                    automaticProbeLauncher = launcher,
                    importBundledProfilesOnInitialize = true,
                    scope = backgroundScope,
                )

            bootstrapper.initialize()
            runCurrent()
            handoverStore.publish(handoverEvent())
            advanceTimeBy(100L)
            runCurrent()

            assertEquals(1, runtimeHistoryStartup.startCalls)
            assertEquals(1, archiveExporter.cleanupCalls)
            assertFalse(stores.profilesState.value.isEmpty())
            assertEquals(1, launcher.events.size)
        }

    @Test
    fun `handover collection resubscribes after the event store fails`() =
        runTest {
            val stores =
                FakeDiagnosticsHistoryStores().also { history ->
                    history.telemetryState.value = listOf(telemetrySample(createdAt = System.currentTimeMillis()))
                }
            val handoverStore = FakePolicyHandoverEventStore()
            val launcher = BootstrapperRecordingAutomaticProbeLauncher()
            val bootstrapper =
                createBootstrapper(
                    stores = stores,
                    runtimeHistoryStartup = RecordingRuntimeHistoryStartup(),
                    archiveExporter = RecordingArchiveExporter(),
                    policyHandoverEventStore = FailingOnceHandoverEventStore(handoverStore),
                    automaticProbeLauncher = launcher,
                    importBundledProfilesOnInitialize = false,
                    scope = backgroundScope,
                )

            bootstrapper.initialize()
            runCurrent()
            advanceTimeBy(HandoverResubscribeWaitMillis)
            runCurrent()
            handoverStore.publish(handoverEvent())
            advanceTimeBy(100L)
            runCurrent()

            assertEquals(1, launcher.events.size)
        }

    @Test
    fun `cancelled runtime history startup leaves bootstrap to the next caller`() =
        runTest {
            val runtimeHistoryStartup =
                RecordingRuntimeHistoryStartup(failure = CancellationException("caller cancelled"))
            val bootstrapper =
                createBootstrapper(
                    stores = FakeDiagnosticsHistoryStores(),
                    runtimeHistoryStartup = runtimeHistoryStartup,
                    archiveExporter = RecordingArchiveExporter(),
                    importBundledProfilesOnInitialize = false,
                    scope = backgroundScope,
                )

            assertTrue(runCatching { bootstrapper.initialize() }.exceptionOrNull() is CancellationException)
            runCatching { bootstrapper.initialize() }

            assertEquals(2, runtimeHistoryStartup.startCalls)
        }

    @Test
    fun `archive cache cleanup failure does not abort diagnostics bootstrap`() =
        runTest {
            val stores =
                FakeDiagnosticsHistoryStores().also { history ->
                    history.telemetryState.value = listOf(telemetrySample(createdAt = System.currentTimeMillis()))
                }
            val archiveExporter = RecordingArchiveExporter(failure = java.io.IOException("stale export"))
            val handoverStore = FakePolicyHandoverEventStore()
            val launcher = BootstrapperRecordingAutomaticProbeLauncher()
            val bootstrapper =
                createBootstrapper(
                    stores = stores,
                    runtimeHistoryStartup = RecordingRuntimeHistoryStartup(),
                    archiveExporter = archiveExporter,
                    policyHandoverEventStore = handoverStore,
                    automaticProbeLauncher = launcher,
                    importBundledProfilesOnInitialize = true,
                    scope = backgroundScope,
                )

            bootstrapper.initialize()
            runCurrent()
            handoverStore.publish(handoverEvent())
            advanceTimeBy(100L)
            runCurrent()

            assertFalse(stores.profilesState.value.isEmpty())
            assertEquals(1, launcher.events.size)
        }

    @Test
    fun `bundled profile import failure does not abort diagnostics bootstrap`() =
        runTest {
            val stores =
                FakeDiagnosticsHistoryStores().also { history ->
                    history.telemetryState.value =
                        listOf(
                            telemetrySample(createdAt = System.currentTimeMillis()),
                        )
                }
            val runtimeHistoryStartup = RecordingRuntimeHistoryStartup()
            val archiveExporter = RecordingArchiveExporter()
            val handoverStore = FakePolicyHandoverEventStore()
            val launcher = BootstrapperRecordingAutomaticProbeLauncher()
            val bootstrapper =
                createBootstrapper(
                    stores = stores,
                    runtimeHistoryStartup = runtimeHistoryStartup,
                    archiveExporter = archiveExporter,
                    policyHandoverEventStore = handoverStore,
                    automaticProbeLauncher = launcher,
                    profileSource = ThrowingBundledDiagnosticsProfileSource(),
                    importBundledProfilesOnInitialize = true,
                    scope = backgroundScope,
                )

            bootstrapper.initialize()
            runCurrent()
            handoverStore.publish(handoverEvent())
            advanceTimeBy(100L)
            runCurrent()

            assertEquals(1, runtimeHistoryStartup.startCalls)
            assertEquals(1, archiveExporter.cleanupCalls)
            assertTrue(stores.profilesState.value.isEmpty())
            assertEquals(1, launcher.events.size)
        }

    @Test
    fun `initialize marks stale running sessions as interrupted`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores()
            stores.upsertScanSession(
                ScanSessionEntity(
                    id = "session-stale",
                    profileId = "default",
                    pathMode = "IN_PATH",
                    serviceMode = "VPN",
                    status = "running",
                    summary = "",
                    reportJson = null,
                    startedAt = 10L,
                    finishedAt = null,
                ),
            )
            val runtimeHistoryStartup = RecordingRuntimeHistoryStartup()
            val archiveExporter = RecordingArchiveExporter()
            val bootstrapper =
                createBootstrapper(
                    stores = stores,
                    runtimeHistoryStartup = runtimeHistoryStartup,
                    archiveExporter = archiveExporter,
                    importBundledProfilesOnInitialize = false,
                    scope = backgroundScope,
                )

            bootstrapper.initialize()

            val live = requireNotNull(stores.getScanSession("session-stale")).copy(id = "live", status = "running")
            stores.upsertScanSession(live)
            bootstrapper.initialize()
            assertEquals(live, stores.getScanSession("live"))
            val recovered = stores.getScanSession("session-stale")
            assertEquals("failed", recovered?.status)
            assertEquals("Diagnostics scan interrupted by process death", recovered?.summary)
        }

    private fun createBootstrapper(
        stores: FakeDiagnosticsHistoryStores,
        runtimeHistoryStartup: RuntimeHistoryStartup,
        archiveExporter: RecordingArchiveExporter,
        policyHandoverEventStore: PolicyHandoverEventStore = FakePolicyHandoverEventStore(),
        automaticProbeLauncher: AutomaticProbeLauncher = NoopAutomaticProbeLauncher,
        profileSource: BundledDiagnosticsProfileSource =
            BootstrapBundledDiagnosticsProfileSource(sampleBundledProfilesJson()),
        importBundledProfilesOnInitialize: Boolean,
        scope: CoroutineScope,
    ): DefaultDiagnosticsBootstrapper =
        DefaultDiagnosticsBootstrapper(
            archiveExporter = archiveExporter,
            profileImporter =
                BundledDiagnosticsProfileImporter(
                    profileSource = profileSource,
                    overrideSource = EmptyBundledDiagnosticsCatalogOverrideSource,
                    profileCatalog = stores,
                    clock = TestDiagnosticsHistoryClock(currentTime = 10L),
                    json = json,
                ),
            runtimeHistoryStartup = runtimeHistoryStartup,
            policyHandoverEventStore = policyHandoverEventStore,
            automaticProbeScheduler =
                AutomaticProbeScheduler(
                    appSettingsRepository =
                        FakeAppSettingsRepository(
                            defaultDiagnosticsAppSettings()
                                .toBuilder()
                                .setNetworkStrategyMemoryEnabled(true)
                                .build(),
                        ),
                    rememberedNetworkPolicyStore =
                        DefaultRememberedNetworkPolicyStore(
                            stores,
                            TestDiagnosticsHistoryClock(),
                        ),
                    diagnosticsArtifactReadStore = stores,
                    policyHandoverEventStore = policyHandoverEventStore,
                    launcherProvider = constantProvider(automaticProbeLauncher),
                    activeProbeSafetyPolicy =
                        ActiveProbeSafetyPolicy(
                            automaticHandoverProbeDelayMs = 100L,
                            automaticHandoverProbeCooldownMs = 0L,
                            automaticStrategyFailureProbeCooldownMs = 0L,
                        ),
                    scope = scope,
                ),
            rawPathSettlementBarrier = RawPathSettlementBarrier(stores, stores.rawPathSettlementStore, json),
            importBundledProfilesOnInitialize = importBundledProfilesOnInitialize,
            scope = scope,
        )

    private fun sampleBundledProfilesJson(): String =
        json.encodeToString(
            BundledDiagnosticsCatalogWire.serializer(),
            BundledDiagnosticsCatalogWire(
                schemaVersion = 1,
                generatedAt = "2026-03-22",
                packs = listOf(BundledDiagnosticsPackWire(id = "default-pack", version = 3)),
                profiles =
                    listOf(
                        BundledDiagnosticProfileWire(
                            id = "default",
                            name = "Default",
                            version = 3,
                            request =
                                ProfileSpecWire(
                                    profileId = "default",
                                    displayName = "Default",
                                    executionPolicy =
                                        ProfileExecutionPolicyWire(
                                            manualOnly = false,
                                            allowBackground = false,
                                            requiresRawPath = false,
                                            probePersistencePolicy =
                                                com.poyka.ripdpi.diagnostics.contract.profile
                                                    .ProbePersistencePolicyWire
                                                    .MANUAL_ONLY,
                                        ),
                                    packRefs = listOf("default-pack@3"),
                                    domainTargets = listOf(DomainTarget(host = "example.org")),
                                ),
                        ),
                    ),
            ),
        )
}

private const val HandoverResubscribeWaitMillis = 1_001L

private class FailingOnceHandoverEventStore(
    private val delegate: FakePolicyHandoverEventStore,
) : PolicyHandoverEventStore by delegate {
    private var failed = false

    override val events: Flow<PolicyHandoverEvent> =
        flow {
            if (!failed) {
                failed = true
                throw IOException("database closed")
            }
            delegate.events.collect { emit(it) }
        }
}

private class BootstrapBundledDiagnosticsProfileSource(
    private val payload: String,
) : BundledDiagnosticsProfileSource {
    override fun readProfilesJson(): String = payload
}

private class ThrowingBundledDiagnosticsProfileSource : BundledDiagnosticsProfileSource {
    override fun readProfilesJson(): String = error("corrupted bundled catalog")
}

private class RecordingRuntimeHistoryStartup(
    private val failure: Throwable? = null,
) : RuntimeHistoryStartup {
    var startCalls: Int = 0
        private set

    override fun start() {
        startCalls += 1
        failure?.let { throw it }
    }
}

private class RecordingArchiveExporter(
    private val failure: Throwable? = null,
) : DiagnosticsArchiveExporter {
    var cleanupCalls: Int = 0
        private set

    override suspend fun cleanupCache() {
        cleanupCalls += 1
        failure?.let { throw it }
    }

    override suspend fun createArchive(request: DiagnosticsArchiveRequest): DiagnosticsArchive {
        error("unused")
    }
}

private object NoopAutomaticProbeLauncher : AutomaticProbeLauncher {
    override fun hasActiveScan(): Boolean = false

    override suspend fun launchAutomaticProbe(
        settings: com.poyka.ripdpi.proto.AppSettings,
        event: com.poyka.ripdpi.data.runtime.evidence.PolicyHandoverEvent,
    ): AutomaticProbeLaunchOutcome = AutomaticProbeLaunchOutcome.RETRY
}

private fun constantProvider(launcher: AutomaticProbeLauncher): Provider<AutomaticProbeLauncher> =
    object : Provider<AutomaticProbeLauncher> {
        override fun get(): AutomaticProbeLauncher = launcher
    }

private class BootstrapperRecordingAutomaticProbeLauncher : AutomaticProbeLauncher {
    val events = mutableListOf<PolicyHandoverEvent>()

    override fun hasActiveScan(): Boolean = false

    override suspend fun launchAutomaticProbe(
        settings: com.poyka.ripdpi.proto.AppSettings,
        event: PolicyHandoverEvent,
    ): AutomaticProbeLaunchOutcome {
        events += event
        return AutomaticProbeLaunchOutcome.SETTLED
    }
}

private fun handoverEvent() =
    PolicyHandoverEvent(
        deliveryId = "delivery-bootstrapper",
        mode = Mode.VPN,
        previousFingerprintHash = "fingerprint-a",
        currentFingerprintHash = "fingerprint-b",
        classification = "transport_switch",
        currentNetworkValidated = true,
        currentCaptivePortalDetected = false,
        usedRememberedPolicy = false,
        occurredAt = 100L,
    )

private fun telemetrySample(createdAt: Long) =
    TelemetrySampleEntity(
        id = "telemetry-1",
        sessionId = null,
        connectionSessionId = "conn-1",
        activeMode = Mode.VPN.name,
        connectionState = "Running",
        networkType = "wifi",
        publicIp = null,
        failureClass = "dns_tampering",
        telemetryNetworkFingerprintHash = "fingerprint-b",
        lastFailureClass = null,
        txPackets = 0L,
        txBytes = 0L,
        rxPackets = 0L,
        rxBytes = 0L,
        createdAt = createdAt,
    )
