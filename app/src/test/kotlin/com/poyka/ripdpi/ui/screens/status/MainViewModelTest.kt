package com.poyka.ripdpi.ui.screens.status

import android.os.SystemClock
import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.poyka.ripdpi.R
import com.poyka.ripdpi.activities.FakeAndroidHardKillSwitchStateStore
import com.poyka.ripdpi.activities.FakeAppSettingsRepository
import com.poyka.ripdpi.activities.FakeAppliedRuntimeConfigurationSource
import com.poyka.ripdpi.activities.FakeLatestDirectModeOutcomeStore
import com.poyka.ripdpi.activities.FakeNetworkPathValidationSource
import com.poyka.ripdpi.activities.FakePermissionPlatformBridge
import com.poyka.ripdpi.activities.FakePermissionStatusProvider
import com.poyka.ripdpi.activities.FakeRunningServiceReconnect
import com.poyka.ripdpi.activities.FakeServiceController
import com.poyka.ripdpi.activities.FakeServiceStateStore
import com.poyka.ripdpi.activities.FakeStringResolver
import com.poyka.ripdpi.activities.FakeTrafficStatsReader
import com.poyka.ripdpi.activities.ResourceStringResolver
import com.poyka.ripdpi.activities.StubDiagnosticsHomeCompositeRunService
import com.poyka.ripdpi.activities.StubDiagnosticsHomeWorkflowService
import com.poyka.ripdpi.activities.StubDiagnosticsScanController
import com.poyka.ripdpi.activities.TestEmptyProxyGroupRepository
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.NetworkHandoverStates
import com.poyka.ripdpi.data.RelayKindNaiveProxy
import com.poyka.ripdpi.data.RelayKindVless
import com.poyka.ripdpi.data.RelayKindVlessReality
import com.poyka.ripdpi.data.ServiceTelemetrySnapshot
import com.poyka.ripdpi.data.network.DirectModeReasonCode
import com.poyka.ripdpi.data.network.DirectModeVerdictResult
import com.poyka.ripdpi.data.network.LocalNetworkPermission
import com.poyka.ripdpi.data.runtime.evidence.InMemoryStrategyPackStateStore
import com.poyka.ripdpi.data.runtime.state.AppliedRuntimeConfiguration
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationApplication
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationApplyReason
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationDns
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationSelection
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationStrategy
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.FailureClass
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.RuntimeFieldTelemetry
import com.poyka.ripdpi.data.status.Sender
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.evidence.runtime.crash.CrashReportReader
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveReason
import com.poyka.ripdpi.diagnostics.export.prepared.DiagnosticsExportPreparation
import com.poyka.ripdpi.diagnostics.model.DirectModeVerdict
import com.poyka.ripdpi.diagnostics.model.NetworkPathValidationEvidence
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsAppliedSetting
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeOutcome
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeStageStatus
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeStageSummary
import com.poyka.ripdpi.diagnostics.model.strategy.deriveBypassStrategySignature
import com.poyka.ripdpi.diagnostics.model.strategy.stableId
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachId
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachKind
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachSummary
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachVerificationState
import com.poyka.ripdpi.diagnostics.strategy.BypassRuntimeHealthSummary
import com.poyka.ripdpi.platform.SystemAppClock
import com.poyka.ripdpi.platform.permissions.PermissionCoordinator
import com.poyka.ripdpi.platform.permissions.PermissionKind
import com.poyka.ripdpi.platform.permissions.PermissionRecovery
import com.poyka.ripdpi.platform.permissions.PermissionResult
import com.poyka.ripdpi.platform.permissions.PermissionSnapshot
import com.poyka.ripdpi.platform.permissions.PermissionStatus
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.service.platform.network.NetworkCondition
import com.poyka.ripdpi.service.vpn.killswitch.AndroidHardKillSwitchSnapshot
import com.poyka.ripdpi.service.vpn.killswitch.AndroidHardKillSwitchStatus
import com.poyka.ripdpi.startup.AppStartupReadiness
import com.poyka.ripdpi.startup.AppStartupReadinessState
import com.poyka.ripdpi.startup.ReadyAppStartupReadiness
import com.poyka.ripdpi.testsupport.MainDispatcherRule
import com.poyka.ripdpi.ui.feature.connection.xray.ActiveExit
import com.poyka.ripdpi.ui.feature.connection.xray.NoExternalProviders
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsRemediationActionKindUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.summary
import com.poyka.ripdpi.ui.feature.home.ConnectionRuntimeState
import com.poyka.ripdpi.ui.feature.home.ConnectionState
import com.poyka.ripdpi.ui.feature.home.MainEffect
import com.poyka.ripdpi.ui.feature.home.StatusApproachSummaryUiState
import com.poyka.ripdpi.ui.feature.home.StatusConnectedServer
import com.poyka.ripdpi.ui.feature.home.StatusConnectionActuatorStage
import com.poyka.ripdpi.ui.feature.home.StatusConnectionActuatorStageState
import com.poyka.ripdpi.ui.feature.home.StatusConnectionActuatorStatus
import com.poyka.ripdpi.ui.feature.home.VpnDataPlaneStatus
import com.poyka.ripdpi.ui.feature.home.buildHardKillSwitchUiState
import com.poyka.ripdpi.ui.feature.home.calculateTransferredBytes
import com.poyka.ripdpi.ui.feature.home.connectedServerOf
import com.poyka.ripdpi.ui.feature.home.resolveStartupDestination
import com.poyka.ripdpi.ui.feature.home.runningRelayServerName
import com.poyka.ripdpi.ui.feature.home.shouldPollConnectionMetrics
import com.poyka.ripdpi.ui.feature.home.vpnForwardingWarning
import com.poyka.ripdpi.ui.feature.home.vpnValidationWarning
import com.poyka.ripdpi.ui.feature.settings.StrategyConfigApplyResult
import com.poyka.ripdpi.ui.feature.settings.hosts.HostPackCatalogUiStateStore
import com.poyka.ripdpi.ui.navigation.Route
import com.poyka.ripdpi.ui.screens.diagnostics.state.SilentNetworkHandoverMonitor
import com.poyka.ripdpi.ui.screens.status.diagnostics.StatusDiagnosticsServices
import com.poyka.ripdpi.ui.screens.status.diagnostics.assertArabic
import com.poyka.ripdpi.ui.screens.status.diagnostics.homeOutcome
import com.poyka.ripdpi.ui.screens.status.lifecycle.MainAppLockLifecycleCoordinator
import com.poyka.ripdpi.ui.screens.status.lifecycle.MainCrashReportCoordinator
import com.poyka.ripdpi.ui.screens.status.lifecycle.MainSettingsDismissCoordinator
import com.poyka.ripdpi.ui.screens.status.lifecycle.MainStartupSideEffectsCoordinator
import com.poyka.ripdpi.ui.screens.status.lifecycle.RecentWarningTracker
import com.poyka.ripdpi.ui.screens.status.permissions.buildPermissionSummary
import com.poyka.ripdpi.ui.screens.status.state.MainPrimaryConnectionAction
import com.poyka.ripdpi.ui.screens.status.state.buildConnectionActuatorUiState
import com.poyka.ripdpi.ui.screens.status.state.resolveEffectiveConnectionState
import com.poyka.ripdpi.ui.screens.status.state.resolvePrimaryConnectionAction
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@Suppress("LargeClass")
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class MainViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `shell permissions stay distinct while runtime presentation stays current`() =
        runTest {
            val store = FakeServiceStateStore()
            val repository = onboardedVpnSettingsRepository()
            val viewModel =
                createViewModel(appSettingsRepository = repository, serviceStateStore = store, initialize = false)
            viewModel.startupState.first { it.isReady }
            viewModel.initialize()
            val permissions = mutableListOf<com.poyka.ripdpi.platform.permissions.PermissionSummaryUiState>()
            val collector = backgroundScope.launch { viewModel.permissionSummary.collect { permissions += it } }
            runCurrent()
            val before = permissions.size

            repeat(100) { index ->
                store.updateTelemetry(
                    ServiceTelemetrySnapshot(
                        xrayProviderSnapshot =
                            com.poyka.ripdpi.data.profile.xray.XrayProviderSnapshot(
                                capturedAt = index.toLong() + 1,
                                lastPingRttMs = index.toLong() + 1,
                            ),
                    ),
                )
                runCurrent()
            }

            assertEquals(before, permissions.size)
            assertEquals(
                100L,
                viewModel.uiState.value.xrayProviderSnapshot
                    ?.lastPingRttMs,
            )
            repository.update { setRipdpiMode("proxy") }
            runCurrent()
            assertEquals(Mode.Proxy, viewModel.uiState.value.configuredMode)
            collector.cancel()
        }

    @Test
    fun `shell permissions refresh recovery and locale without telemetry`() =
        runTest {
            RuntimeEnvironment.setQualifiers("en")
            val resolver = ResourceStringResolver()
            val provider =
                grantedPermissionStatusProvider().apply {
                    snapshot = snapshot.copy(notifications = PermissionStatus.RequiresSettings)
                }
            val viewModel =
                createViewModel(
                    permissionStatusProvider = provider,
                    presentationDependencies = TestPresentationDependencies(stringResolver = resolver),
                    initialize = false,
                )
            viewModel.startupState.first { it.isReady }
            viewModel.initialize()
            val permissions = mutableListOf<com.poyka.ripdpi.platform.permissions.PermissionSummaryUiState>()
            val collector = backgroundScope.launch { viewModel.permissionSummary.collect { permissions += it } }
            runCurrent()
            viewModel.onRepairPermissionRequested(PermissionKind.Notifications)
            runCurrent()
            val before = requireNotNull(permissions.last().issue)
            val snapshotCalls = provider.currentSnapshotCalls

            RuntimeEnvironment.setQualifiers("ru")
            viewModel.onLocaleChanged("ru")
            runCurrent()

            val after = requireNotNull(permissions.last().issue)
            assertEquals(resolver.getString(R.string.permissions_notifications_title), after.title)
            assertEquals(before.kind, after.kind)
            assertEquals(before.recovery, after.recovery)
            assertEquals(snapshotCalls, provider.currentSnapshotCalls)
            collector.cancel()
        }

    @Test
    fun `calculateTransferredBytes clamps negative deltas`() {
        assertEquals(0L, calculateTransferredBytes(totalBytes = 128L, baselineBytes = 256L))
    }

    @Test
    fun `calculateTransferredBytes returns positive deltas`() {
        assertEquals(512L, calculateTransferredBytes(totalBytes = 1_024L, baselineBytes = 512L))
    }

    @Test
    fun `connection metrics polling only runs while connected`() {
        assertFalse(shouldPollConnectionMetrics(ConnectionState.Disconnected))
        assertFalse(shouldPollConnectionMetrics(ConnectionState.Connecting))
        assertTrue(shouldPollConnectionMetrics(ConnectionState.Connected))
        assertFalse(shouldPollConnectionMetrics(ConnectionState.Error))
    }

    @Test
    fun `home network condition follows live path validation`() =
        runTest {
            val pathValidationSource = FakeNetworkPathValidationSource()
            val viewModel = createViewModel(networkPathValidationSource = pathValidationSource)
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            runCurrent()

            pathValidationSource.emit(
                NetworkPathValidationEvidence(
                    captureStatus = "captured",
                    underlayPresent = false,
                ),
            )
            runCurrent()
            assertEquals(NetworkCondition.NoConnectivity, viewModel.uiState.value.networkCondition)

            pathValidationSource.emit(
                NetworkPathValidationEvidence(
                    captureStatus = "captured",
                    underlayPresent = true,
                    underlayInternet = true,
                    underlayValidated = true,
                    underlayCaptivePortal = false,
                ),
            )
            runCurrent()
            assertEquals(NetworkCondition.Normal, viewModel.uiState.value.networkCondition)

            pathValidationSource.emit(NetworkPathValidationEvidence(captureStatus = "permission_unavailable"))
            runCurrent()
            assertEquals(NetworkCondition.Normal, viewModel.uiState.value.networkCondition)

            collector.cancel()
        }

    @Test
    fun `reconnect review identity changes on hidden settings but stays stable on telemetry`() =
        runTest {
            val settings = onboardedVpnSettingsRepository()
            val service = FakeServiceStateStore()
            val viewModel =
                createViewModel(appSettingsRepository = settings, serviceStateStore = service, initialize = false)
            viewModel.startupState.first { it.isReady }
            viewModel.initialize()
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            runCurrent()
            val original = viewModel.uiState.value.appliedConfiguration.reconnectSettingsIdentity

            service.updateTelemetry(ServiceTelemetrySnapshot(updatedAt = 42L))
            runCurrent()
            assertTrue(
                "Unrelated telemetry must not invalidate a reconnect review",
                original === viewModel.uiState.value.appliedConfiguration.reconnectSettingsIdentity,
            )

            settings.update { cmdArgs = "unshown-settings-value" }
            runCurrent()
            val changed = viewModel.uiState.value.appliedConfiguration.reconnectSettingsIdentity
            assertFalse("An undisplayed proto edit must invalidate the old review", original === changed)

            settings.replace(settings.snapshot().toBuilder().build())
            runCurrent()
            assertTrue(changed === viewModel.uiState.value.appliedConfiguration.reconnectSettingsIdentity)
            assertEquals("ReconnectSettingsIdentity", changed.toString())
            collector.cancel()
        }

    @Test
    fun `startup destination prefers onboarding until it is completed`() {
        val settings = AppSettings.newBuilder().build()

        assertEquals(Route.Onboarding, resolveStartupDestination(settings))
    }

    @Test
    fun `effective connection state reconciles service and runtime state`() {
        assertEquals(
            ConnectionState.Connecting,
            resolveEffectiveConnectionState(
                appStatus = AppStatus.Running,
                runtimeConnectionState = ConnectionState.Disconnected,
            ),
        )
        assertEquals(
            ConnectionState.Disconnected,
            resolveEffectiveConnectionState(
                appStatus = AppStatus.Halted,
                runtimeConnectionState = ConnectionState.Connected,
            ),
        )
        assertEquals(
            ConnectionState.Error,
            resolveEffectiveConnectionState(
                appStatus = AppStatus.Halted,
                runtimeConnectionState = ConnectionState.Error,
            ),
        )
    }

    @Test
    fun `primary connection action resolves from ui state`() {
        assertEquals(
            MainPrimaryConnectionAction.STOP,
            resolvePrimaryConnectionAction(
                connectionState = ConnectionState.Connecting,
                appStatus = AppStatus.Running,
            ),
        )
        assertEquals(
            MainPrimaryConnectionAction.STOP,
            resolvePrimaryConnectionAction(
                connectionState = ConnectionState.Connected,
                appStatus = AppStatus.Running,
            ),
        )
        assertEquals(
            MainPrimaryConnectionAction.START_CONFIGURED_MODE,
            resolvePrimaryConnectionAction(
                connectionState = ConnectionState.Disconnected,
                appStatus = AppStatus.Halted,
            ),
        )
    }

    @Test
    fun `connection actuator maps disconnected state to open pending pipeline`() {
        val state =
            buildConnectionActuatorUiState(
                settings = AppSettings.newBuilder().build(),
                activeMode = Mode.VPN,
                configuredMode = Mode.VPN,
                connectionState = ConnectionState.Disconnected,
                runtime = ConnectionRuntimeState(),
                telemetry = ServiceTelemetrySnapshot(),
                approachSummary = null,
                stringResolver = FakeStringResolver(),
            )

        assertEquals(StatusConnectionActuatorStatus.Open, state.status)
        assertTrue(state.stages.all { it.state == StatusConnectionActuatorStageState.Pending })
    }

    @Test
    fun `connection actuator names the selected relay server after its start fails`() {
        val state =
            buildConnectionActuatorUiState(
                settings =
                    AppSettings
                        .newBuilder()
                        .setRelayEnabled(true)
                        .setRelayKind(RelayKindVless)
                        .setRelayProfileId("home")
                        .build(),
                activeMode = Mode.VPN,
                configuredMode = Mode.VPN,
                connectionState = ConnectionState.Error,
                runtime = ConnectionRuntimeState(connectionState = ConnectionState.Error),
                telemetry = ServiceTelemetrySnapshot(),
                approachSummary = StatusApproachSummaryUiState("Packet split", "", "", ""),
                stringResolver = FakeStringResolver(),
            )

        assertEquals(StatusConnectionActuatorStatus.Fault, state.status)
        assertEquals("\u2068home\u2069 · VLESS TLS", state.trailingLabel)
        assertEquals("", state.strategyLabel)
    }

    @Test
    fun `connection actuator names the active exit instead of the direct path`() {
        val state =
            buildConnectionActuatorUiState(
                settings = AppSettings.newBuilder().build(),
                activeMode = Mode.VPN,
                configuredMode = Mode.VPN,
                connectionState = ConnectionState.Connected,
                runtime = ConnectionRuntimeState(connectionState = ConnectionState.Connected),
                telemetry = ServiceTelemetrySnapshot(),
                approachSummary = StatusApproachSummaryUiState("Packet split", "", "", ""),
                activeExit = ActiveExit("Home", "Hysteria2"),
                stringResolver = FakeStringResolver(),
            )

        assertEquals("\u2068Home\u2069 · Hysteria2", state.trailingLabel)
        assertEquals("", state.strategyLabel)
    }

    @Test
    fun `status names the connected server with the round trip its egress reports`() {
        val telemetry =
            ServiceTelemetrySnapshot(
                awgTelemetry = NativeRuntimeSnapshot(source = "awg", upstreamRttMs = 37),
            )
        assertEquals(
            StatusConnectedServer("Home", 37),
            connectedServerOf("Home", ConnectionState.Connected, telemetry),
        )
        assertEquals(
            StatusConnectedServer("Home", null),
            connectedServerOf("Home", ConnectionState.Connected, ServiceTelemetrySnapshot()),
        )
        assertNull(connectedServerOf("Home", ConnectionState.Connecting, telemetry))
        assertNull(connectedServerOf(null, ConnectionState.Connected, telemetry))
    }

    @Test
    fun `status names a running native relay as the server list does`() {
        val names = mapOf("imported-1" to "Own VLESS")

        assertEquals("Own VLESS", runningRelayServerName(runningNative("vless_reality", "imported-1"), names))
        assertEquals("manual", runningRelayServerName(runningNative("hysteria2", "manual"), names))
        assertNull(runningRelayServerName(runningNative("warp", "default"), names))
        assertNull(runningRelayServerName(mapOf(Mode.VPN to RuntimeConfigurationApplication.Unknown), names))
    }

    private fun runningNative(
        relayKind: String,
        profileId: String,
    ): Map<Mode, RuntimeConfigurationApplication> {
        val selection = RuntimeConfigurationSelection("native", relayKind = relayKind, profileId = profileId)
        return mapOf(
            Mode.VPN to
                RuntimeConfigurationApplication.Applied(
                    AppliedRuntimeConfiguration(
                        runtimeId = "runtime",
                        revision = 1,
                        appliedAt = 1,
                        mode = Mode.VPN,
                        requestedSelection = selection,
                        effectiveSelection = selection,
                        dns = RuntimeConfigurationDns("plain", "system"),
                        strategy = RuntimeConfigurationStrategy(false),
                        reason = RuntimeConfigurationApplyReason.InitialStart,
                    ),
                ),
        )
    }

    @Test
    fun `elapsed connecting time does not complete connection stages`() {
        val states =
            listOf(0L, 2_500L, 60_000L).map { elapsed ->
                buildConnectionActuatorUiState(
                    settings = AppSettings.newBuilder().build(),
                    activeMode = Mode.VPN,
                    configuredMode = Mode.VPN,
                    connectionState = ConnectionState.Connecting,
                    runtime =
                        ConnectionRuntimeState(
                            connectionState = ConnectionState.Connecting,
                            connectingStartedAtMs = SystemClock.elapsedRealtime() - elapsed,
                        ),
                    telemetry = ServiceTelemetrySnapshot(),
                    approachSummary = null,
                    stringResolver = FakeStringResolver(),
                )
            }
        states.forEach { state ->
            assertEquals(StatusConnectionActuatorStatus.Engaging, state.status)
            assertTrue(state.stages.all { it.state == StatusConnectionActuatorStageState.Pending })
        }
        states.drop(1).forEach { state -> assertEquals(states.first().stages, state.stages) }
    }

    @Test
    fun `fault action stops a running service instead of offering retry`() {
        val state =
            buildConnectionActuatorUiState(
                settings = AppSettings.newBuilder().build(),
                activeMode = Mode.VPN,
                configuredMode = Mode.VPN,
                connectionState = ConnectionState.Error,
                appStatus = AppStatus.Running,
                runtime = ConnectionRuntimeState(connectionState = ConnectionState.Error),
                telemetry = ServiceTelemetrySnapshot(),
                approachSummary = null,
                stringResolver = FakeStringResolver(),
            )
        assertFalse(state.isActivationAvailable)
        assertTrue(state.isDeactivationAvailable)
        assertEquals(
            FakeStringResolver().getString(R.string.status_connection_actuator_action_deactivate),
            state.actionLabel,
        )
    }

    @Test
    fun `connection actuator maps connected state to locked complete pipeline`() {
        val state =
            buildConnectionActuatorUiState(
                settings = AppSettings.newBuilder().build(),
                activeMode = Mode.VPN,
                configuredMode = Mode.Proxy,
                connectionState = ConnectionState.Connected,
                runtime = ConnectionRuntimeState(connectionState = ConnectionState.Connected),
                telemetry = ServiceTelemetrySnapshot(),
                approachSummary = null,
                stringResolver = FakeStringResolver(),
            )

        assertEquals(StatusConnectionActuatorStatus.Locked, state.status)
        assertTrue(state.stages.all { it.state == StatusConnectionActuatorStageState.Complete })
    }

    @Test
    fun `vpn validation-only warning is rendered on network stage`() {
        val state =
            buildConnectionActuatorUiState(
                settings = AppSettings.newBuilder().build(),
                activeMode = Mode.VPN,
                configuredMode = Mode.VPN,
                connectionState = ConnectionState.Connected,
                vpnDataPlaneStatus = VpnDataPlaneStatus.Working,
                vpnValidationWarning = true,
                runtime = ConnectionRuntimeState(connectionState = ConnectionState.Connected),
                telemetry = ServiceTelemetrySnapshot(),
                approachSummary = null,
                stringResolver = FakeStringResolver(),
            )

        assertEquals(StatusConnectionActuatorStatus.Degraded, state.status)
        assertEquals(
            StatusConnectionActuatorStageState.Warning,
            state.stages.single { it.stage == StatusConnectionActuatorStage.Network }.state,
        )
        assertEquals(
            StatusConnectionActuatorStageState.Complete,
            state.stages.single { it.stage == StatusConnectionActuatorStage.Route }.state,
        )
    }

    @Test
    fun `a stage warning names the problem and explains what it means`() {
        val state =
            buildConnectionActuatorUiState(
                settings = AppSettings.newBuilder().build(),
                activeMode = Mode.VPN,
                configuredMode = Mode.VPN,
                connectionState = ConnectionState.Connected,
                vpnDataPlaneStatus = VpnDataPlaneStatus.Working,
                vpnForwardingWarning = true,
                runtime = ConnectionRuntimeState(connectionState = ConnectionState.Connected),
                telemetry = ServiceTelemetrySnapshot(),
                approachSummary = null,
                stringResolver = ResourceStringResolver(),
            )

        assertEquals("Connected · Tunnel issue", state.statusDescription)
        assertEquals(
            "The tunnel reported errors. Traffic may not get through.",
            state.issueDetail,
        )
    }

    @Test
    fun `session-long telemetry warns only while it is recent`() {
        fun status(recentStages: Set<StatusConnectionActuatorStage>) =
            buildConnectionActuatorUiState(
                settings = AppSettings.newBuilder().build(),
                activeMode = Mode.VPN,
                configuredMode = Mode.VPN,
                connectionState = ConnectionState.Connected,
                recentWarningStages = recentStages,
                runtime = ConnectionRuntimeState(connectionState = ConnectionState.Connected),
                telemetry =
                    ServiceTelemetrySnapshot(
                        tunnelTelemetry = NativeRuntimeSnapshot.idle(source = "tunnel").copy(dnsFailuresTotal = 1L),
                        proxyTelemetry =
                            NativeRuntimeSnapshot.idle(source = "proxy").copy(
                                routeChanges = 1L,
                            ),
                    ),
                approachSummary = null,
                stringResolver = ResourceStringResolver(),
            ).status

        assertEquals(StatusConnectionActuatorStatus.Locked, status(emptySet()))
        StatusConnectionActuatorStage.entries.forEach { stage ->
            assertEquals(StatusConnectionActuatorStatus.Degraded, status(setOf(stage)))
        }
    }

    @Test
    fun `a handover warns while it runs and not after it completes`() {
        fun status(handoverState: String) =
            buildConnectionActuatorUiState(
                settings = AppSettings.newBuilder().build(),
                activeMode = Mode.VPN,
                configuredMode = Mode.VPN,
                connectionState = ConnectionState.Connected,
                runtime = ConnectionRuntimeState(connectionState = ConnectionState.Connected),
                telemetry = ServiceTelemetrySnapshot(networkHandoverState = handoverState),
                approachSummary = null,
                stringResolver = ResourceStringResolver(),
            ).status

        assertEquals(StatusConnectionActuatorStatus.Degraded, status(NetworkHandoverStates.Restarting))
        assertEquals(StatusConnectionActuatorStatus.Locked, status(NetworkHandoverStates.RuntimeReady))
        assertEquals(StatusConnectionActuatorStatus.Locked, status(NetworkHandoverStates.Revalidated))
    }

    @Test
    fun `only a lost foreign exit claims the relay is unavailable`() {
        fun detail(telemetry: ServiceTelemetrySnapshot) =
            buildConnectionActuatorUiState(
                settings =
                    AppSettings
                        .newBuilder()
                        .setRelayEnabled(true)
                        .setRelayKind(RelayKindVlessReality)
                        .build(),
                activeMode = Mode.VPN,
                configuredMode = Mode.VPN,
                connectionState = ConnectionState.Connected,
                recentWarningStages = setOf(StatusConnectionActuatorStage.Route),
                runtime = ConnectionRuntimeState(connectionState = ConnectionState.Connected),
                telemetry = telemetry,
                approachSummary = null,
                stringResolver = ResourceStringResolver(),
            ).issueDetail

        assertEquals(
            "The relay is unavailable. The connection is stopping.",
            detail(ServiceTelemetrySnapshot(relayFailed = true)),
        )
        assertEquals(
            "Some connections failed or moved to another route. Some sites may not open or may be slower.",
            detail(
                ServiceTelemetrySnapshot(
                    proxyTelemetry = NativeRuntimeSnapshot.idle(source = "proxy").copy(routeChanges = 1L),
                ),
            ),
        )
    }

    @Test
    fun `vpn forwarding-only warning is rendered on tunnel stage`() {
        val state =
            buildConnectionActuatorUiState(
                settings = AppSettings.newBuilder().build(),
                activeMode = Mode.VPN,
                configuredMode = Mode.VPN,
                connectionState = ConnectionState.Connected,
                vpnDataPlaneStatus = VpnDataPlaneStatus.Working,
                vpnForwardingWarning = true,
                runtime = ConnectionRuntimeState(connectionState = ConnectionState.Connected),
                telemetry = ServiceTelemetrySnapshot(),
                approachSummary = null,
                stringResolver = FakeStringResolver(),
            )

        assertEquals(StatusConnectionActuatorStatus.Degraded, state.status)
        assertEquals(
            StatusConnectionActuatorStageState.Warning,
            state.stages.single { it.stage == StatusConnectionActuatorStage.Tunnel }.state,
        )
        assertEquals(
            StatusConnectionActuatorStageState.Complete,
            state.stages.single { it.stage == StatusConnectionActuatorStage.Route }.state,
        )
    }

    @Test
    fun `connection actuator labels relay backed vpn as vpn`() {
        val stringResolver = ResourceStringResolver()
        val directVpn =
            buildConnectionActuatorUiState(
                settings =
                    AppSettings
                        .newBuilder()
                        .setRelayEnabled(false)
                        .build(),
                activeMode = Mode.VPN,
                configuredMode = Mode.VPN,
                connectionState = ConnectionState.Disconnected,
                runtime = ConnectionRuntimeState(),
                telemetry = ServiceTelemetrySnapshot(),
                approachSummary = null,
                stringResolver = stringResolver,
            )
        val relayBackedVpn =
            buildConnectionActuatorUiState(
                settings =
                    AppSettings
                        .newBuilder()
                        .setRelayEnabled(true)
                        .setRelayKind(RelayKindVlessReality)
                        .build(),
                activeMode = Mode.VPN,
                configuredMode = Mode.VPN,
                connectionState = ConnectionState.Disconnected,
                runtime = ConnectionRuntimeState(),
                telemetry = ServiceTelemetrySnapshot(),
                approachSummary = null,
                stringResolver = stringResolver,
            )

        assertEquals("Whole device", directVpn.routeLabel)
        assertEquals("Whole device", relayBackedVpn.routeLabel)
    }

    @Test
    fun `connection actuator marks direct egress as Direct not Secure`() {
        val stringResolver = ResourceStringResolver()
        val state =
            buildConnectionActuatorUiState(
                settings =
                    AppSettings
                        .newBuilder()
                        .setRelayEnabled(false)
                        .build(),
                activeMode = Mode.VPN,
                configuredMode = Mode.VPN,
                connectionState = ConnectionState.Connected,
                runtime = ConnectionRuntimeState(connectionState = ConnectionState.Connected),
                telemetry = ServiceTelemetrySnapshot(),
                approachSummary = null,
                stringResolver = stringResolver,
            )

        assertEquals("Direct", state.trailingLabel)
        assertEquals("Connected", state.statusDescription)
    }

    @Test
    fun `connection actuator marks live relay egress as Relay`() {
        val stringResolver = ResourceStringResolver()
        val state =
            buildConnectionActuatorUiState(
                settings =
                    AppSettings
                        .newBuilder()
                        .setRelayEnabled(true)
                        .setRelayKind(RelayKindVlessReality)
                        .build(),
                activeMode = Mode.VPN,
                configuredMode = Mode.VPN,
                connectionState = ConnectionState.Connected,
                runtime = ConnectionRuntimeState(connectionState = ConnectionState.Connected),
                telemetry =
                    ServiceTelemetrySnapshot(
                        relayTelemetry =
                            NativeRuntimeSnapshot.idle(source = "relay").copy(
                                state = "running",
                                activeSessions = 1,
                            ),
                    ),
                approachSummary = null,
                stringResolver = stringResolver,
            )

        // The chip names the exit; the headline answers whether the line is up.
        // Both used to say "Secure", so a disengaged line contradicted itself.
        assertEquals("Relay", state.trailingLabel)
        assertEquals("Connected", state.statusDescription)
    }

    @Test
    fun `connection actuator treats relay fallback to direct as Direct`() {
        // relayEnabled=true in settings but relayTelemetry is idle (0 sessions) →
        // isRelayBackedEgress returns false, so the label must read "Direct".
        val stringResolver = ResourceStringResolver()
        val state =
            buildConnectionActuatorUiState(
                settings =
                    AppSettings
                        .newBuilder()
                        .setRelayEnabled(true)
                        .setRelayKind(RelayKindVlessReality)
                        .build(),
                activeMode = Mode.VPN,
                configuredMode = Mode.VPN,
                connectionState = ConnectionState.Connected,
                runtime = ConnectionRuntimeState(connectionState = ConnectionState.Connected),
                telemetry = ServiceTelemetrySnapshot(), // relayTelemetry stays idle, 0 sessions
                approachSummary = null,
                stringResolver = stringResolver,
            )

        assertEquals("Direct", state.trailingLabel)
        assertEquals("Connected", state.statusDescription)
    }

    @Test
    fun `hard kill switch reducer surfaces observed lockdown states`() {
        val stringResolver = FakeStringResolver()
        val notEnabled =
            buildHardKillSwitchUiState(
                snapshot =
                    AndroidHardKillSwitchSnapshot(
                        status = AndroidHardKillSwitchStatus.NOT_ENABLED,
                        alwaysOn = true,
                        lockdown = false,
                    ),
                configuredMode = Mode.VPN,
                activeMode = Mode.VPN,
                appStatus = AppStatus.Halted,
                stringResolver = stringResolver,
            )
        val unknown =
            buildHardKillSwitchUiState(
                snapshot = AndroidHardKillSwitchSnapshot(),
                configuredMode = Mode.VPN,
                activeMode = Mode.VPN,
                appStatus = AppStatus.Halted,
                stringResolver = stringResolver,
            )

        assertTrue(notEnabled.visible)
        assertEquals(
            stringResolver.getString(R.string.status_hard_kill_switch_not_enabled_title),
            notEnabled.label,
        )
        assertEquals(
            stringResolver.getString(R.string.status_hard_kill_switch_unknown_title),
            unknown.label,
        )
    }

    @Test
    fun `connection actuator disables deactivation when Android lockdown owns VPN lifecycle`() {
        val stringResolver = FakeStringResolver()
        val hardKillSwitch =
            buildHardKillSwitchUiState(
                snapshot =
                    AndroidHardKillSwitchSnapshot(
                        status = AndroidHardKillSwitchStatus.ENABLED,
                        alwaysOn = true,
                        lockdown = true,
                    ),
                configuredMode = Mode.VPN,
                activeMode = Mode.VPN,
                appStatus = AppStatus.Running,
                stringResolver = stringResolver,
            )
        val state =
            buildConnectionActuatorUiState(
                settings = AppSettings.newBuilder().build(),
                activeMode = Mode.VPN,
                configuredMode = Mode.VPN,
                connectionState = ConnectionState.Connected,
                runtime = ConnectionRuntimeState(connectionState = ConnectionState.Connected),
                telemetry = ServiceTelemetrySnapshot(),
                approachSummary = null,
                hardKillSwitch = hardKillSwitch,
                stringResolver = stringResolver,
            )

        assertTrue(hardKillSwitch.blocksDisconnect)
        assertFalse(state.isDeactivationAvailable)
        assertEquals(
            stringResolver.getString(R.string.status_connection_actuator_action_android_managed),
            state.actionLabel,
        )
    }

    /**
     * The headline describes the line and nothing else. It used to append the
     * lockdown label because the advisory could be hidden behind a collapsed
     * section and the headline was the only always-visible surface. The home
     * advisory slot is always visible and names the most severe item itself, so
     * the clause became a third printing of the same sentence -- confirmed on a
     * Pixel 7, where "System lockdown not enabled" appeared in the headline, in
     * the card header and in the row inside it at the same time.
     */
    @Test
    fun `connection actuator headline leaves the lockdown advisory to the advisory slot`() {
        val stringResolver = FakeStringResolver()
        val hardKillSwitch =
            buildHardKillSwitchUiState(
                snapshot =
                    AndroidHardKillSwitchSnapshot(
                        status = AndroidHardKillSwitchStatus.NOT_ENABLED,
                        alwaysOn = false,
                        lockdown = false,
                    ),
                configuredMode = Mode.VPN,
                activeMode = Mode.VPN,
                appStatus = AppStatus.Halted,
                stringResolver = stringResolver,
            )
        val state =
            buildConnectionActuatorUiState(
                settings = AppSettings.newBuilder().build(),
                activeMode = Mode.VPN,
                configuredMode = Mode.VPN,
                connectionState = ConnectionState.Disconnected,
                runtime = ConnectionRuntimeState(),
                telemetry = ServiceTelemetrySnapshot(),
                approachSummary = null,
                hardKillSwitch = hardKillSwitch,
                stringResolver = stringResolver,
            )

        assertTrue(hardKillSwitch.warning)
        assertFalse(
            "Headline must not carry the lockdown label, was: ${state.statusDescription}",
            state.statusDescription.contains(hardKillSwitch.label),
        )
        assertFalse(
            "Headline must not carry the lockdown summary, was: ${state.statusDescription}",
            state.statusDescription.contains(hardKillSwitch.summary),
        )
    }

    /** And nothing changes once lockdown is enforced: it was never the headline's. */
    @Test
    fun `connection actuator headline omits lockdown clause once lockdown is enforced`() {
        val stringResolver = FakeStringResolver()
        val hardKillSwitch =
            buildHardKillSwitchUiState(
                snapshot =
                    AndroidHardKillSwitchSnapshot(
                        status = AndroidHardKillSwitchStatus.ENABLED,
                        alwaysOn = true,
                        lockdown = true,
                    ),
                configuredMode = Mode.VPN,
                activeMode = Mode.VPN,
                appStatus = AppStatus.Running,
                stringResolver = stringResolver,
            )
        val state =
            buildConnectionActuatorUiState(
                settings = AppSettings.newBuilder().build(),
                activeMode = Mode.VPN,
                configuredMode = Mode.VPN,
                connectionState = ConnectionState.Connected,
                runtime = ConnectionRuntimeState(connectionState = ConnectionState.Connected),
                telemetry = ServiceTelemetrySnapshot(),
                approachSummary = null,
                hardKillSwitch = hardKillSwitch,
                stringResolver = stringResolver,
            )

        assertFalse(hardKillSwitch.warning)
        assertFalse(state.statusDescription.contains(hardKillSwitch.label))
    }

    @Test
    fun `connection actuator localizes error to tunnel by default`() {
        val state =
            buildConnectionActuatorUiState(
                settings = AppSettings.newBuilder().build(),
                activeMode = Mode.VPN,
                configuredMode = Mode.VPN,
                connectionState = ConnectionState.Error,
                runtime = ConnectionRuntimeState(connectionState = ConnectionState.Error),
                telemetry = ServiceTelemetrySnapshot(),
                approachSummary = null,
                stringResolver = FakeStringResolver(),
            )

        assertEquals(StatusConnectionActuatorStatus.Fault, state.status)
        assertEquals(
            StatusConnectionActuatorStageState.Failed,
            state.stages.single { it.stage == StatusConnectionActuatorStage.Tunnel }.state,
        )
    }

    @Test
    fun `connection actuator keeps degraded sessions locked with localized warning`() {
        val state =
            buildConnectionActuatorUiState(
                settings = AppSettings.newBuilder().build(),
                activeMode = Mode.VPN,
                configuredMode = Mode.VPN,
                connectionState = ConnectionState.Connected,
                runtime = ConnectionRuntimeState(connectionState = ConnectionState.Connected),
                telemetry =
                    ServiceTelemetrySnapshot(
                        tunnelTelemetry =
                            NativeRuntimeSnapshot
                                .idle(source = "tunnel")
                                .copy(resolverFallbackActive = true),
                    ),
                approachSummary = null,
                stringResolver = FakeStringResolver(),
            )

        assertEquals(StatusConnectionActuatorStatus.Degraded, state.status)
        assertEquals(
            StatusConnectionActuatorStageState.Warning,
            state.stages.single { it.stage == StatusConnectionActuatorStage.Dns }.state,
        )
    }

    @Test
    fun `foreign relay failure flips locked to degraded direct (audit P1-1)`() {
        val stringResolver = ResourceStringResolver()
        val state =
            buildConnectionActuatorUiState(
                settings =
                    AppSettings
                        .newBuilder()
                        .setRelayEnabled(true)
                        .setRelayKind(RelayKindVlessReality)
                        .build(),
                activeMode = Mode.VPN,
                configuredMode = Mode.VPN,
                connectionState = ConnectionState.Connected,
                runtime = ConnectionRuntimeState(connectionState = ConnectionState.Connected),
                // The relay died after connecting: relayTelemetry is idle (0 sessions) and the
                // explicit relayFailed signal is set. Status must read Degraded + Direct, never
                // a dishonest Locked/Secure.
                telemetry = ServiceTelemetrySnapshot(relayFailed = true),
                approachSummary = null,
                stringResolver = stringResolver,
            )

        assertEquals(StatusConnectionActuatorStatus.Degraded, state.status)
        assertEquals("Direct", state.trailingLabel)
        assertEquals(
            StatusConnectionActuatorStageState.Warning,
            state.stages.single { it.stage == StatusConnectionActuatorStage.Route }.state,
        )
        assertTrue(
            "Expected an honest direct-degraded description, was: ${state.statusDescription}",
            state.statusDescription.endsWith("issue"),
        )
    }

    @Test
    fun `cleared relay failure signal keeps a working subprocess relay locked (audit P1-1)`() {
        // A working subprocess relay never populates activeSessions, so isForeignExitLive is
        // false even when healthy. Without an explicit relayFailed event the status must stay
        // Locked — the Degraded signal is driven by the failure event, not by missing sessions.
        val state =
            buildConnectionActuatorUiState(
                settings =
                    AppSettings
                        .newBuilder()
                        .setRelayEnabled(true)
                        .setRelayKind(RelayKindNaiveProxy)
                        .build(),
                activeMode = Mode.VPN,
                configuredMode = Mode.VPN,
                connectionState = ConnectionState.Connected,
                runtime = ConnectionRuntimeState(connectionState = ConnectionState.Connected),
                telemetry =
                    ServiceTelemetrySnapshot(
                        relayFailed = false,
                        relayTelemetry =
                            NativeRuntimeSnapshot
                                .idle(source = "relay")
                                .copy(state = "running", activeSessions = 0),
                    ),
                approachSummary = null,
                stringResolver = FakeStringResolver(),
            )

        assertEquals(StatusConnectionActuatorStatus.Locked, state.status)
    }

    @Test
    fun `connection actuator maps DNS failure class to DNS fault`() {
        val state =
            buildConnectionActuatorUiState(
                settings = AppSettings.newBuilder().build(),
                activeMode = Mode.VPN,
                configuredMode = Mode.VPN,
                connectionState = ConnectionState.Error,
                runtime = ConnectionRuntimeState(connectionState = ConnectionState.Error),
                telemetry =
                    ServiceTelemetrySnapshot(
                        runtimeFieldTelemetry =
                            RuntimeFieldTelemetry(
                                failureClass = FailureClass.DnsInterference,
                            ),
                    ),
                approachSummary = null,
                stringResolver = FakeStringResolver(),
            )

        assertEquals(
            StatusConnectionActuatorStageState.Failed,
            state.stages.single { it.stage == StatusConnectionActuatorStage.Dns }.state,
        )
    }

    @Test
    fun `startup destination opens biometric gate after onboarding`() {
        val settings =
            AppSettings
                .newBuilder()
                .setOnboardingComplete(true)
                .setBiometricEnabled(true)
                .build()

        assertEquals(Route.BiometricPrompt, resolveStartupDestination(settings))
    }

    @Test
    fun `startup destination opens home when onboarding is complete without biometrics`() {
        val settings =
            AppSettings
                .newBuilder()
                .setOnboardingComplete(true)
                .build()

        assertEquals(Route.Status, resolveStartupDestination(settings))
    }

    @Test
    fun `startup remains gated until profile recovery is ready`() =
        runTest {
            val readinessState = kotlinx.coroutines.flow.MutableStateFlow(AppStartupReadinessState.Pending)
            val viewModel =
                createViewModel(
                    presentationDependencies =
                        TestPresentationDependencies(
                            appStartupReadiness =
                                object : AppStartupReadiness {
                                    override val readiness = readinessState

                                    override fun retryRecovery() = Unit
                                },
                        ),
                )
            val collector = backgroundScope.launch { viewModel.startupState.collect {} }
            runCurrent()

            assertFalse(viewModel.startupState.value.isReady)

            readinessState.value = AppStartupReadinessState.Ready
            runCurrent()

            assertTrue(viewModel.startupState.value.isReady)
            collector.cancel()
        }

    @Test
    fun `initialize and foreground work stay gated until recovery is ready`() =
        runTest {
            val readinessState = kotlinx.coroutines.flow.MutableStateFlow(AppStartupReadinessState.Pending)
            val permissionStatusProvider = FakePermissionStatusProvider()
            val serviceController = FakeServiceController()
            val readiness =
                object : AppStartupReadiness {
                    override val readiness = readinessState

                    override fun retryRecovery() = Unit
                }
            val viewModel =
                createViewModel(
                    presentationDependencies =
                        TestPresentationDependencies(
                            appStartupReadiness = readiness,
                        ),
                    permissionStatusProvider = permissionStatusProvider,
                    serviceController = serviceController,
                    initialize = false,
                )
            runCurrent()

            viewModel.initialize()
            viewModel.onForeground()
            runCurrent()

            assertEquals(0, permissionStatusProvider.currentSnapshotCalls)
            assertEquals(0, serviceController.hardKillSwitchRefreshCount)

            readinessState.value = AppStartupReadinessState.Ready
            runCurrent()
            viewModel.initialize()
            viewModel.onForeground()
            runCurrent()

            assertTrue(permissionStatusProvider.currentSnapshotCalls > 0)
            assertEquals(1, serviceController.hardKillSwitchRefreshCount)
        }

    @Test
    fun `initialize is explicit and idempotent`() =
        runTest {
            val serviceStateStore = FakeServiceStateStore()
            val permissionStatusProvider = FakePermissionStatusProvider()
            val viewModel =
                createViewModel(
                    serviceStateStore = serviceStateStore,
                    permissionStatusProvider = permissionStatusProvider,
                    initialize = false,
                )
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }

            serviceStateStore.setStatus(AppStatus.Running, Mode.VPN)
            advanceUntilIdle()

            assertEquals(0, permissionStatusProvider.currentSnapshotCalls)
            // The first Home model waits for the initial permission snapshot as well as settings.
            assertFalse(viewModel.uiState.value.settingsLoaded)

            viewModel.initialize()
            runCurrent()

            assertTrue(permissionStatusProvider.currentSnapshotCalls > 0)
            assertEquals(ConnectionState.Connected, viewModel.uiState.value.connectionState)

            val snapshotCallsAfterFirstInitialize = permissionStatusProvider.currentSnapshotCalls
            viewModel.initialize()
            runCurrent()

            assertEquals(snapshotCallsAfterFirstInitialize, permissionStatusProvider.currentSnapshotCalls)
            serviceStateStore.setStatus(AppStatus.Halted, Mode.VPN)
            runCurrent()
            collector.cancel()
        }

    @Test
    fun `foreground refreshes hard kill switch and permission state`() =
        runTest {
            val serviceController = FakeServiceController()
            val permissionStatusProvider = FakePermissionStatusProvider()
            val hardKillSwitchStateStore = FakeAndroidHardKillSwitchStateStore()
            val viewModel =
                createViewModel(
                    serviceController = serviceController,
                    permissionStatusProvider = permissionStatusProvider,
                    hardKillSwitchStateStore = hardKillSwitchStateStore,
                    initialize = false,
                )
            hardKillSwitchStateStore.update(
                AndroidHardKillSwitchSnapshot(
                    status = AndroidHardKillSwitchStatus.NOT_ENABLED,
                    alwaysOn = false,
                    lockdown = false,
                    updatedAtMillis = 41L,
                ),
            )
            assertEquals(0, permissionStatusProvider.currentSnapshotCalls)

            viewModel.initialize()
            runCurrent()

            val callsAfterInitialization = permissionStatusProvider.currentSnapshotCalls
            assertTrue(callsAfterInitialization > 0)

            viewModel.onForeground()
            runCurrent()

            assertEquals(1, serviceController.hardKillSwitchRefreshCount)
            assertEquals(callsAfterInitialization + 1, permissionStatusProvider.currentSnapshotCalls)

            hardKillSwitchStateStore.update(
                AndroidHardKillSwitchSnapshot(
                    status = AndroidHardKillSwitchStatus.NOT_ENABLED,
                    alwaysOn = false,
                    lockdown = false,
                    updatedAtMillis = 42L,
                ),
            )
            runCurrent()

            assertEquals(callsAfterInitialization + 2, permissionStatusProvider.currentSnapshotCalls)
        }

    @Test
    fun `start in vpn mode with granted permissions starts immediately`() =
        runTest {
            val serviceController = FakeServiceController()
            val viewModel =
                createViewModel(
                    serviceController = serviceController,
                    permissionStatusProvider =
                        FakePermissionStatusProvider(
                            snapshot =
                                PermissionSnapshot(
                                    vpnConsent = PermissionStatus.Granted,
                                    notifications = PermissionStatus.Granted,
                                    batteryOptimization = PermissionStatus.Granted,
                                ),
                        ),
                )
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            advanceUntilIdle()

            viewModel.onPrimaryConnectionAction()
            advanceUntilIdle()

            assertEquals(listOf(Mode.VPN), serviceController.startedModes)
            assertNull(viewModel.uiState.value.permissionSummary.issue)
            collector.cancel()
        }

    @Test
    fun `local network recovery prompts only on explicit repair and resumes the rejected mode`() =
        runTest {
            val serviceController = FakeServiceController()
            val serviceStateStore = FakeServiceStateStore()
            val settingsRepository = onboardedVpnSettingsRepository()
            val provider =
                grantedPermissionStatusProvider().apply {
                    snapshot = snapshot.copy(localNetwork = PermissionStatus.Denied)
                }
            val viewModel =
                createViewModel(
                    appSettingsRepository = settingsRepository,
                    serviceStateStore = serviceStateStore,
                    serviceController = serviceController,
                    permissionStatusProvider = provider,
                )
            val effects = mutableListOf<MainEffect>()
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            val effectCollector = backgroundScope.launch { viewModel.effects.collect { effects += it } }
            runCurrent()

            viewModel.onPrimaryConnectionAction()
            runCurrent()

            assertEquals(listOf(Mode.VPN), serviceController.startedModes)
            assertTrue(effects.filterIsInstance<MainEffect.RequestPermission>().isEmpty())
            assertNull(viewModel.uiState.value.permissionSummary.issue)

            serviceStateStore.emitFailed(Sender.VPN, FailureReason.PermissionLost(LocalNetworkPermission))
            runCurrent()

            val issue = viewModel.uiState.value.permissionSummary.issue
            assertEquals(PermissionKind.LocalNetwork, issue?.kind)
            assertEquals(PermissionRecovery.RetryPrompt, issue?.recovery)
            assertTrue(effects.filterIsInstance<MainEffect.RequestPermission>().isEmpty())

            settingsRepository.update { setRipdpiMode("proxy") }
            runCurrent()
            assertEquals(Mode.Proxy, viewModel.uiState.value.configuredMode)

            viewModel.onRepairPermissionRequested(PermissionKind.LocalNetwork, resumeLocalNetworkAction = true)
            runCurrent()

            assertEquals(
                listOf(PermissionKind.LocalNetwork),
                effects.filterIsInstance<MainEffect.RequestPermission>().map { it.kind },
            )

            provider.snapshot = provider.snapshot.copy(localNetwork = PermissionStatus.Granted)
            viewModel.onPermissionResult(PermissionKind.LocalNetwork, PermissionResult.Granted)
            runCurrent()

            assertEquals(listOf(Mode.VPN, Mode.VPN), serviceController.startedModes)
            assertNull(viewModel.uiState.value.permissionSummary.issue)

            provider.snapshot = provider.snapshot.copy(localNetwork = PermissionStatus.RequiresSystemPrompt)
            serviceStateStore.emitFailed(Sender.VPN, FailureReason.PermissionLost(LocalNetworkPermission))
            runCurrent()
            viewModel.onRepairPermissionRequested(PermissionKind.LocalNetwork)
            provider.snapshot = provider.snapshot.copy(localNetwork = PermissionStatus.Granted)
            viewModel.onPermissionResult(PermissionKind.LocalNetwork, PermissionResult.Granted)
            runCurrent()

            assertEquals(listOf(Mode.VPN, Mode.VPN), serviceController.startedModes)
            effectCollector.cancel()
            collector.cancel()
        }

    @Test
    fun `explicit stop cancels deferred LAN recovery before returning from settings`() =
        runTest {
            val serviceController = FakeServiceController()
            val serviceStateStore = FakeServiceStateStore()
            val provider =
                grantedPermissionStatusProvider().apply {
                    snapshot = snapshot.copy(localNetwork = PermissionStatus.Denied)
                }
            val viewModel =
                createViewModel(
                    serviceStateStore = serviceStateStore,
                    serviceController = serviceController,
                    permissionStatusProvider = provider,
                )
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            runCurrent()

            serviceStateStore.emitFailed(Sender.VPN, FailureReason.PermissionLost(LocalNetworkPermission))
            runCurrent()
            val issue = viewModel.uiState.value.permissionSummary.issue
            assertEquals(PermissionKind.LocalNetwork, issue?.kind)

            viewModel.onStopRequested()
            runCurrent()

            provider.snapshot = provider.snapshot.copy(localNetwork = PermissionStatus.Granted)
            viewModel.onForeground()
            runCurrent()

            assertEquals(emptyList<Mode>(), serviceController.startedModes)
            collector.cancel()
        }

    @Test
    fun `new explicit proxy start supersedes deferred VPN LAN recovery`() =
        runTest {
            val serviceController = FakeServiceController()
            val serviceStateStore = FakeServiceStateStore()
            val settingsRepository = onboardedVpnSettingsRepository()
            val provider =
                grantedPermissionStatusProvider().apply {
                    snapshot = snapshot.copy(localNetwork = PermissionStatus.Denied)
                }
            val viewModel =
                createViewModel(
                    appSettingsRepository = settingsRepository,
                    serviceStateStore = serviceStateStore,
                    serviceController = serviceController,
                    permissionStatusProvider = provider,
                )
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            runCurrent()

            serviceStateStore.emitFailed(Sender.VPN, FailureReason.PermissionLost(LocalNetworkPermission))
            runCurrent()
            assertEquals(
                PermissionKind.LocalNetwork,
                viewModel.uiState.value.permissionSummary.issue
                    ?.kind,
            )

            settingsRepository.update { setRipdpiMode("proxy") }
            runCurrent()
            assertEquals(Mode.Proxy, viewModel.uiState.value.configuredMode)
            viewModel.onPrimaryConnectionAction()
            runCurrent()
            assertEquals(listOf(Mode.Proxy), serviceController.startedModes)

            serviceStateStore.setStatus(AppStatus.Running, Mode.Proxy)
            runCurrent()
            val connectedState = viewModel.uiState.value
            assertEquals(ConnectionState.Connected, connectedState.connectionState)
            assertEquals(Mode.Proxy, connectedState.activeMode)

            provider.snapshot = provider.snapshot.copy(localNetwork = PermissionStatus.Granted)
            viewModel.onForeground()
            runCurrent()

            assertEquals(listOf(Mode.Proxy), serviceController.startedModes)
            serviceStateStore.setStatus(AppStatus.Halted, Mode.Proxy)
            runCurrent()
            collector.cancel()
        }

    @Test
    fun `start asks for notifications first and continues when the dialog closes`() =
        runTest {
            val serviceController = FakeServiceController()
            val viewModel =
                createViewModel(
                    serviceController = serviceController,
                    permissionStatusProvider =
                        FakePermissionStatusProvider(
                            snapshot =
                                PermissionSnapshot(
                                    vpnConsent = PermissionStatus.Granted,
                                    notifications = PermissionStatus.RequiresSystemPrompt,
                                    batteryOptimization = PermissionStatus.Granted,
                                ),
                        ),
                )
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            advanceUntilIdle()

            viewModel.effects.test {
                viewModel.onPrimaryConnectionAction()
                assertEquals(PermissionKind.Notifications, (awaitItem() as MainEffect.RequestPermission).kind)
                assertEquals(emptyList<Mode>(), serviceController.startedModes)

                viewModel.onPermissionResult(PermissionKind.Notifications, PermissionResult.Cancelled)
                advanceUntilIdle()
                assertEquals(listOf(Mode.VPN), serviceController.startedModes)
                cancelAndIgnoreRemainingEvents()
            }
            assertNull(viewModel.uiState.value.permissionSummary.issue)
            collector.cancel()
        }

    @Test
    fun `notification denial from explicit request surfaces recovery state`() =
        runTest {
            val provider =
                FakePermissionStatusProvider(
                    snapshot =
                        PermissionSnapshot(
                            vpnConsent = PermissionStatus.Granted,
                            notifications = PermissionStatus.RequiresSystemPrompt,
                            batteryOptimization = PermissionStatus.Granted,
                        ),
                )
            val viewModel = createViewModel(permissionStatusProvider = provider)
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            advanceUntilIdle()

            viewModel.effects.test {
                viewModel.onRepairPermissionRequested(PermissionKind.Notifications)
                val effect = awaitItem() as MainEffect.RequestPermission
                assertEquals(PermissionKind.Notifications, effect.kind)

                viewModel.onPermissionResult(PermissionKind.Notifications, PermissionResult.DeniedPermanently)
                cancelAndIgnoreRemainingEvents()
            }
            advanceUntilIdle()

            val issue = viewModel.uiState.value.permissionSummary.issue
            assertEquals(PermissionKind.Notifications, issue?.kind)
            assertEquals(PermissionRecovery.OpenSettings, issue?.recovery)
            assertEquals(
                PermissionStatus.RequiresSettings,
                viewModel.uiState.value.permissionSummary.snapshot.notifications,
            )
            collector.cancel()
        }

    @Test
    fun `missing vpn consent opens vpn screen even when notifications are missing`() =
        runTest {
            val provider =
                FakePermissionStatusProvider(
                    snapshot =
                        PermissionSnapshot(
                            vpnConsent = PermissionStatus.RequiresSystemPrompt,
                            notifications = PermissionStatus.RequiresSystemPrompt,
                            batteryOptimization = PermissionStatus.Granted,
                        ),
                )
            val viewModel = createViewModel(permissionStatusProvider = provider)
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            advanceUntilIdle()

            viewModel.effects.test {
                viewModel.onPrimaryConnectionAction()
                assertTrue(viewModel.vpnExplanationVisible.value)
                cancelAndIgnoreRemainingEvents()
            }
            collector.cancel()
        }

    @Test
    fun `vpn denial blocks only vpn start and keeps proxy untouched`() =
        runTest {
            val serviceController = FakeServiceController()
            val provider =
                FakePermissionStatusProvider(
                    snapshot =
                        PermissionSnapshot(
                            vpnConsent = PermissionStatus.RequiresSystemPrompt,
                            notifications = PermissionStatus.Granted,
                            batteryOptimization = PermissionStatus.Granted,
                        ),
                )
            val viewModel =
                createViewModel(
                    serviceController = serviceController,
                    permissionStatusProvider = provider,
                )
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            advanceUntilIdle()

            viewModel.effects.test {
                viewModel.onToggleVpn(enabled = true)
                assertTrue(viewModel.vpnExplanationVisible.value)
                viewModel.onVpnPermissionContinueRequested()
                val effect = awaitItem() as MainEffect.RequestPermission
                assertEquals(PermissionKind.VpnConsent, effect.kind)
                cancelAndIgnoreRemainingEvents()
            }

            viewModel.onPermissionResult(PermissionKind.VpnConsent, PermissionResult.Denied)
            advanceUntilIdle()

            assertTrue(serviceController.startedModes.isEmpty())
            val issue = viewModel.uiState.value.permissionSummary.issue
            assertEquals(PermissionKind.VpnConsent, issue?.kind)
            assertEquals(PermissionRecovery.ShowVpnPermissionDialog, issue?.recovery)
            collector.cancel()
        }

    @Test
    fun `battery optimization missing does not block start but creates recommendation`() =
        runTest {
            val serviceController = FakeServiceController()
            val viewModel =
                createViewModel(
                    serviceController = serviceController,
                    permissionStatusProvider =
                        FakePermissionStatusProvider(
                            snapshot =
                                PermissionSnapshot(
                                    vpnConsent = PermissionStatus.Granted,
                                    notifications = PermissionStatus.Granted,
                                    batteryOptimization = PermissionStatus.RequiresSettings,
                                ),
                        ),
                )
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            advanceUntilIdle()

            viewModel.onPrimaryConnectionAction()
            advanceUntilIdle()

            assertEquals(listOf(Mode.VPN), serviceController.startedModes)
            assertEquals(
                PermissionKind.BatteryOptimization,
                viewModel.uiState.value.permissionSummary.recommendedIssue
                    ?.kind,
            )
            assertTrue(viewModel.uiState.value.permissionSummary.backgroundGuidance != null)
            collector.cancel()
        }

    @Test
    fun `locale signal refreshes frozen Home evidence in Arabic and Persian without another runtime emission`() =
        runTest {
            RuntimeEnvironment.setQualifiers("en")
            val service = StubDiagnosticsHomeCompositeRunService()
            val workflow = StubDiagnosticsHomeWorkflowService().apply { currentFingerprint = "network" }
            val viewModel =
                createViewModel(
                    homeDiagnosticsServices = StatusDiagnosticsServices(workflow, service),
                    permissionStatusProvider = grantedPermissionStatusProvider(),
                    presentationDependencies = TestPresentationDependencies(stringResolver = ResourceStringResolver()),
                )
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            runCurrent()
            viewModel.onRunHomeFullAnalysis()
            runCurrent()
            val outcome =
                homeOutcome().copy(
                    headline = "Analysis complete",
                    summary = "Scan time limit reached",
                    confidenceSummary = "Confidence high (87)",
                    coverageSummary = "Matrix 76% · winners 100%",
                    networkCharacter =
                        com.poyka.ripdpi.diagnostics.model.home.HomeNetworkCharacterSummary(
                            notes = listOf("Active network is a VPN", "Network reports as metered"),
                        ),
                    actionableHeadline = "Analysis complete and bypass applied.",
                )
            service.completeRun(outcome = outcome)
            runCurrent()
            val english = viewModel.homeDiagnosticsUiState.value
            val progress = service.runs["home-run"]!!.value
            val starts = service.startedRunIds.toList()

            for (tag in listOf("ar", "fa")) {
                RuntimeEnvironment.setQualifiers(tag)
                viewModel.onLocaleChanged(tag)
                runCurrent()
                val localized = viewModel.homeDiagnosticsUiState.value
                val sheet = requireNotNull(localized.analysisSheet)
                sheet.networkCharacterNotes.forEach(::assertArabic)
                assertArabic(sheet.actionableHeadline)
                listOf(sheet.headline, sheet.summary, sheet.confidenceSummary, sheet.coverageSummary)
                    .filterNotNull()
                    .forEach(::assertArabic)
                assertEquals(starts, service.startedRunIds)
                assertEquals(progress, service.runs["home-run"]!!.value)
                assertEquals(english.analysisSheet!!.runId, sheet.runId)
            }

            RuntimeEnvironment.setQualifiers("en")
            viewModel.onLocaleChanged("en")
            runCurrent()
            assertEquals(english, viewModel.homeDiagnosticsUiState.value)
            assertEquals(progress, service.runs["home-run"]!!.value)
            collector.cancel()
        }

    @Test
    fun `locale signal refreshes permission presentation without a runtime change`() =
        runTest {
            RuntimeEnvironment.setQualifiers("en")
            val resolver = ResourceStringResolver()
            val provider = FakePermissionStatusProvider()
            val serviceController = FakeServiceController()
            val viewModel =
                createViewModel(
                    permissionStatusProvider = provider,
                    serviceController = serviceController,
                    presentationDependencies = TestPresentationDependencies(stringResolver = resolver),
                )
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            runCurrent()
            val before = viewModel.uiState.value
            assertEquals(
                resolver.getString(R.string.permissions_background_activity_title),
                before.permissionSummary.backgroundGuidance?.title,
            )

            RuntimeEnvironment.setQualifiers("ru")
            val snapshotCalls = provider.currentSnapshotCalls
            val serviceRefreshes = serviceController.hardKillSwitchRefreshCount
            viewModel.onLocaleChanged("ru")
            runCurrent()

            val after = viewModel.uiState.value
            assertEquals(
                resolver.getString(R.string.permissions_background_activity_title),
                after.permissionSummary.backgroundGuidance?.title,
            )
            assertEquals(
                resolver.getString(R.string.settings_permissions_always_on_title),
                after.permissionSummary.items
                    .first { it.kind == PermissionKind.AlwaysOnVpn }
                    .title,
            )
            assertEquals(before.permissionSummary.snapshot, after.permissionSummary.snapshot)
            assertEquals(before.connectionState, after.connectionState)
            assertEquals(snapshotCalls, provider.currentSnapshotCalls)
            assertEquals(serviceRefreshes, serviceController.hardKillSwitchRefreshCount)
            assertTrue(serviceController.startedModes.isEmpty())
            collector.cancel()
        }

    @Test
    fun `locale signal refreshes active permission issue without changing recovery`() =
        runTest {
            RuntimeEnvironment.setQualifiers("en")
            val resolver = ResourceStringResolver()
            val provider =
                grantedPermissionStatusProvider().apply {
                    snapshot = snapshot.copy(notifications = PermissionStatus.RequiresSettings)
                }
            val serviceController = FakeServiceController()
            val viewModel =
                createViewModel(
                    permissionStatusProvider = provider,
                    serviceController = serviceController,
                    presentationDependencies = TestPresentationDependencies(stringResolver = resolver),
                )
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            runCurrent()
            viewModel.onRepairPermissionRequested(PermissionKind.Notifications)
            runCurrent()
            val before = viewModel.uiState.value
            val issueBefore = requireNotNull(before.permissionSummary.issue)
            val snapshotCalls = provider.currentSnapshotCalls
            val serviceRefreshes = serviceController.hardKillSwitchRefreshCount
            assertEquals(PermissionRecovery.OpenSettings, issueBefore.recovery)

            RuntimeEnvironment.setQualifiers("ru")
            viewModel.onLocaleChanged("ru")
            runCurrent()

            val after = viewModel.uiState.value
            val issueAfter = requireNotNull(after.permissionSummary.issue)
            assertEquals(resolver.getString(R.string.permissions_notifications_title), issueAfter.title)
            assertEquals(resolver.getString(R.string.permissions_notifications_open_settings), issueAfter.message)
            assertEquals(resolver.getString(R.string.settings_permission_action_open_settings), issueAfter.actionLabel)
            assertEquals(issueBefore.kind, issueAfter.kind)
            assertEquals(issueBefore.recovery, issueAfter.recovery)
            assertEquals(issueBefore.blocking, issueAfter.blocking)
            assertEquals(before.permissionSummary.snapshot, after.permissionSummary.snapshot)
            assertEquals(before.connectionState, after.connectionState)
            assertEquals(snapshotCalls, provider.currentSnapshotCalls)
            assertEquals(serviceRefreshes, serviceController.hardKillSwitchRefreshCount)
            assertTrue(serviceController.startedModes.isEmpty())
            collector.cancel()
        }

    @Test
    fun `permission summary keeps background guidance separate from doze recommendation`() {
        val summary =
            buildPermissionSummary(
                snapshot =
                    PermissionSnapshot(
                        vpnConsent = PermissionStatus.Granted,
                        notifications = PermissionStatus.Granted,
                        batteryOptimization = PermissionStatus.Granted,
                    ),
                issue = null,
                configuredMode = Mode.VPN,
                stringResolver = FakeStringResolver(),
                deviceManufacturer = "Google",
            )

        assertNull(summary.recommendedIssue)
        assertEquals(R.string.permissions_background_activity_title.toString(), summary.backgroundGuidance?.title)
        assertEquals(
            R.string.permissions_background_activity_body.toString(),
            summary.backgroundGuidance?.message,
        )
    }

    @Test
    fun `battery optimization repair clears pending action when exemption is still missing`() =
        runTest {
            val provider =
                FakePermissionStatusProvider(
                    snapshot =
                        PermissionSnapshot(
                            vpnConsent = PermissionStatus.Granted,
                            notifications = PermissionStatus.Granted,
                            batteryOptimization = PermissionStatus.RequiresSettings,
                        ),
                )
            val viewModel = createViewModel(permissionStatusProvider = provider)
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            advanceUntilIdle()

            viewModel.effects.test {
                viewModel.onRepairPermissionRequested(PermissionKind.BatteryOptimization)
                val first = awaitItem() as MainEffect.RequestPermission
                assertEquals(PermissionKind.BatteryOptimization, first.kind)

                viewModel.onPermissionResult(
                    PermissionKind.BatteryOptimization,
                    PermissionResult.ReturnedFromSettings,
                )
                advanceUntilIdle()

                expectNoEvents()

                viewModel.onRepairPermissionRequested(PermissionKind.BatteryOptimization)
                val second = awaitItem() as MainEffect.RequestPermission
                assertEquals(PermissionKind.BatteryOptimization, second.kind)
                cancelAndIgnoreRemainingEvents()
            }

            collector.cancel()
        }

    @Test
    fun `vpn consent repair updates permission without starting vpn`() =
        runTest {
            val serviceController = FakeServiceController()
            val provider =
                FakePermissionStatusProvider(
                    snapshot =
                        PermissionSnapshot(
                            vpnConsent = PermissionStatus.RequiresSystemPrompt,
                            notifications = PermissionStatus.Granted,
                            batteryOptimization = PermissionStatus.Granted,
                        ),
                )
            val viewModel =
                createViewModel(
                    serviceController = serviceController,
                    permissionStatusProvider = provider,
                )
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            advanceUntilIdle()

            viewModel.effects.test {
                viewModel.onRepairPermissionRequested(PermissionKind.VpnConsent)
                assertTrue(viewModel.vpnExplanationVisible.value)
                viewModel.onVpnPermissionContinueRequested()
                val effect = awaitItem() as MainEffect.RequestPermission
                assertEquals(PermissionKind.VpnConsent, effect.kind)

                provider.snapshot =
                    provider.snapshot.copy(
                        vpnConsent = PermissionStatus.Granted,
                    )
                viewModel.onPermissionResult(PermissionKind.VpnConsent, PermissionResult.Granted)
                advanceUntilIdle()

                expectNoEvents()
                assertTrue(serviceController.startedModes.isEmpty())
                assertNull(viewModel.uiState.value.permissionSummary.issue)
                cancelAndIgnoreRemainingEvents()
            }

            collector.cancel()
        }

    @Test
    fun `retrying a denied VPN repair still only grants consent`() =
        runTest {
            val serviceController = FakeServiceController()
            val provider =
                FakePermissionStatusProvider(
                    PermissionSnapshot(vpnConsent = PermissionStatus.RequiresSystemPrompt),
                )
            val viewModel =
                createViewModel(
                    serviceController = serviceController,
                    permissionStatusProvider = provider,
                )

            viewModel.effects.test {
                viewModel.onRepairPermissionRequested(PermissionKind.VpnConsent)
                assertTrue(viewModel.vpnExplanationVisible.value)
                viewModel.onVpnPermissionContinueRequested()
                assertEquals(PermissionKind.VpnConsent, (awaitItem() as MainEffect.RequestPermission).kind)
                viewModel.onPermissionResult(PermissionKind.VpnConsent, PermissionResult.Denied)
                assertTrue(awaitItem() is MainEffect.ShowError)

                viewModel.onOpenVpnPermissionRequested()
                assertTrue(viewModel.vpnExplanationVisible.value)
                viewModel.onVpnPermissionContinueRequested()
                assertEquals(PermissionKind.VpnConsent, (awaitItem() as MainEffect.RequestPermission).kind)
                provider.snapshot = provider.snapshot.copy(vpnConsent = PermissionStatus.Granted)
                viewModel.onPermissionResult(PermissionKind.VpnConsent, PermissionResult.Granted)

                assertTrue(serviceController.startedModes.isEmpty())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `pending action resumes across vpn consent while notifications are recommended`() =
        runTest {
            val serviceController = FakeServiceController()
            val provider =
                FakePermissionStatusProvider(
                    snapshot =
                        PermissionSnapshot(
                            vpnConsent = PermissionStatus.RequiresSystemPrompt,
                            notifications = PermissionStatus.RequiresSystemPrompt,
                            batteryOptimization = PermissionStatus.RequiresSettings,
                        ),
                )
            val viewModel =
                createViewModel(
                    serviceController = serviceController,
                    permissionStatusProvider = provider,
                )
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            advanceUntilIdle()

            viewModel.effects.test {
                viewModel.onPrimaryConnectionAction()
                assertTrue(viewModel.vpnExplanationVisible.value)

                viewModel.onVpnPermissionContinueRequested()
                assertEquals(PermissionKind.VpnConsent, (awaitItem() as MainEffect.RequestPermission).kind)

                provider.snapshot =
                    provider.snapshot.copy(
                        vpnConsent = PermissionStatus.Granted,
                    )
                viewModel.onPermissionResult(PermissionKind.VpnConsent, PermissionResult.Granted)
                assertEquals(PermissionKind.Notifications, (awaitItem() as MainEffect.RequestPermission).kind)

                viewModel.onPermissionResult(PermissionKind.Notifications, PermissionResult.Denied)
                advanceUntilIdle()

                assertEquals(listOf(Mode.VPN), serviceController.startedModes)
                cancelAndIgnoreRemainingEvents()
            }
            collector.cancel()
        }

    @Test
    fun `proxy mode start is not blocked by vpn consent`() =
        runTest {
            val serviceController = FakeServiceController()
            val settingsRepository =
                FakeAppSettingsRepository(
                    initialSettings =
                        AppSettings
                            .newBuilder()
                            .setOnboardingComplete(true)
                            .setRipdpiMode("proxy")
                            .build(),
                )
            val viewModel =
                createViewModel(
                    appSettingsRepository = settingsRepository,
                    serviceController = serviceController,
                    permissionStatusProvider =
                        FakePermissionStatusProvider(
                            snapshot =
                                PermissionSnapshot(
                                    vpnConsent = PermissionStatus.RequiresSystemPrompt,
                                    notifications = PermissionStatus.Granted,
                                    batteryOptimization = PermissionStatus.Granted,
                                ),
                        ),
                )
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            advanceUntilIdle()

            viewModel.onPrimaryConnectionAction()
            advanceUntilIdle()

            assertEquals(listOf(Mode.Proxy), serviceController.startedModes)
            collector.cancel()
        }

    @Test
    fun `vpn toggle starts vpn mode independent of configured proxy mode`() =
        runTest {
            val serviceController = FakeServiceController()
            val settingsRepository =
                FakeAppSettingsRepository(
                    initialSettings =
                        AppSettings
                            .newBuilder()
                            .setOnboardingComplete(true)
                            .setRipdpiMode("proxy")
                            .build(),
                )
            val viewModel =
                createViewModel(
                    appSettingsRepository = settingsRepository,
                    serviceController = serviceController,
                    permissionStatusProvider = grantedPermissionStatusProvider(),
                )
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            advanceUntilIdle()

            viewModel.onToggleVpn(enabled = true)
            advanceUntilIdle()

            assertEquals(Mode.Proxy, viewModel.uiState.value.configuredMode)
            assertEquals(listOf(Mode.VPN), serviceController.startedModes)
            collector.cancel()
        }

    @Test
    fun `external stop clears a retained VPN fault on an open Home screen`() =
        runTest {
            val store = FakeServiceStateStore(AppStatus.Running to Mode.VPN)
            val viewModel = createViewModel(serviceStateStore = store)
            backgroundScope.launch { viewModel.uiState.collect {} }
            runCurrent()
            store.setStatus(AppStatus.Blocked, Mode.VPN)
            store.emitFailed(Sender.VPN, FailureReason.NativeError("engine exited"))
            runCurrent()
            assertEquals(ConnectionState.Error, viewModel.uiState.value.connectionState)

            store.setStatus(AppStatus.Halted, Mode.VPN)
            runCurrent()
            assertEquals(ConnectionState.Disconnected, viewModel.uiState.value.connectionState)
            assertEquals(StatusConnectionActuatorStatus.Open, viewModel.uiState.value.connectionActuator.status)
        }

    @Test
    fun `vpn toggle stops active vpn session when disabled`() =
        runTest {
            val serviceController = FakeServiceController()
            val serviceStateStore = FakeServiceStateStore(AppStatus.Running to Mode.VPN)
            val viewModel =
                createViewModel(
                    serviceStateStore = serviceStateStore,
                    serviceController = serviceController,
                    permissionStatusProvider = grantedPermissionStatusProvider(),
                    initialize = false,
                )
            viewModel.startupState.first { it.isReady }
            viewModel.initialize()
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            runCurrent()

            viewModel.onToggleVpn(enabled = false)
            runCurrent()

            assertEquals(1, serviceController.stopCount)
            assertTrue(serviceController.startedModes.isEmpty())
            serviceStateStore.setStatus(AppStatus.Halted, Mode.VPN)
            runCurrent()
            collector.cancel()
        }

    @Test
    fun `stop request reaches authoritative service guard during Android lockdown`() =
        runTest {
            val serviceController = FakeServiceController()
            val viewModel =
                createViewModel(
                    serviceStateStore = FakeServiceStateStore(AppStatus.Running to Mode.VPN),
                    serviceController = serviceController,
                    hardKillSwitchStateStore =
                        FakeAndroidHardKillSwitchStateStore(
                            AndroidHardKillSwitchSnapshot(
                                status = AndroidHardKillSwitchStatus.ENABLED,
                                alwaysOn = true,
                                lockdown = true,
                            ),
                        ),
                    initialize = false,
                )
            viewModel.onStopRequested()

            assertEquals(1, serviceController.stopCount)
        }

    @Test
    fun `stop request dispatches when Android lockdown is off`() =
        runTest {
            val serviceController = FakeServiceController()
            val viewModel =
                createViewModel(
                    serviceStateStore = FakeServiceStateStore(AppStatus.Running to Mode.VPN),
                    serviceController = serviceController,
                    hardKillSwitchStateStore =
                        FakeAndroidHardKillSwitchStateStore(
                            AndroidHardKillSwitchSnapshot(
                                status = AndroidHardKillSwitchStatus.NOT_ENABLED,
                                alwaysOn = true,
                                lockdown = false,
                            ),
                        ),
                    initialize = false,
                )
            viewModel.onStopRequested()

            assertEquals(1, serviceController.stopCount)
        }

    @Test
    fun `stop request cancels accepted start before service status leaves halted`() =
        runTest {
            val serviceController = FakeServiceController()
            val serviceStateStore = FakeServiceStateStore(AppStatus.Halted to Mode.VPN)
            val viewModel =
                createViewModel(
                    serviceStateStore = serviceStateStore,
                    serviceController = serviceController,
                    permissionStatusProvider = grantedPermissionStatusProvider(),
                    initialize = false,
                )
            viewModel.startupState.first { it.isReady }
            viewModel.initialize()
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            advanceUntilIdle()

            viewModel.onToggleVpn(enabled = true)
            runCurrent()
            assertEquals(ConnectionState.Connecting, viewModel.uiState.value.connectionState)

            viewModel.onStopRequested()

            assertEquals(1, serviceController.stopCount)
            assertEquals(ConnectionState.Disconnected, viewModel.uiState.value.connectionState)
            collector.cancel()
        }

    @Test
    fun `stop request remains available for proxy mode while Android lockdown is enabled`() =
        runTest {
            val serviceController = FakeServiceController()
            val viewModel =
                createViewModel(
                    serviceStateStore = FakeServiceStateStore(AppStatus.Running to Mode.Proxy),
                    serviceController = serviceController,
                    hardKillSwitchStateStore = FakeAndroidHardKillSwitchStateStore(),
                    initialize = false,
                )

            viewModel.onStopRequested()

            assertEquals(1, serviceController.stopCount)
        }

    @Test
    fun `home state exposes current approach summary`() =
        runTest {
            val settings =
                AppSettings
                    .newBuilder()
                    .setOnboardingComplete(true)
                    .setRipdpiMode("vpn")
                    .setDiagnosticsActiveProfileId("custom-profile")
                    .build()
            val strategyId =
                deriveBypassStrategySignature(
                    settings = settings,
                    routeGroup = null,
                    modeOverride = Mode.VPN,
                ).stableId()
            val diagnosticsTimelineSource =
                FakeMainDiagnosticsTimelineSource().apply {
                    approachStats.value =
                        listOf(
                            BypassApproachSummary(
                                approachId = BypassApproachId(BypassApproachKind.Strategy, strategyId),
                                displayName = "VPN Split",
                                secondaryLabel = "Strategy",
                                verificationState =
                                    com.poyka.ripdpi.diagnostics.strategy.BypassApproachVerificationState
                                        .EVALUATED_PARTIAL_SUCCESS,
                                validatedScanCount = 4,
                                validatedSuccessCount = 3,
                                validatedSuccessRate = 0.75f,
                                lastValidatedResult = "All probes passed",
                                usageCount = 5,
                                totalRuntimeDurationMs = 300_000L,
                                recentRuntimeHealth = BypassRuntimeHealthSummary(),
                                lastUsedAt = 10L,
                            ),
                        )
                }
            val viewModel =
                createViewModel(
                    appSettingsRepository = FakeAppSettingsRepository(settings),
                    diagnosticsTimelineSource = diagnosticsTimelineSource,
                    presentationDependencies =
                        TestPresentationDependencies(
                            stringResolver = ResourceStringResolver(),
                        ),
                )
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            advanceUntilIdle()

            val summary = viewModel.uiState.value.approachSummary

            assertTrue(summary?.facets.orEmpty().any { it.label == "Host learning" && it.value == "Off" })
            assertEquals("Partially successful", summary?.verification)
            assertEquals("75%", summary?.successRate)
            diagnosticsTimelineSource.approachStats.value =
                diagnosticsTimelineSource.approachStats.value.map {
                    it.copy(
                        approachId = BypassApproachId(BypassApproachKind.Profile, "custom-profile"),
                        displayName = "Autolearn on",
                    )
                }
            advanceUntilIdle()
            // A diagnostics profile never takes the strategy's place in the "Bypass strategy" panel.
            val profileBacked = viewModel.uiState.value.approachSummary
            assertEquals(summary?.title, profileBacked?.title)
            assertTrue(profileBacked?.facets.orEmpty().any { it.label == "Host learning" })
            collector.cancel()
        }

    @Test
    fun `home full analysis runs with no VPN consent`() =
        runTest {
            val compositeRunService = StubDiagnosticsHomeCompositeRunService()
            val viewModel =
                createViewModel(
                    homeDiagnosticsServices =
                        StatusDiagnosticsServices(
                            workflowService = StubDiagnosticsHomeWorkflowService(),
                            compositeRunService = compositeRunService,
                        ),
                    permissionStatusProvider =
                        FakePermissionStatusProvider(
                            PermissionSnapshot(vpnConsent = PermissionStatus.RequiresSystemPrompt),
                        ),
                )
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            advanceUntilIdle()

            viewModel.onRunHomeFullAnalysis()
            advanceUntilIdle()

            assertEquals(listOf("home-run"), compositeRunService.startedRunIds)
            assertTrue(viewModel.homeDiagnosticsUiState.value.analysisAction.busy)
            collector.cancel()
        }

    @Test
    fun `actionable home audit enables verified vpn and shares archive for selected session`() =
        runTest {
            val compositeRunService = StubDiagnosticsHomeCompositeRunService()
            val homeWorkflowService =
                StubDiagnosticsHomeWorkflowService().apply {
                    currentFingerprint = "fp-1"
                }
            val viewModel =
                createViewModel(
                    homeDiagnosticsServices =
                        StatusDiagnosticsServices(
                            workflowService = homeWorkflowService,
                            compositeRunService = compositeRunService,
                        ),
                    permissionStatusProvider = grantedPermissionStatusProvider(),
                )
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            advanceUntilIdle()

            viewModel.onRunHomeFullAnalysis()
            compositeRunService.completeRun(
                outcome =
                    homeCompositeOutcome(
                        runId = "home-run",
                        fingerprintHash = "fp-1",
                        actionable = true,
                        recommendedSessionId = "audit-session",
                        bundleSessionIds = listOf("audit-session", "default-session", "dpi-session"),
                    ),
            )
            advanceUntilIdle()

            assertTrue(viewModel.homeDiagnosticsUiState.value.verifiedVpnAction.enabled)
            assertNull(viewModel.homeDiagnosticsUiState.value.remediationLadder)
            assertEquals(
                "home-run",
                viewModel.homeDiagnosticsUiState.value.analysisSheet
                    ?.runId,
            )

            viewModel.effects.test {
                viewModel.onShareHomeAnalysis()

                val effect = awaitItem() as MainEffect.PrepareDiagnosticsExport
                val preparation = effect.preparation as DiagnosticsExportPreparation.Archive
                assertNull(preparation.request.requestedSessionId)
                assertEquals("home-run", preparation.request.homeRunId)
                assertEquals(listOf("audit-session", "default-session", "dpi-session"), preparation.request.sessionIds)
                assertEquals(DiagnosticsArchiveReason.SHARE_HOME_ANALYSIS, preparation.request.reason)
                assertEquals(
                    com.poyka.ripdpi.diagnostics.export.prepared.DiagnosticsExportPurpose.ShareArchive,
                    preparation.purpose,
                )
                cancelAndIgnoreRemainingEvents()
            }
            collector.cancel()
        }

    @Test
    fun `network change invalidates actionable home audit result`() =
        runTest {
            val compositeRunService = StubDiagnosticsHomeCompositeRunService()
            val serviceStateStore = FakeServiceStateStore()
            val homeWorkflowService =
                StubDiagnosticsHomeWorkflowService().apply {
                    currentFingerprint = "fp-1"
                }
            val viewModel =
                createViewModel(
                    homeDiagnosticsServices =
                        StatusDiagnosticsServices(
                            workflowService = homeWorkflowService,
                            compositeRunService = compositeRunService,
                        ),
                    serviceStateStore = serviceStateStore,
                    permissionStatusProvider = grantedPermissionStatusProvider(),
                )
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            advanceUntilIdle()

            viewModel.onRunHomeFullAnalysis()
            compositeRunService.completeRun(
                outcome =
                    homeCompositeOutcome(
                        runId = "home-run",
                        fingerprintHash = "fp-1",
                        actionable = true,
                        recommendedSessionId = "audit-session",
                    ),
            )
            advanceUntilIdle()
            assertTrue(viewModel.homeDiagnosticsUiState.value.verifiedVpnAction.enabled)

            homeWorkflowService.currentFingerprint = "fp-2"
            serviceStateStore.setStatus(AppStatus.Running, Mode.VPN)
            runCurrent()
            serviceStateStore.setStatus(AppStatus.Halted, Mode.VPN)
            advanceUntilIdle()

            assertFalse(viewModel.homeDiagnosticsUiState.value.verifiedVpnAction.enabled)
            assertTrue(
                viewModel.homeDiagnosticsUiState.value.latestAudit
                    ?.stale == true,
            )
            assertEquals(
                DiagnosticsRemediationActionKindUiModel.OPEN_DIAGNOSTICS,
                viewModel.homeDiagnosticsUiState.value.remediationLadder
                    ?.primaryAction
                    ?.kind,
            )
            collector.cancel()
        }

    @Test
    fun `command line mode exposes home remediation ladder to advanced settings`() =
        runTest {
            val settings =
                AppSettings
                    .newBuilder()
                    .setOnboardingComplete(true)
                    .setRipdpiMode("vpn")
                    .setEnableCmdSettings(true)
                    .build()
            val viewModel =
                createViewModel(
                    appSettingsRepository = FakeAppSettingsRepository(settings),
                    permissionStatusProvider = grantedPermissionStatusProvider(),
                )
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            advanceUntilIdle()

            val ladder = viewModel.homeDiagnosticsUiState.value.remediationLadder
            assertNotNull(ladder)
            assertEquals(
                DiagnosticsRemediationActionKindUiModel.OPEN_ADVANCED_SETTINGS,
                ladder?.primaryAction?.kind,
            )
            collector.cancel()
        }

    @Test
    fun `non actionable home audit exposes history remediation ladder`() =
        runTest {
            val compositeRunService = StubDiagnosticsHomeCompositeRunService()
            val homeWorkflowService =
                StubDiagnosticsHomeWorkflowService().apply {
                    currentFingerprint = "fp-1"
                }
            val viewModel =
                createViewModel(
                    homeDiagnosticsServices =
                        StatusDiagnosticsServices(
                            workflowService = homeWorkflowService,
                            compositeRunService = compositeRunService,
                        ),
                    permissionStatusProvider = grantedPermissionStatusProvider(),
                )
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            advanceUntilIdle()

            viewModel.onRunHomeFullAnalysis()
            compositeRunService.completeRun(
                outcome =
                    homeCompositeOutcome(
                        runId = "home-run",
                        fingerprintHash = "fp-1",
                        actionable = false,
                        recommendedSessionId = "audit-session",
                    ),
            )
            advanceUntilIdle()

            assertFalse(viewModel.homeDiagnosticsUiState.value.verifiedVpnAction.enabled)
            assertEquals(
                DiagnosticsRemediationActionKindUiModel.OPEN_HISTORY,
                viewModel.homeDiagnosticsUiState.value.remediationLadder
                    ?.primaryAction
                    ?.kind,
            )
            assertEquals(
                DiagnosticsRemediationActionKindUiModel.OPEN_HISTORY,
                viewModel.homeDiagnosticsUiState.value.analysisSheet
                    ?.remediationLadder
                    ?.primaryAction
                    ?.kind,
            )
            collector.cancel()
        }

    @Test
    fun `owned stack home remediation survives service restart on same network`() =
        runTest {
            val compositeRunService = StubDiagnosticsHomeCompositeRunService()
            val serviceStateStore = FakeServiceStateStore()
            val homeWorkflowService =
                StubDiagnosticsHomeWorkflowService().apply {
                    currentFingerprint = "fp-1"
                }
            val viewModel =
                createViewModel(
                    homeDiagnosticsServices =
                        StatusDiagnosticsServices(
                            workflowService = homeWorkflowService,
                            compositeRunService = compositeRunService,
                        ),
                    serviceStateStore = serviceStateStore,
                    permissionStatusProvider = grantedPermissionStatusProvider(),
                )
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            advanceUntilIdle()

            viewModel.onRunHomeFullAnalysis()
            compositeRunService.completeRun(
                outcome =
                    homeCompositeOutcome(
                        runId = "home-run",
                        fingerprintHash = "fp-1",
                        actionable = true,
                        recommendedSessionId = "audit-session",
                        directModeVerdict =
                            DirectModeVerdict(
                                result = DirectModeVerdictResult.OWNED_STACK_ONLY,
                                reasonCode = DirectModeReasonCode.OWNED_STACK_REQUIRED,
                                authority = "example.org:443",
                            ),
                    ),
            )
            advanceUntilIdle()

            assertEquals(
                DiagnosticsRemediationActionKindUiModel.OPEN_OWNED_STACK_BROWSER,
                viewModel.homeDiagnosticsUiState.value.remediationLadder
                    ?.primaryAction
                    ?.kind,
            )

            serviceStateStore.setStatus(AppStatus.Running, Mode.VPN)
            runCurrent()
            serviceStateStore.setStatus(AppStatus.Halted, Mode.VPN)
            runCurrent()
            serviceStateStore.setStatus(AppStatus.Running, Mode.VPN)
            runCurrent()

            assertFalse(
                viewModel.homeDiagnosticsUiState.value.latestAudit
                    ?.stale == true,
            )
            assertEquals(
                DiagnosticsRemediationActionKindUiModel.OPEN_OWNED_STACK_BROWSER,
                viewModel.homeDiagnosticsUiState.value.remediationLadder
                    ?.primaryAction
                    ?.kind,
            )
            assertEquals(
                "https://example.org:443/",
                viewModel.homeDiagnosticsUiState.value.remediationLadder
                    ?.primaryAction
                    ?.targetUrl,
            )
            serviceStateStore.setStatus(AppStatus.Halted, Mode.VPN)
            runCurrent()
            collector.cancel()
        }

    @Test
    fun `verified vpn explanation can be cancelled and retried`() =
        runTest {
            val compositeRunService = StubDiagnosticsHomeCompositeRunService()
            val serviceController = FakeServiceController()
            val provider =
                FakePermissionStatusProvider(
                    PermissionSnapshot(vpnConsent = PermissionStatus.RequiresSystemPrompt),
                )
            val homeWorkflowService =
                StubDiagnosticsHomeWorkflowService().apply {
                    currentFingerprint = "fp-1"
                }
            val viewModel =
                createViewModel(
                    homeDiagnosticsServices =
                        StatusDiagnosticsServices(
                            workflowService = homeWorkflowService,
                            compositeRunService = compositeRunService,
                        ),
                    serviceController = serviceController,
                    permissionStatusProvider = provider,
                )
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            advanceUntilIdle()

            viewModel.onRunHomeFullAnalysis()
            compositeRunService.completeRun(
                outcome =
                    homeCompositeOutcome(
                        runId = "home-run",
                        fingerprintHash = "fp-1",
                        actionable = true,
                        recommendedSessionId = "audit-session",
                    ),
            )
            advanceUntilIdle()

            viewModel.onStartVerifiedVpn()
            advanceUntilIdle()
            assertTrue(viewModel.vpnExplanationVisible.value)
            assertTrue(viewModel.homeDiagnosticsUiState.value.verifiedVpnAction.busy)

            viewModel.onVpnPermissionDismissed()
            advanceUntilIdle()
            assertFalse(viewModel.vpnExplanationVisible.value)
            assertFalse(viewModel.homeDiagnosticsUiState.value.verifiedVpnAction.busy)
            assertTrue(serviceController.startedModes.isEmpty())

            viewModel.onStartVerifiedVpn()
            advanceUntilIdle()
            viewModel.onVpnPermissionContinueRequested()
            provider.snapshot = provider.snapshot.copy(vpnConsent = PermissionStatus.Granted)
            viewModel.onPermissionResult(PermissionKind.VpnConsent, PermissionResult.Granted)
            advanceUntilIdle()

            assertEquals(listOf(Mode.VPN), serviceController.startedModes)
            collector.cancel()
        }

    @Test
    fun `applySavedStrategyConfig leaves halted service for next start`() =
        runTest {
            val serviceController = FakeServiceController()
            val viewModel =
                createViewModel(
                    serviceController = serviceController,
                    serviceStateStore = FakeServiceStateStore(AppStatus.Halted to Mode.VPN),
                    initialize = false,
                )

            val result = viewModel.applySavedStrategyConfig()
            runCurrent()

            assertEquals(StrategyConfigApplyResult.NextSession, result)
            assertEquals(0, serviceController.stopCount)
            assertTrue(serviceController.startedModes.isEmpty())
        }

    @Test
    fun `applySavedStrategyConfig restarts active service after halt`() =
        runTest {
            val serviceStateStore = FakeServiceStateStore(AppStatus.Running to Mode.VPN)
            val serviceController = FakeServiceController()
            val viewModel =
                createViewModel(
                    serviceController = serviceController,
                    serviceStateStore = serviceStateStore,
                    initialize = false,
                )

            val result = viewModel.applySavedStrategyConfig()
            runCurrent()

            assertEquals(StrategyConfigApplyResult.RestartingActiveService, result)
            assertEquals(1, serviceController.stopCount)
            assertTrue(serviceController.startedModes.isEmpty())
            assertEquals(StrategyConfigApplyResult.RestartAlreadyPending, viewModel.applySavedStrategyConfig())

            serviceStateStore.setStatus(AppStatus.Halted, Mode.VPN)
            runCurrent()

            assertEquals(listOf(Mode.VPN), serviceController.startedModes)
        }

    @Test
    fun `startup theme observes saved and changed haptics without starting a service`() =
        runTest {
            val repository =
                FakeAppSettingsRepository(
                    com.poyka.ripdpi.data.AppSettingsSerializer.defaultValue
                        .toBuilder()
                        .setHapticFeedbackDisabled(true)
                        .build(),
                )
            val controller = FakeServiceController()
            val viewModel =
                createViewModel(
                    appSettingsRepository = repository,
                    serviceController = controller,
                    initialize = false,
                )
            val collector = backgroundScope.launch { viewModel.startupState.collect {} }
            runCurrent()
            assertTrue(viewModel.startupState.value.hapticFeedbackDisabled)

            repository.update { setHapticFeedbackDisabled(false) }
            runCurrent()
            assertFalse(viewModel.startupState.value.hapticFeedbackDisabled)
            assertFalse(viewModel.startupState.value.dynamicColor)

            repository.update { setDynamicColorEnabled(true) }
            runCurrent()
            assertTrue(viewModel.startupState.value.dynamicColor)
            assertTrue(controller.startedModes.isEmpty())
            collector.cancel()
        }

    private fun serviceDependencies(
        serviceStateStore: FakeServiceStateStore,
        serviceController: FakeServiceController,
        hardKillSwitchStateStore: FakeAndroidHardKillSwitchStateStore,
    ) = MainServiceDependencies(
        externalProviders = NoExternalProviders,
        appliedConfigurationSource = FakeAppliedRuntimeConfigurationSource(),
        reconnectCoordinator = FakeRunningServiceReconnect(serviceController, serviceStateStore),
        recentWarningTracker = RecentWarningTracker(now = { 0L }),
        serviceStateStore = serviceStateStore,
        serviceController = serviceController,
        trafficStatsReader = FakeTrafficStatsReader(),
        hardKillSwitchStateStore = hardKillSwitchStateStore,
    )

    private fun createViewModel(
        appSettingsRepository: FakeAppSettingsRepository = onboardedVpnSettingsRepository(),
        serviceStateStore: FakeServiceStateStore = FakeServiceStateStore(),
        serviceController: FakeServiceController = FakeServiceController(),
        hardKillSwitchStateStore: FakeAndroidHardKillSwitchStateStore = FakeAndroidHardKillSwitchStateStore(),
        permissionStatusProvider: FakePermissionStatusProvider = FakePermissionStatusProvider(),
        diagnosticsTimelineSource: FakeMainDiagnosticsTimelineSource = FakeMainDiagnosticsTimelineSource(),
        diagnosticsScanController: StubDiagnosticsScanController = StubDiagnosticsScanController(),
        networkPathValidationSource: FakeNetworkPathValidationSource = FakeNetworkPathValidationSource(),
        hostPackCatalogUiStateStore: HostPackCatalogUiStateStore = HostPackCatalogUiStateStore(),
        strategyPackStateStore: InMemoryStrategyPackStateStore = InMemoryStrategyPackStateStore(),
        homeDiagnosticsServices: StatusDiagnosticsServices = stubHomeDiagnosticsServices(),
        presentationDependencies: TestPresentationDependencies = TestPresentationDependencies(),
        initialize: Boolean = true,
    ): MainViewModel {
        val crashReportReader = CrashReportReader(File(System.getProperty("java.io.tmpdir"), CrashDirName))
        return MainViewModel(
            appSettingsRepository = appSettingsRepository,
            mainServiceDependencies =
                serviceDependencies(serviceStateStore, serviceController, hardKillSwitchStateStore),
            mainPermissionDependencies =
                MainPermissionDependencies(
                    permissionPlatformBridge = FakePermissionPlatformBridge(),
                    permissionStatusProvider = permissionStatusProvider,
                    permissionCoordinator = PermissionCoordinator(),
                ),
            mainDiagnosticsDependencies =
                MainDiagnosticsDependencies(
                    diagnosticsTimelineSource = diagnosticsTimelineSource,
                    diagnosticsScanController = diagnosticsScanController,
                    homeDiagnosticsServices = homeDiagnosticsServices,
                    latestDirectModeOutcomeStore = FakeLatestDirectModeOutcomeStore(),
                    networkPathValidationSource = networkPathValidationSource,
                    networkHandoverMonitor = SilentNetworkHandoverMonitor(),
                ),
            mainControlPlaneDependencies =
                MainControlPlaneDependencies(
                    hostPackCatalogUiStateStore = hostPackCatalogUiStateStore,
                    hostPackCatalogUiStateCoordinator =
                        com.poyka.ripdpi.ui.feature.settings.hosts.HostPackCatalogUiStateCoordinator(
                            repository =
                                object : com.poyka.ripdpi.hosts.HostPackCatalogRepository {
                                    override suspend fun loadSnapshot(): com.poyka.ripdpi.hosts
                                        .HostPackCatalogLoadResult =
                                        com.poyka.ripdpi.hosts.HostPackCatalogLoadResult(
                                            snapshot =
                                                com.poyka.ripdpi.data
                                                    .HostPackCatalogSnapshot(),
                                        )

                                    override suspend fun refreshSnapshot(): com.poyka.ripdpi.data
                                        .HostPackCatalogSnapshot =
                                        com.poyka.ripdpi.data
                                            .HostPackCatalogSnapshot()
                                },
                            clock =
                                com.poyka.ripdpi.hosts
                                    .HostPackCatalogClock { 0L },
                            stateStore = hostPackCatalogUiStateStore,
                        ),
                    strategyPackStateStore = strategyPackStateStore,
                    proxyGroupRepository = TestEmptyProxyGroupRepository,
                    subscriptionExpiryClock =
                        com.poyka.ripdpi.subscription
                            .SubscriptionExpiryClock { 0L },
                    clock = SystemAppClock,
                ),
            mainLifecycleDependencies =
                MainLifecycleDependencies(
                    appLockLifecycleCoordinator =
                        MainAppLockLifecycleCoordinator(
                            com.poyka.ripdpi.security
                                .AppLockLifecycleObserver(RuntimeEnvironment.getApplication(), clock = SystemAppClock),
                        ),
                    startupSideEffectsCoordinator =
                        MainStartupSideEffectsCoordinator(
                            appSettingsRepository = appSettingsRepository,
                            crashReportReader = crashReportReader,
                        ),
                    settingsDismissCoordinator =
                        MainSettingsDismissCoordinator(
                            appSettingsRepository = appSettingsRepository,
                        ),
                    crashReportCoordinator =
                        MainCrashReportCoordinator(
                            crashReportReader = crashReportReader,
                        ),
                    appStartupReadiness = presentationDependencies.appStartupReadiness,
                ),
            stringResolver = presentationDependencies.stringResolver,
            activeTransportProvider = java.util.Optional.empty(),
            pcapCaptureRuntimeController = null,
            savedStateHandle = SavedStateHandle(),
        ).also { viewModel ->
            if (initialize) {
                viewModel.initialize()
            }
        }
    }

    private data class TestPresentationDependencies(
        val appStartupReadiness: AppStartupReadiness = ReadyAppStartupReadiness,
        val stringResolver: com.poyka.ripdpi.platform.StringResolver = FakeStringResolver(),
    )

    private fun grantedPermissionStatusProvider(): FakePermissionStatusProvider =
        FakePermissionStatusProvider(
            snapshot =
                PermissionSnapshot(
                    vpnConsent = PermissionStatus.Granted,
                    alwaysOnVpn = PermissionStatus.Granted,
                    vpnLockdown = PermissionStatus.Granted,
                    notifications = PermissionStatus.Granted,
                    batteryOptimization = PermissionStatus.Granted,
                ),
        )

    @Suppress("UnusedPrivateMember")
    private fun completedSession(
        id: String,
        summary: String = "Completed",
        pathMode: ScanPathMode = ScanPathMode.RAW_PATH,
    ): DiagnosticScanSession =
        DiagnosticScanSession(
            id = id,
            profileId = "automatic-audit",
            pathMode = pathMode.name,
            serviceMode = "VPN",
            status = "completed",
            summary = summary,
            startedAt = 10L,
            finishedAt = 20L,
        )

    private fun homeCompositeOutcome(
        runId: String,
        fingerprintHash: String,
        actionable: Boolean,
        recommendedSessionId: String,
        bundleSessionIds: List<String> = listOf("audit-session"),
        directModeVerdict: DirectModeVerdict? = null,
    ): DiagnosticsHomeCompositeOutcome =
        DiagnosticsHomeCompositeOutcome(
            runId = runId,
            fingerprintHash = fingerprintHash,
            actionable = actionable,
            headline = "Analysis complete and settings applied",
            summary = "Working TCP and QUIC winners found.",
            recommendationSummary = "TCP split + QUIC fake",
            confidenceSummary = "Confidence high",
            coverageSummary = "Coverage 92%",
            appliedSettings = listOf(DiagnosticsAppliedSetting("TCP/TLS lane", "Split")),
            recommendedSessionId = recommendedSessionId,
            directModeVerdict = directModeVerdict,
            stageSummaries =
                listOf(
                    DiagnosticsHomeCompositeStageSummary(
                        stageKey = "automatic_audit",
                        stageLabel = "Automatic audit",
                        profileId = "automatic-audit",
                        pathMode = ScanPathMode.RAW_PATH,
                        sessionId = recommendedSessionId,
                        status = DiagnosticsHomeCompositeStageStatus.COMPLETED,
                        headline = "Audit complete",
                        summary = "Winning settings applied.",
                        recommendationContributor = actionable,
                    ),
                    DiagnosticsHomeCompositeStageSummary(
                        stageKey = "default_connectivity",
                        stageLabel = "Default diagnostics",
                        profileId = "default",
                        pathMode = ScanPathMode.RAW_PATH,
                        sessionId = bundleSessionIds.getOrNull(1),
                        status = DiagnosticsHomeCompositeStageStatus.COMPLETED,
                        headline = "Default diagnostics complete",
                        summary = "Baseline connectivity checks passed.",
                    ),
                    DiagnosticsHomeCompositeStageSummary(
                        stageKey = "dpi_full",
                        stageLabel = "DPI detector full",
                        profileId = "ru-dpi-full",
                        pathMode = ScanPathMode.RAW_PATH,
                        sessionId = bundleSessionIds.getOrNull(2),
                        status = DiagnosticsHomeCompositeStageStatus.FAILED,
                        headline = "DPI detector full partial failure",
                        summary = "Some extended checks were unavailable.",
                    ),
                ),
            completedStageCount = 2,
            failedStageCount = 1,
            skippedStageCount = 0,
            bundleSessionIds = bundleSessionIds,
        )
}

private class FakeMainDiagnosticsTimelineSource : com.poyka.ripdpi.diagnostics.DiagnosticsTimelineSource {
    override val activeScanProgress =
        kotlinx.coroutines.flow.MutableStateFlow<com.poyka.ripdpi.diagnostics.model.ScanProgress?>(null)
    override val activeConnectionSession =
        kotlinx.coroutines.flow.MutableStateFlow<com.poyka.ripdpi.diagnostics.domain.DiagnosticConnectionSession?>(null)
    override val profiles =
        kotlinx.coroutines.flow.MutableStateFlow(emptyList<com.poyka.ripdpi.diagnostics.domain.DiagnosticProfile>())
    override val sessions =
        kotlinx.coroutines.flow.MutableStateFlow(emptyList<com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession>())
    override val approachStats =
        kotlinx.coroutines.flow.MutableStateFlow(
            listOf(
                BypassApproachSummary(
                    approachId = BypassApproachId(BypassApproachKind.Strategy, "strategy-a"),
                    displayName = "VPN Split",
                    secondaryLabel = "Strategy",
                    verificationState = BypassApproachVerificationState.CONFIRMED_WORKING,
                    validatedScanCount = 2,
                    validatedSuccessCount = 2,
                    validatedSuccessRate = 1f,
                    lastValidatedResult = "All probes passed",
                    usageCount = 3,
                    totalRuntimeDurationMs = 120_000L,
                    recentRuntimeHealth = BypassRuntimeHealthSummary(),
                    lastUsedAt = 1L,
                ),
            ),
        )
    override val snapshots =
        kotlinx.coroutines.flow.MutableStateFlow(
            emptyList<com.poyka.ripdpi.diagnostics.domain.DiagnosticNetworkSnapshot>(),
        )
    override val contexts =
        kotlinx.coroutines.flow.MutableStateFlow(
            emptyList<com.poyka.ripdpi.diagnostics.domain.DiagnosticContextSnapshot>(),
        )
    override val telemetry =
        kotlinx.coroutines.flow.MutableStateFlow(
            emptyList<com.poyka.ripdpi.diagnostics.domain.DiagnosticTelemetrySample>(),
        )
    override val nativeEvents =
        kotlinx.coroutines.flow.MutableStateFlow(emptyList<com.poyka.ripdpi.diagnostics.domain.DiagnosticEvent>())
    override val liveSnapshots =
        kotlinx.coroutines.flow.MutableStateFlow(
            emptyList<com.poyka.ripdpi.diagnostics.domain.DiagnosticNetworkSnapshot>(),
        )
    override val liveContexts =
        kotlinx.coroutines.flow.MutableStateFlow(
            emptyList<com.poyka.ripdpi.diagnostics.domain.DiagnosticContextSnapshot>(),
        )
    override val liveTelemetry =
        kotlinx.coroutines.flow.MutableStateFlow(
            emptyList<com.poyka.ripdpi.diagnostics.domain.DiagnosticTelemetrySample>(),
        )
    override val liveNativeEvents =
        kotlinx.coroutines.flow.MutableStateFlow(emptyList<com.poyka.ripdpi.diagnostics.domain.DiagnosticEvent>())
    override val exports =
        kotlinx.coroutines.flow.MutableStateFlow(
            emptyList<com.poyka.ripdpi.diagnostics.domain.DiagnosticExportRecord>(),
        )
}

/** Default settings for [MainViewModelTest]: onboarding done, VPN mode selected. */
private fun onboardedVpnSettingsRepository(): FakeAppSettingsRepository =
    FakeAppSettingsRepository(
        initialSettings =
            AppSettings
                .newBuilder()
                .setOnboardingComplete(true)
                .setRipdpiMode("vpn")
                .build(),
    )

private const val CrashDirName = "ripdpi-test-crash-reports"

/** Stubbed home diagnostics wiring shared by every [MainViewModelTest] case. */
private fun stubHomeDiagnosticsServices(): StatusDiagnosticsServices =
    StatusDiagnosticsServices(
        workflowService = StubDiagnosticsHomeWorkflowService(),
        compositeRunService = StubDiagnosticsHomeCompositeRunService(),
    )
