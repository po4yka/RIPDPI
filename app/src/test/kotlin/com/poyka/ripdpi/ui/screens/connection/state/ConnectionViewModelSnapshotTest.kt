package com.poyka.ripdpi.ui.screens.connection.state

import androidx.lifecycle.SavedStateHandle
import com.poyka.ripdpi.activities.FakeAppSettingsRepository
import com.poyka.ripdpi.activities.FakeLatestDirectModeOutcomeStore
import com.poyka.ripdpi.activities.FakeRunningServiceReconnect
import com.poyka.ripdpi.activities.FakeServiceController
import com.poyka.ripdpi.activities.FakeServiceStateStore
import com.poyka.ripdpi.activities.ResourceStringResolver
import com.poyka.ripdpi.data.RelayPresetCatalog
import com.poyka.ripdpi.data.RelayProfileRecord
import com.poyka.ripdpi.data.RelayProfileStore
import com.poyka.ripdpi.data.ServiceTelemetrySnapshot
import com.poyka.ripdpi.data.network.NativeNetworkSnapshot
import com.poyka.ripdpi.data.network.NativeNetworkSnapshotProvider
import com.poyka.ripdpi.diagnostics.DiagnosticsHistorySource
import com.poyka.ripdpi.platform.SystemAppClock
import com.poyka.ripdpi.service.runtime.activation.NaiveProxyCheckOutcome
import com.poyka.ripdpi.testsupport.MainDispatcherRule
import com.poyka.ripdpi.ui.feature.connection.xray.NoExternalProviders
import com.poyka.ripdpi.ui.feature.connection.xray.TestApplicationScope
import com.poyka.ripdpi.ui.screens.connection.FakeDiagnosticsHistorySource
import com.poyka.ripdpi.ui.screens.connection.strategyLanesSource
import com.poyka.ripdpi.ui.screens.connection.strategyTestSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ConnectionViewModelSnapshotTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `telemetry and draft emissions do not repeat storage or platform snapshots`() =
        runTest {
            val serviceStateStore = FakeServiceStateStore()
            val networkSnapshotProvider = CountingNativeNetworkSnapshotProvider()
            val relayProfileStore = CountingRelayProfileStore()
            val viewModel =
                createViewModel(
                    serviceStateStore = serviceStateStore,
                    networkSnapshotProvider = networkSnapshotProvider,
                    relayProfileStore = relayProfileStore,
                )
            val collector = launch { viewModel.uiState.collect {} }
            runCurrent()

            assertEquals(1, networkSnapshotProvider.captureCalls)
            assertEquals(1, relayProfileStore.listCalls)

            serviceStateStore.updateTelemetry(ServiceTelemetrySnapshot(updatedAt = 1L))
            runCurrent()
            serviceStateStore.updateTelemetry(ServiceTelemetrySnapshot(updatedAt = 2L))
            runCurrent()
            viewModel.updateDraft { copy(proxyPort = "1081") }
            runCurrent()

            assertEquals(1, networkSnapshotProvider.captureCalls)
            assertEquals(1, relayProfileStore.listCalls)

            serviceStateStore.updateTelemetry(
                ServiceTelemetrySnapshot(
                    networkHandoverState = "observed",
                    updatedAt = 3L,
                ),
            )
            runCurrent()

            assertEquals(2, networkSnapshotProvider.captureCalls)
            assertEquals(1, relayProfileStore.listCalls)
            collector.cancel()
        }

    @Test
    fun `the last strategy test reaches the screen state`() =
        runTest {
            val history = FakeDiagnosticsHistorySource(strategyTestSession(finishedAt = 9L))
            val viewModel = createViewModel(history)
            val collector = launch { viewModel.uiState.collect {} }
            runCurrent()

            val lanes = viewModel.uiState.value.strategyLanes

            assertEquals(9L, lanes?.finishedAt)
            collector.cancel()
        }

    @Test
    fun `a failing history read leaves the screen usable and without lanes`() =
        runTest {
            val failing = FakeDiagnosticsHistorySource(latestStrategyTestFlow = flow { error("corrupt report") })
            val viewModel = createViewModel(failing)
            val collector = launch { viewModel.uiState.collect {} }
            runCurrent()

            assertFalse(viewModel.uiState.value.isLoading)
            assertNull(viewModel.uiState.value.strategyLanes)
            collector.cancel()
        }

    private fun createViewModel(diagnosticsHistory: DiagnosticsHistorySource): ConnectionViewModel =
        createViewModel(
            serviceStateStore = FakeServiceStateStore(),
            networkSnapshotProvider = CountingNativeNetworkSnapshotProvider(),
            relayProfileStore = CountingRelayProfileStore(),
            diagnosticsHistory = diagnosticsHistory,
        )

    private fun createViewModel(
        serviceStateStore: FakeServiceStateStore,
        networkSnapshotProvider: NativeNetworkSnapshotProvider,
        relayProfileStore: RelayProfileStore,
        diagnosticsHistory: DiagnosticsHistorySource = FakeDiagnosticsHistorySource(),
    ): ConnectionViewModel {
        val appSettingsRepository = FakeAppSettingsRepository()
        return ConnectionViewModel(
            savedStateHandle = SavedStateHandle(),
            strategyLanesSource = strategyLanesSource(diagnosticsHistory),
            pathMemory = ConnectionPathMemory(),
            dependencies =
                ConnectionViewModelDependencies(
                    reconnectCoordinator = FakeRunningServiceReconnect(),
                    appSettingsRepository = appSettingsRepository,
                    relayArtifacts =
                        ConnectionRelayArtifactRepository(
                            appSettingsRepository = appSettingsRepository,
                            relayProfileStore = relayProfileStore,
                            relayCredentialStore = InMemoryRelayCredentialStore(),
                            profileMutations =
                                com.poyka.ripdpi.proxyimport.activation.TestDirectRelayProfileMutationCoordinator(
                                    relayProfileStore,
                                    InMemoryRelayCredentialStore(),
                                    appSettingsRepository,
                                ),
                            clock = SystemAppClock,
                        ),
                    relayPresetCatalog = RelayPresetCatalog(RuntimeEnvironment.getApplication()),
                    networkSnapshotProvider = networkSnapshotProvider,
                    serviceStateStore = serviceStateStore,
                    serviceController = FakeServiceController(),
                    latestDirectModeOutcomeStore = FakeLatestDirectModeOutcomeStore(),
                    capabilityObserver =
                        ConnectionCapabilityObserver(
                            networkFingerprintProvider = FakeNetworkFingerprintProvider(),
                            serverCapabilityStore = NoOpServerCapabilityStore(),
                            dispatchers = testDispatchers(),
                        ),
                    dispatchers = testDispatchers(),
                    editorDraftStore = InMemoryConfigEditorDraftStore(),
                    xrayNativeProviderSelection = RecordingXrayNativeProviderSelection(appSettingsRepository),
                    externalProviders = NoExternalProviders,
                    applicationScope = TestApplicationScope,
                ),
            importDependencies =
                ConnectionImportDependencies(
                    masqueClientCredentialImporter = NoOpMasqueClientCredentialImporter,
                    masquePrivacyPassAvailability = NoOpMasquePrivacyPassAvailability,
                    naiveProxyProfileCheck = { _, _ -> NaiveProxyCheckOutcome.Failed },
                ),
            stringResolver = ResourceStringResolver(),
            clock = SystemAppClock,
        )
    }
}

private class CountingNativeNetworkSnapshotProvider : NativeNetworkSnapshotProvider {
    var captureCalls = 0
        private set

    override fun capture(): NativeNetworkSnapshot {
        captureCalls += 1
        return NativeNetworkSnapshot()
    }
}

private class CountingRelayProfileStore : RelayProfileStore {
    var listCalls = 0
        private set

    override suspend fun load(profileId: String): RelayProfileRecord? = null

    override suspend fun list(): List<RelayProfileRecord> {
        listCalls += 1
        return emptyList()
    }

    override suspend fun save(profile: RelayProfileRecord) = Unit

    override suspend fun clear(profileId: String) = Unit
}
