package com.poyka.ripdpi.testing

import android.content.Intent
import androidx.appcompat.app.AppCompatActivity
import com.poyka.ripdpi.activities.MainActivityHost
import com.poyka.ripdpi.activities.MainActivityHostCommand
import com.poyka.ripdpi.core.RipDpiProxyFactory
import com.poyka.ripdpi.core.RipDpiProxyRuntime
import com.poyka.ripdpi.core.Tun2SocksBridge
import com.poyka.ripdpi.core.Tun2SocksBridgeFactory
import com.poyka.ripdpi.core.Tun2SocksConfig
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.OrderedServiceStateStore
import com.poyka.ripdpi.data.ServiceEvent
import com.poyka.ripdpi.data.ServiceHistoryEvent
import com.poyka.ripdpi.data.ServiceTelemetrySnapshot
import com.poyka.ripdpi.data.TunnelStats
import com.poyka.ripdpi.data.network.NativeNetworkSnapshot
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.Sender
import com.poyka.ripdpi.diagnostics.DiagnosticsActiveConnectionPolicySource
import com.poyka.ripdpi.diagnostics.DiagnosticsBootstrapper
import com.poyka.ripdpi.diagnostics.DiagnosticsDetailLoader
import com.poyka.ripdpi.diagnostics.DiagnosticsHistorySource
import com.poyka.ripdpi.diagnostics.DiagnosticsHomeCompositeRunService
import com.poyka.ripdpi.diagnostics.DiagnosticsHomeWorkflowService
import com.poyka.ripdpi.diagnostics.DiagnosticsRememberedPolicySource
import com.poyka.ripdpi.diagnostics.DiagnosticsResolverActions
import com.poyka.ripdpi.diagnostics.DiagnosticsScanController
import com.poyka.ripdpi.diagnostics.DiagnosticsTimelineSource
import com.poyka.ripdpi.diagnostics.domain.DiagnosticActiveConnectionPolicy
import com.poyka.ripdpi.diagnostics.domain.DiagnosticConnectionDetail
import com.poyka.ripdpi.diagnostics.domain.DiagnosticConnectionSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticContextSnapshot
import com.poyka.ripdpi.diagnostics.domain.DiagnosticEvent
import com.poyka.ripdpi.diagnostics.domain.DiagnosticExportRecord
import com.poyka.ripdpi.diagnostics.domain.DiagnosticNetworkSnapshot
import com.poyka.ripdpi.diagnostics.domain.DiagnosticProfile
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticTelemetrySample
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsRememberedPolicy
import com.poyka.ripdpi.diagnostics.evidence.runtime.exit.LastExitInspector
import com.poyka.ripdpi.diagnostics.evidence.runtime.memory.MemoryProfilingRegistrar
import com.poyka.ripdpi.diagnostics.evidence.runtime.memory.NativeMemoryProbe
import com.poyka.ripdpi.diagnostics.evidence.runtime.memory.NativeMemorySample
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeAuditOutcome
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeOutcome
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeProgress
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeRunStarted
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeRunStatus
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeVerificationOutcome
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachSummary
import com.poyka.ripdpi.platform.LauncherIconController
import com.poyka.ripdpi.platform.PermissionPlatformBridge
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.platform.permissions.PermissionSnapshot
import com.poyka.ripdpi.platform.permissions.PermissionStatusProvider
import com.poyka.ripdpi.platform.permissions.RuntimePermissionDecision
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartPreflightResult
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartRejectionReason
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartResult
import com.poyka.ripdpi.service.lifecycle.controller.StartupFallbackController
import com.poyka.ripdpi.service.lifecycle.controller.StartupFallbackDispatchResult
import com.poyka.ripdpi.service.lifecycle.controller.StartupFallbackLease
import com.poyka.ripdpi.service.lifecycle.controller.VpnTransportActivationController
import com.poyka.ripdpi.service.relay.model.TransportFailoverTarget
import com.poyka.ripdpi.service.routing.app.VpnAppRoutingPlan
import com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectDispatch
import com.poyka.ripdpi.service.runtime.session.VpnTunnelBuilderHost
import com.poyka.ripdpi.service.runtime.vpn.tunnel.VpnTunnelSessionProvider
import com.poyka.ripdpi.service.session.config.EnginePlatformCapabilities
import com.poyka.ripdpi.service.session.config.HostAutolearnStoreController
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelNetworkParameters
import com.poyka.ripdpi.service.vpn.tunnel.VpnTunnelSession
import com.poyka.ripdpi.ui.screens.status.MainViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class FakeInstrumentedAppSettingsRepository(
    initialSettings: AppSettings,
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

class RecordingInstrumentedServiceController :
    com.poyka.ripdpi.services.TestSynchronousServiceController(),
    StartupFallbackController,
    VpnTransportActivationController,
    RunningReconnectDispatch {
    val startedModes = CopyOnWriteArrayList<Mode>()
    val transportStarts = CopyOnWriteArrayList<Pair<Long, TransportFailoverTarget>>()
    var preflightRejection: ServiceStartRejectionReason? = null
    var stopCount: Int = 0
        private set

    override fun recordStart(
        mode: Mode,
        receipt: com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt?,
    ): ServiceStartResult {
        startedModes += mode
        return receipt?.let(ServiceStartResult::Accepted) ?: ServiceStartResult.MaintenanceAccepted(mode)
    }

    override fun recordStop() {
        stopCount += 1
    }

    override fun preflight(mode: Mode): ServiceStartPreflightResult =
        preflightRejection?.let(ServiceStartPreflightResult::Rejected) ?: ServiceStartPreflightResult.Allowed

    override fun stopIfCurrent(lease: com.poyka.ripdpi.service.lifecycle.controller.ServiceDispatchLease): Boolean {
        if (!intentArbiter.isCurrent(lease)) return false
        recordStop()
        return true
    }

    override fun startIfCurrent(
        mode: Mode,
        lease: com.poyka.ripdpi.service.lifecycle.controller.ServiceDispatchLease,
    ): ServiceStartResult? {
        if (!intentArbiter.isCurrent(lease)) return null
        val receipt =
            lease.durable as? com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt
                ?: return ServiceStartResult.Rejected(mode, ServiceStartRejectionReason.Superseded)
        if (receipt.mode != mode) return ServiceStartResult.Rejected(mode, ServiceStartRejectionReason.Superseded)
        val preflight = preflight(mode)
        if (preflight is ServiceStartPreflightResult.Rejected) {
            return ServiceStartResult.Rejected(mode, preflight.reason)
        }
        return recordStart(mode, receipt)
    }

    override fun captureStartupFallbackLease(): StartupFallbackLease =
        RecordingStartupFallbackLease(
            intentArbiter.captureExplicitUserIntentGeneration(),
            testAuthority.snapshotAuthority(),
        )

    override suspend fun startVpnForStartupFallback(lease: StartupFallbackLease): StartupFallbackDispatchResult {
        val captured = lease as? RecordingStartupFallbackLease ?: return StartupFallbackDispatchResult.Superseded
        val receipt =
            intentArbiter.runIfExplicitUserIntentCurrent(captured.generation) {
                testAuthority.authorizeStartupFallback(captured.snapshot)
            } ?: return StartupFallbackDispatchResult.Superseded
        val result = startPrepared(Mode.VPN, receipt)
        return StartupFallbackDispatchResult.Dispatched(result, captureStartupFallbackLease())
    }

    override fun startVpnTransport(
        requestId: Long,
        expectedTarget: TransportFailoverTarget,
        receipt: com.poyka.ripdpi.data.runtime.state.DurableCommandReceipt,
    ): ServiceStartResult {
        val activation =
            when (receipt) {
                is com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt -> {
                    receipt
                }

                is com.poyka.ripdpi.data.runtime.state.ProfileActivationReceipt -> {
                    testAuthority.bindProfileActivation(
                        receipt,
                        Mode.VPN,
                    )
                }

                else -> {
                    null
                }
            } ?: return ServiceStartResult.Rejected(Mode.VPN, ServiceStartRejectionReason.Superseded)
        if (activation.mode != Mode.VPN) {
            return ServiceStartResult.Rejected(Mode.VPN, ServiceStartRejectionReason.Superseded)
        }
        val lease =
            intentArbiter.dispatchExplicit(activation)
                ?: return ServiceStartResult.Rejected(Mode.VPN, ServiceStartRejectionReason.Superseded)
        if (!intentArbiter.isCurrent(lease)) {
            return ServiceStartResult.Rejected(Mode.VPN, ServiceStartRejectionReason.Superseded)
        }
        val preflight = preflight(Mode.VPN)
        if (preflight is ServiceStartPreflightResult.Rejected) {
            return ServiceStartResult.Rejected(Mode.VPN, preflight.reason)
        }
        transportStarts += requestId to expectedTarget
        return recordStart(Mode.VPN, activation)
    }

    private data class RecordingStartupFallbackLease(
        val generation: Long,
        val snapshot: com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot,
    ) : StartupFallbackLease
}

class MutablePermissionStatusProvider(
    @Volatile
    var snapshot: PermissionSnapshot = PermissionSnapshot(),
) : PermissionStatusProvider {
    override fun currentSnapshot(): PermissionSnapshot = snapshot
}

class FakeInstrumentedPermissionPlatformBridge(
    var vpnPermissionIntent: Intent? = Intent("fake.vpn.permission"),
    var appSettingsIntent: Intent = Intent("fake.app.settings"),
    var vpnSettingsIntent: Intent = Intent("fake.vpn.settings"),
    var batteryOptimizationIntent: Intent = Intent("fake.battery.optimization"),
) : PermissionPlatformBridge {
    override fun prepareVpnPermissionIntent(): Intent? = vpnPermissionIntent

    override fun createAppSettingsIntent(): Intent = appSettingsIntent

    override fun createVpnSettingsIntent(): Intent = vpnSettingsIntent

    override fun createBatteryOptimizationIntent(): Intent = batteryOptimizationIntent
}

class FakeInstrumentedStringResolver : StringResolver {
    override fun getQuantityString(
        resId: Int,
        quantity: Int,
        vararg formatArgs: Any,
    ): String =
        androidx.test.platform.app.InstrumentationRegistry
            .getInstrumentation()
            .targetContext
            .resources
            .getQuantityString(resId, quantity, *formatArgs)

    override fun getString(
        resId: Int,
        vararg formatArgs: Any,
    ): String =
        buildString {
            append(resId)
            if (formatArgs.isNotEmpty()) {
                append(':')
                append(formatArgs.joinToString(","))
            }
        }
}

class FakeInstrumentedLauncherIconController : LauncherIconController {
    override fun applySelection(
        iconKey: String,
        iconStyle: String,
    ) = Unit
}

class FakeInstrumentedHostAutolearnStoreController : HostAutolearnStoreController {
    override fun hasStore(): Boolean = false

    override fun clearStore(): Boolean = false

    override fun markErasePending(): Boolean = true

    override fun applyPendingErase(): Boolean = true
}

class FakeInstrumentedEnginePlatformCapabilities : EnginePlatformCapabilities {
    override fun seqovlSupported(): Boolean = false
}

internal class RecordingMainActivityHost : MainActivityHost {
    internal val commands = CopyOnWriteArrayList<MainActivityHostCommand>()
    private var viewModel: MainViewModel? = null

    override fun register(
        activity: AppCompatActivity,
        viewModel: MainViewModel,
        exportPreview: com.poyka.ripdpi.activities.ExportPreviewViewModel,
    ) {
        this.viewModel = viewModel
    }

    override fun handle(command: MainActivityHostCommand) {
        commands += command
    }

    fun clear() {
        commands.clear()
    }

    fun dispatchNotificationPermissionResult(
        granted: Boolean,
        shouldShowRationale: Boolean,
    ) {
        viewModel?.onPermissionResult(
            kind = com.poyka.ripdpi.platform.permissions.PermissionKind.Notifications,
            result =
                RuntimePermissionDecision.classify(
                    granted = granted,
                    showedRationaleBefore = !shouldShowRationale,
                    shouldShowRationale = shouldShowRationale,
                ),
        )
    }

    fun dispatchVpnConsentResult(granted: Boolean) {
        viewModel?.onPermissionResult(
            kind = com.poyka.ripdpi.platform.permissions.PermissionKind.VpnConsent,
            result =
                if (granted) {
                    com.poyka.ripdpi.platform.permissions.PermissionResult.Granted
                } else {
                    com.poyka.ripdpi.platform.permissions.PermissionResult.Denied
                },
        )
    }

    fun dispatchBatteryOptimizationResult() {
        viewModel?.onPermissionResult(
            kind = com.poyka.ripdpi.platform.permissions.PermissionKind.BatteryOptimization,
            result = com.poyka.ripdpi.platform.permissions.PermissionResult.ReturnedFromSettings,
        )
    }
}

class StubInstrumentedDiagnosticsBootstrapper : DiagnosticsBootstrapper {
    override suspend fun initialize() = Unit
}

class StubInstrumentedLastExitInspector : LastExitInspector {
    override suspend fun recordRecentProcessExits() = Unit
}

class StubInstrumentedMemoryProfilingRegistrar : MemoryProfilingRegistrar {
    override fun register() = Unit
}

class StubInstrumentedNativeMemoryProbe : NativeMemoryProbe {
    override fun sample() = NativeMemorySample(nativeHeapBytes = 0L, processRssBytes = 0L)
}

class StubInstrumentedDiagnosticsTimelineSource : DiagnosticsTimelineSource {
    override val activeScanProgress = MutableStateFlow<com.poyka.ripdpi.diagnostics.model.ScanProgress?>(null)
    override val activeConnectionSession =
        MutableStateFlow<com.poyka.ripdpi.diagnostics.domain.DiagnosticConnectionSession?>(null)
    override val profiles = MutableStateFlow(emptyList<DiagnosticProfile>())
    override val sessions = MutableStateFlow(emptyList<DiagnosticScanSession>())
    override val approachStats = MutableStateFlow(emptyList<BypassApproachSummary>())
    override val snapshots = MutableStateFlow(emptyList<DiagnosticNetworkSnapshot>())
    override val contexts = MutableStateFlow(emptyList<DiagnosticContextSnapshot>())
    override val telemetry = MutableStateFlow(emptyList<DiagnosticTelemetrySample>())
    override val nativeEvents = MutableStateFlow(emptyList<DiagnosticEvent>())
    override val liveSnapshots = MutableStateFlow(emptyList<DiagnosticNetworkSnapshot>())
    override val liveContexts = MutableStateFlow(emptyList<DiagnosticContextSnapshot>())
    override val liveTelemetry = MutableStateFlow(emptyList<DiagnosticTelemetrySample>())
    override val liveNativeEvents = MutableStateFlow(emptyList<DiagnosticEvent>())
    override val exports = MutableStateFlow(emptyList<DiagnosticExportRecord>())
}

class StubInstrumentedDiagnosticsScanController : DiagnosticsScanController {
    override val hiddenAutomaticProbeActive: StateFlow<Boolean> = MutableStateFlow(false)

    override suspend fun startScan(
        pathMode: com.poyka.ripdpi.diagnostics.model.ScanPathMode,
        selectedProfileId: String?,
        skipActiveScanCheck: Boolean,
        allowSensitiveProfileStart: Boolean,
        scanDeadlineMs: Long?,
        maxCandidates: Int?,
        targetOverrides: com.poyka.ripdpi.diagnostics.DiagnosticsScanTargetOverrides?,
    ): com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsManualScanStartResult =
        com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsManualScanStartResult
            .Started("session")

    override suspend fun resolveHiddenProbeConflict(
        requestId: String,
        action: com.poyka.ripdpi.diagnostics.model.scan.HiddenProbeConflictAction,
    ): com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsManualScanResolution =
        com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsManualScanResolution
            .Started("session")

    override suspend fun cancelActiveScan() = Unit

    override suspend fun setActiveProfile(profileId: String) = Unit
}

class StubInstrumentedDiagnosticsDetailLoader : DiagnosticsDetailLoader {
    override suspend fun loadSessionDetail(
        sessionId: String,
    ): com.poyka.ripdpi.diagnostics.queries.DiagnosticSessionDetail {
        error("unused")
    }

    override suspend fun loadApproachDetail(
        kind: com.poyka.ripdpi.diagnostics.strategy.BypassApproachKind,
        id: String,
    ): com.poyka.ripdpi.diagnostics.strategy.BypassApproachDetail {
        error("unused")
    }
}

class StubInstrumentedDiagnosticsResolverActions : DiagnosticsResolverActions {
    override suspend fun keepResolverRecommendationForSession(sessionId: String) = false

    override suspend fun saveResolverRecommendation(sessionId: String) = false
}

class StubInstrumentedDiagnosticsHistorySource : DiagnosticsHistorySource {
    override fun observeConnectionSessions(
        limit: Int,
        beforeTime: Long?,
        beforeId: String?,
    ): Flow<List<DiagnosticConnectionSession>> = MutableStateFlow(emptyList())

    override fun observeDiagnosticsSessions(
        limit: Int,
        beforeTime: Long?,
        beforeId: String?,
    ): Flow<List<DiagnosticScanSession>> = MutableStateFlow(emptyList())

    override fun observeLatestStrategyTest(): Flow<DiagnosticScanSession?> = MutableStateFlow(null)

    override fun observeNativeEvents(
        limit: Int,
        beforeTime: Long?,
        beforeId: String?,
    ): Flow<List<DiagnosticEvent>> = MutableStateFlow(emptyList())

    override suspend fun loadConnectionDetail(sessionId: String): DiagnosticConnectionDetail? = null
}

class StubInstrumentedDiagnosticsRememberedPolicySource : DiagnosticsRememberedPolicySource {
    override fun observePolicies(limit: Int): Flow<List<DiagnosticsRememberedPolicy>> = MutableStateFlow(emptyList())

    override suspend fun deletePolicy(policy: DiagnosticsRememberedPolicy) = Unit

    override suspend fun clearAll() = Unit
}

class StubInstrumentedDiagnosticsActiveConnectionPolicySource : DiagnosticsActiveConnectionPolicySource {
    override val activePolicies: StateFlow<Map<Mode, DiagnosticActiveConnectionPolicy>> =
        MutableStateFlow(emptyMap())
}

class FakeInstrumentedServiceStateStore(
    initialStatus: Pair<AppStatus, Mode> = AppStatus.Halted to Mode.VPN,
) : OrderedServiceStateStore {
    private val statusState = MutableStateFlow(initialStatus)
    private val eventFlow = MutableSharedFlow<ServiceEvent>(extraBufferCapacity = 1)
    private val historyEventStream = Channel<ServiceHistoryEvent>(capacity = Channel.UNLIMITED)
    private val telemetryState = MutableStateFlow(ServiceTelemetrySnapshot())

    override val status: StateFlow<Pair<AppStatus, Mode>> = statusState.asStateFlow()
    override val events: SharedFlow<ServiceEvent> = eventFlow.asSharedFlow()
    override val historyEvents: Flow<ServiceHistoryEvent> = historyEventStream.receiveAsFlow()
    override val telemetry: StateFlow<ServiceTelemetrySnapshot> = telemetryState.asStateFlow()

    init {
        publishHistory(ServiceHistoryEvent.StatusChanged(initialStatus.first, initialStatus.second))
    }

    override fun setStatus(
        status: AppStatus,
        mode: Mode,
    ) {
        val previousStatus = statusState.value
        val nextStatus = status to mode
        statusState.value = nextStatus
        if (previousStatus != nextStatus) {
            publishHistory(ServiceHistoryEvent.StatusChanged(status, mode))
        }
    }

    override fun emitFailed(
        sender: Sender,
        reason: FailureReason,
    ) {
        val (status, mode) = statusState.value
        val event = ServiceEvent.Failed(sender, reason, status, mode)
        eventFlow.tryEmit(event)
        publishHistory(ServiceHistoryEvent.Failed(event))
    }

    override fun updateTelemetry(snapshot: ServiceTelemetrySnapshot) {
        telemetryState.value = snapshot
    }

    private fun publishHistory(event: ServiceHistoryEvent) {
        check(historyEventStream.trySend(event).isSuccess) { "Service history event stream is unavailable" }
    }
}

class StubInstrumentedRipDpiProxyRuntime : RipDpiProxyRuntime {
    override suspend fun startProxy(preferences: com.poyka.ripdpi.core.RipDpiProxyPreferences): Int = 0

    override suspend fun awaitReady(timeoutMillis: Long) = Unit

    override suspend fun stopProxy() = Unit

    override suspend fun pollTelemetry(): NativeRuntimeSnapshot = NativeRuntimeSnapshot.idle(source = "proxy")

    override suspend fun updateNetworkSnapshot(snapshot: NativeNetworkSnapshot) = Unit
}

class StubInstrumentedRipDpiProxyFactory : RipDpiProxyFactory {
    override fun create(): RipDpiProxyRuntime = StubInstrumentedRipDpiProxyRuntime()
}

class StubInstrumentedTun2SocksBridge : Tun2SocksBridge {
    override suspend fun start(
        config: Tun2SocksConfig,
        tunFd: Int,
        flowAttributionBridge: Any?,
    ) = Unit

    override suspend fun stop() = Unit

    override suspend fun stats(): TunnelStats = TunnelStats()

    override suspend fun telemetry(): NativeRuntimeSnapshot = NativeRuntimeSnapshot.idle(source = "tunnel")
}

class StubInstrumentedTun2SocksBridgeFactory : Tun2SocksBridgeFactory {
    override fun create(): Tun2SocksBridge = StubInstrumentedTun2SocksBridge()
}

class StubInstrumentedVpnTunnelSession : VpnTunnelSession {
    override val tunFd: Int = -1

    override fun close() = Unit
}

class StubInstrumentedVpnTunnelSessionProvider : VpnTunnelSessionProvider {
    override suspend fun establish(
        host: VpnTunnelBuilderHost,
        dns: String,
        ipv6: Boolean,
        appRoutingPlan: VpnAppRoutingPlan,
        interfaceSettings: AppSettings,
        httpProxyPort: Int?,
        networkParameters: VpnTunnelNetworkParameters,
        profileInterface: com.poyka.ripdpi.service.vpn.tunnel.VpnProfileInterface?,
    ): VpnTunnelSession = StubInstrumentedVpnTunnelSession()
}

class StubInstrumentedDiagnosticsHomeWorkflowService : DiagnosticsHomeWorkflowService {
    override suspend fun currentFingerprintHash(): String? = null

    override suspend fun finalizeHomeAudit(sessionId: String): DiagnosticsHomeAuditOutcome =
        DiagnosticsHomeAuditOutcome(
            sessionId = sessionId,
            fingerprintHash = null,
            actionable = false,
            headline = "Test",
            summary = "Test stub",
        )

    override suspend fun summarizeVerification(sessionId: String): DiagnosticsHomeVerificationOutcome =
        DiagnosticsHomeVerificationOutcome(
            sessionId = sessionId,
            success = false,
            headline = "Test",
            summary = "Test stub",
        )
}

class StubInstrumentedDiagnosticsHomeCompositeRunService : DiagnosticsHomeCompositeRunService {
    private val nextRunNumber = AtomicInteger()
    private val runs = ConcurrentHashMap<String, MutableStateFlow<DiagnosticsHomeCompositeProgress>>()
    val startedRunIds = CopyOnWriteArrayList<String>()
    val cancelledRunIds = CopyOnWriteArrayList<String>()

    override suspend fun startHomeAnalysis(
        options: com.poyka.ripdpi.diagnostics.DiagnosticsHomeRunOptions,
    ): DiagnosticsHomeCompositeRunStarted = startRun("test-run")

    override suspend fun startQuickAnalysis(
        options: com.poyka.ripdpi.diagnostics.DiagnosticsHomeRunOptions,
    ): DiagnosticsHomeCompositeRunStarted = startRun("test-quick-run")

    override fun observeHomeRun(runId: String): Flow<DiagnosticsHomeCompositeProgress> = requireNotNull(runs[runId])

    override suspend fun cancelHomeRun(runId: String) {
        cancelledRunIds += runId
        runs.getValue(runId).value =
            DiagnosticsHomeCompositeProgress(
                runId = runId,
                status = DiagnosticsHomeCompositeRunStatus.CANCELLED,
            )
    }

    override suspend fun finalizeHomeRun(runId: String): DiagnosticsHomeCompositeOutcome =
        DiagnosticsHomeCompositeOutcome(
            runId = runId,
            actionable = false,
            headline = "Test",
            summary = "Test stub",
        )

    override suspend fun getCompletedRun(runId: String): DiagnosticsHomeCompositeOutcome? = runs[runId]?.value?.outcome

    override suspend fun lookupCachedOutcome(
        fingerprintHash: String,
    ): com.poyka.ripdpi.diagnostics.application.planning.CachedProbeOutcome? = null

    override suspend fun evictCachedOutcome(fingerprintHash: String) = Unit

    fun completeRun(outcome: DiagnosticsHomeCompositeOutcome) {
        runs.getValue(outcome.runId).value =
            DiagnosticsHomeCompositeProgress(
                runId = outcome.runId,
                status = DiagnosticsHomeCompositeRunStatus.COMPLETED,
                outcome = outcome,
            )
    }

    private fun startRun(prefix: String): DiagnosticsHomeCompositeRunStarted {
        val runId = "$prefix-${nextRunNumber.incrementAndGet()}"
        startedRunIds += runId
        runs[runId] = MutableStateFlow(DiagnosticsHomeCompositeProgress(runId = runId))
        return DiagnosticsHomeCompositeRunStarted(runId = runId)
    }
}

/** Recorder for preparation ownership only; it never claims real ZIP or runtime readiness. */
class StubInstrumentedPreparedExportService :
    com.poyka.ripdpi.diagnostics.export.prepared.PreparedDiagnosticsExportService {
    override suspend fun prepare(
        id: com.poyka.ripdpi.diagnostics.export.prepared.DiagnosticsExportLeaseId,
        preparation: com.poyka.ripdpi.diagnostics.export.prepared.DiagnosticsExportPreparation,
    ): com.poyka.ripdpi.diagnostics.export.prepared.PreparedDiagnosticsExport = error("Not used by recording host")

    override suspend fun inspect(
        id: com.poyka.ripdpi.diagnostics.export.prepared.DiagnosticsExportLeaseId,
    ): com.poyka.ripdpi.diagnostics.export.prepared.PreparedDiagnosticsExport = error("No prepared fixture")

    override suspend fun consume(
        id: com.poyka.ripdpi.diagnostics.export.prepared.DiagnosticsExportLeaseId,
    ): com.poyka.ripdpi.diagnostics.export.prepared.CheckedDiagnosticsExportHandoff = error("No prepared fixture")

    override suspend fun validateHandoff(
        id: com.poyka.ripdpi.diagnostics.export.prepared.DiagnosticsExportLeaseId,
    ): com.poyka.ripdpi.diagnostics.export.prepared.CheckedDiagnosticsExportHandoff = error("No consumed fixture")

    override suspend fun copyPrepared(
        id: com.poyka.ripdpi.diagnostics.export.prepared.DiagnosticsExportLeaseId,
        destination: java.io.OutputStream,
    ): Unit = error("No consumed fixture")

    override suspend fun discard(id: com.poyka.ripdpi.diagnostics.export.prepared.DiagnosticsExportLeaseId) = Unit
}
