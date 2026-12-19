package com.poyka.ripdpi.ui.screens.diagnostics.history

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.poyka.ripdpi.diagnostics.DiagnosticsBootstrapper
import com.poyka.ripdpi.diagnostics.DiagnosticsDetailLoader
import com.poyka.ripdpi.diagnostics.DiagnosticsHistorySource
import com.poyka.ripdpi.diagnostics.domain.DiagnosticConnectionDetail
import com.poyka.ripdpi.diagnostics.domain.DiagnosticConnectionSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticContextSnapshot
import com.poyka.ripdpi.diagnostics.domain.DiagnosticEvent
import com.poyka.ripdpi.diagnostics.domain.DiagnosticNetworkSnapshot
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.domain.DiagnosticTelemetrySample
import com.poyka.ripdpi.diagnostics.domain.RememberedPolicyApplicationAudit
import com.poyka.ripdpi.diagnostics.model.DeviceContextModel
import com.poyka.ripdpi.diagnostics.model.DiagnosticContextModel
import com.poyka.ripdpi.diagnostics.model.DiagnosticsSessionProjection
import com.poyka.ripdpi.diagnostics.model.EnvironmentContextModel
import com.poyka.ripdpi.diagnostics.model.NetworkSnapshotModel
import com.poyka.ripdpi.diagnostics.model.PermissionContextModel
import com.poyka.ripdpi.diagnostics.model.ProbeDetail
import com.poyka.ripdpi.diagnostics.model.ProbeResult
import com.poyka.ripdpi.diagnostics.model.ServiceContextModel
import com.poyka.ripdpi.diagnostics.model.WifiNetworkDetails
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanLaunchOrigin
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsScanLaunchTrigger
import com.poyka.ripdpi.diagnostics.queries.DiagnosticSessionDetail
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachDetail
import com.poyka.ripdpi.diagnostics.strategy.BypassApproachKind
import com.poyka.ripdpi.platform.AndroidStringResolver
import com.poyka.ripdpi.ui.feature.connection.runtime.message
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsUiCoreSupport
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsUiFactorySupport
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsMetricUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSessionDetailUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSessionRowUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import com.poyka.ripdpi.ui.feature.diagnostics.summary
import com.poyka.ripdpi.ui.feature.diagnostics.testDiagnosticsUiCoreSupport
import com.poyka.ripdpi.ui.screens.diagnostics.state.session.DiagnosticsSessionDetailUiFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.session.DiagnosticsSessionDetailUiMapper
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

internal fun testHistorySessionDetailUiMapper(
    core: DiagnosticsUiCoreSupport = testDiagnosticsUiCoreSupport(),
    context: Context = ApplicationProvider.getApplicationContext(),
): DiagnosticsSessionDetailUiMapper =
    DiagnosticsSessionDetailUiFactory(DiagnosticsUiFactorySupport(AndroidStringResolver(context), core))

internal fun historyConnectionDetail(sessionId: String = "connection-1"): DiagnosticConnectionDetail =
    DiagnosticConnectionDetail(
        session = historyConnectionSession(id = sessionId),
        snapshots = listOf(historySnapshot(connectionSessionId = sessionId)),
        contexts = listOf(historyContext(connectionSessionId = sessionId)),
        telemetry = listOf(historyTelemetry(connectionSessionId = sessionId)),
        events = listOf(historyEvent(connectionSessionId = sessionId)),
    )

internal fun historyConnectionSession(
    id: String = "connection-1",
    state: String = "Running",
    mode: String = "VPN",
    health: String = "healthy",
    networkType: String = "wifi",
    startedAt: Long = 1_000L,
    finishedAt: Long? = 61_000L,
    updatedAt: Long = finishedAt ?: startedAt,
    failureMessage: String? = null,
    rememberedPolicyAudit: RememberedPolicyApplicationAudit? = null,
    endedReason: String? = "Completed",
): DiagnosticConnectionSession =
    DiagnosticConnectionSession(
        id = id,
        startedAt = startedAt,
        finishedAt = finishedAt,
        updatedAt = updatedAt,
        serviceMode = mode,
        connectionState = state,
        health = health,
        approachProfileId = "default",
        approachProfileName = "Default",
        strategyId = "strategy-1",
        strategyLabel = "Strategy 1",
        strategySignature = null,
        networkType = networkType,
        publicIp = "198.51.100.8",
        failureClass = "dns_tampering",
        telemetryNetworkFingerprintHash = "abcdef0123456789fedcba9876543210",
        winningTcpStrategyFamily = "hostfake",
        winningQuicStrategyFamily = "quic_burst",
        proxyRttBand = "low",
        resolverRttBand = "medium",
        proxyRouteRetryCount = 1,
        tunnelRecoveryRetryCount = 2,
        txBytes = 4_000L,
        rxBytes = 8_000L,
        totalErrors = 1L,
        routeChanges = 2L,
        restartCount = 0,
        endedReason = endedReason,
        failureMessage = failureMessage,
        rememberedPolicyAudit = rememberedPolicyAudit,
    )

internal fun historyScanSession(
    id: String = "scan-1",
    status: String = "completed",
    pathMode: String = "RAW_PATH",
    serviceMode: String? = "VPN",
    summary: String = "Scan summary",
    startedAt: Long = 1L,
    finishedAt: Long? = 2L,
    launchOrigin: DiagnosticsScanLaunchOrigin = DiagnosticsScanLaunchOrigin.UNKNOWN,
    launchTrigger: DiagnosticsScanLaunchTrigger? = null,
    report: DiagnosticsSessionProjection? =
        DiagnosticsSessionProjection(
            results =
                listOf(
                    ProbeResult(
                        probeType = "dns",
                        target = "example.org",
                        outcome = "ok",
                        details = listOf(ProbeDetail("resolver", "1.1.1.1")),
                    ),
                ),
        ),
): DiagnosticScanSession =
    DiagnosticScanSession(
        id = id,
        profileId = "default",
        pathMode = pathMode,
        serviceMode = serviceMode,
        status = status,
        summary = summary,
        report = report,
        startedAt = startedAt,
        finishedAt = finishedAt,
        launchOrigin = launchOrigin,
        launchTrigger = launchTrigger,
    )

internal fun historyEvent(
    id: String = "event-1",
    source: String = "proxy",
    level: String = "warn",
    message: String = "Route changed",
    createdAt: Long = 5L,
    sessionId: String? = null,
    connectionSessionId: String? = null,
): DiagnosticEvent =
    DiagnosticEvent(
        id = id,
        sessionId = sessionId,
        connectionSessionId = connectionSessionId,
        source = source,
        level = level,
        message = message,
        createdAt = createdAt,
    )

internal fun historySnapshot(
    id: String = "snapshot-1",
    sessionId: String? = null,
    connectionSessionId: String? = null,
    transport: String = "wifi",
): DiagnosticNetworkSnapshot =
    DiagnosticNetworkSnapshot(
        id = id,
        sessionId = sessionId,
        connectionSessionId = connectionSessionId,
        snapshotKind = "passive",
        snapshot =
            NetworkSnapshotModel(
                transport = transport,
                capabilities = listOf("validated"),
                dnsServers = listOf("1.1.1.1"),
                privateDnsMode = "strict",
                mtu = 1500,
                localAddresses = listOf("192.168.1.4"),
                publicIp = "198.51.100.8",
                publicAsn = "AS64500",
                captivePortalDetected = false,
                networkValidated = true,
                wifiDetails =
                    WifiNetworkDetails(
                        ssid = "RIPDPI Lab",
                        bssid = "aa:bb:cc:dd:ee:ff",
                        frequencyMhz = 5180,
                        band = "5 GHz",
                        channelWidth = "80 MHz",
                        wifiStandard = "802.11ax",
                        rssiDbm = -53,
                        linkSpeedMbps = 866,
                        rxLinkSpeedMbps = 780,
                        txLinkSpeedMbps = 720,
                        hiddenSsid = false,
                        networkId = 7,
                        isPasspoint = false,
                        isOsuAp = false,
                        gateway = "192.168.1.1",
                        dhcpServer = "192.168.1.2",
                        ipAddress = "192.168.1.4",
                        subnetMask = "255.255.255.0",
                        leaseDurationSeconds = 3600,
                    ),
                cellularDetails = null,
                capturedAt = 10L,
            ),
        capturedAt = 10L,
    )

internal fun historyContext(
    id: String = "context-1",
    sessionId: String? = null,
    connectionSessionId: String? = null,
): DiagnosticContextSnapshot =
    DiagnosticContextSnapshot(
        id = id,
        sessionId = sessionId,
        connectionSessionId = connectionSessionId,
        contextKind = if (sessionId == null && connectionSessionId == null) "passive" else "post_scan",
        context =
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
                        chainSummary = "tcp: split(1)",
                        routeGroup = "3",
                        sessionUptimeMs = 20_000L,
                        lastNativeErrorHeadline = "none",
                        restartCount = 2,
                        hostAutolearnEnabled = "enabled",
                        learnedHostCount = 3,
                        penalizedHostCount = 1,
                        lastAutolearnHost = "example.org",
                        lastAutolearnGroup = "2",
                        lastAutolearnAction = "host_promoted",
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
                        appVersionCode = 1L,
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
            ),
        capturedAt = 12L,
    )

internal fun historyTelemetry(
    id: String = "telemetry-1",
    connectionSessionId: String? = "connection-1",
    createdAt: Long = 30L,
    failureClass: String? = "dns_tampering",
): DiagnosticTelemetrySample =
    DiagnosticTelemetrySample(
        id = id,
        sessionId = null,
        connectionSessionId = connectionSessionId,
        activeMode = "VPN",
        connectionState = "Running",
        networkType = "wifi",
        publicIp = "198.51.100.8",
        failureClass = failureClass,
        telemetryNetworkFingerprintHash = "abcdef0123456789fedcba9876543210",
        winningTcpStrategyFamily = "hostfake",
        winningQuicStrategyFamily = "quic_burst",
        proxyRttBand = "low",
        resolverRttBand = "medium",
        proxyRouteRetryCount = 1,
        tunnelRecoveryRetryCount = 2,
        resolverId = "resolver-1",
        resolverProtocol = "DoH",
        resolverEndpoint = "https://example.org/dns-query",
        resolverLatencyMs = 42L,
        dnsFailuresTotal = 3L,
        resolverFallbackActive = false,
        resolverFallbackReason = null,
        networkHandoverClass = null,
        lastFailureClass = failureClass,
        lastFallbackAction = "resolver_override",
        txPackets = 3L,
        txBytes = 4_000L,
        rxPackets = 5L,
        rxBytes = 6_000L,
        createdAt = createdAt,
    )

internal fun historyProbeResult(outcome: String = "ok"): ProbeResult =
    ProbeResult(
        probeType = "dns",
        target = "example.org",
        outcome = outcome,
        details = listOf(ProbeDetail("resolver", "1.1.1.1")),
    )

internal fun historyDiagnosticsDetail(sessionId: String = "scan-1"): DiagnosticSessionDetail =
    DiagnosticSessionDetail(
        session = historyScanSession(id = sessionId),
        results = listOf(historyProbeResult()),
        snapshots = listOf(historySnapshot(id = "snapshot-$sessionId", sessionId = sessionId)),
        events = listOf(historyEvent(id = "event-$sessionId", sessionId = sessionId)),
        context = historyContext(id = "context-$sessionId", sessionId = sessionId),
    )

internal fun historyConnectionDetailUi(id: String = "connection-1"): HistoryConnectionDetailUiModel =
    HistoryConnectionDetailUiModel(
        session =
            HistoryConnectionRowUiModel(
                id = id,
                title = "VPN running",
                subtitle = "wifi · Jan 1",
                serviceMode = "VPN",
                connectionState = "Running",
                networkType = "wifi",
                startedAtLabel = "Jan 1",
                summary = "VPN on wifi",
                metrics = persistentListOf(DiagnosticsMetricUiModel("Duration", "1m 0s")),
                tone = DiagnosticsTone.Positive,
            ),
        highlights = persistentListOf(DiagnosticsMetricUiModel("Health", "Healthy")),
        contextGroups = persistentListOf(),
        snapshots = persistentListOf(),
        events = persistentListOf(),
    )

internal fun historyDiagnosticsDetailUi(id: String = "scan-1"): DiagnosticsSessionDetailUiModel =
    DiagnosticsSessionDetailUiModel(
        session =
            DiagnosticsSessionRowUiModel(
                id = id,
                profileId = "default",
                title = "Scan summary",
                subtitle = "RAW_PATH · VPN · Jan 1",
                pathMode = "RAW_PATH",
                serviceMode = "VPN",
                status = "completed",
                startedAtLabel = "Jan 1",
                summary = "Scan summary",
                metrics = persistentListOf(),
                tone = DiagnosticsTone.Positive,
                launchOrigin = DiagnosticsScanLaunchOrigin.UNKNOWN,
                triggerClassification = null,
            ),
        reportMetadata = persistentListOf(),
        probeGroups = persistentListOf(),
        snapshots = persistentListOf(),
        events = persistentListOf(),
        contextGroups = persistentListOf(),
        hasSensitiveDetails = false,
        sensitiveDetailsVisible = false,
    )

internal class FakeDiagnosticsHistorySource : DiagnosticsHistorySource {
    val connectionSessions = MutableStateFlow<List<DiagnosticConnectionSession>>(emptyList())
    val diagnosticsSessions = MutableStateFlow<List<DiagnosticScanSession>>(emptyList())
    val nativeEvents = MutableStateFlow<List<DiagnosticEvent>>(emptyList())
    val connectionDetails = mutableMapOf<String, DiagnosticConnectionDetail?>()
    var connectionDetailLoads = 0
        private set

    override fun observeConnectionSessions(
        limit: Int,
        beforeTime: Long?,
        beforeId: String?,
    ): Flow<List<DiagnosticConnectionSession>> =
        connectionSessions.map { items ->
            items.drop(if (beforeId == null) 0 else items.indexOfFirst { it.id == beforeId } + 1).take(limit)
        }

    override fun observeDiagnosticsSessions(
        limit: Int,
        beforeTime: Long?,
        beforeId: String?,
    ): Flow<List<DiagnosticScanSession>> =
        diagnosticsSessions.map { items ->
            items.drop(if (beforeId == null) 0 else items.indexOfFirst { it.id == beforeId } + 1).take(limit)
        }

    override fun observeLatestStrategyTest(): Flow<DiagnosticScanSession?> = flowOf(null)

    override fun observeNativeEvents(
        limit: Int,
        beforeTime: Long?,
        beforeId: String?,
    ): Flow<List<DiagnosticEvent>> =
        nativeEvents.map { items ->
            items.drop(if (beforeId == null) 0 else items.indexOfFirst { it.id == beforeId } + 1).take(limit)
        }

    override suspend fun loadConnectionDetail(sessionId: String): DiagnosticConnectionDetail? {
        connectionDetailLoads++
        return connectionDetails[sessionId]
    }
}

internal class FakeHistoryDetailLoader : HistoryDetailLoader {
    val connectionDetails = mutableMapOf<String, DiagnosticConnectionDetail?>()
    val diagnosticsDetails = mutableMapOf<String, DiagnosticSessionDetail?>()

    override suspend fun loadConnectionDetail(sessionId: String): DiagnosticConnectionDetail? =
        connectionDetails[sessionId]

    override suspend fun loadDiagnosticsDetail(sessionId: String): DiagnosticSessionDetail? =
        diagnosticsDetails[sessionId]
}

internal class FakeDiagnosticsSessionDetailUiMapper : DiagnosticsSessionDetailUiMapper {
    var nextResult: DiagnosticsSessionDetailUiModel? = null
    var lastDetail: DiagnosticSessionDetail? = null
    var lastSensitiveDetailsFlag: Boolean? = null

    override fun toSessionDetailUiModel(
        detail: DiagnosticSessionDetail,
        showSensitiveDetails: Boolean,
    ): DiagnosticsSessionDetailUiModel {
        lastDetail = detail
        lastSensitiveDetailsFlag = showSensitiveDetails
        return requireNotNull(nextResult) { "Missing fake diagnostics detail UI model" }
    }
}

internal class FakeHistoryDiagnosticsBootstrapper : DiagnosticsBootstrapper {
    var initializeCalls: Int = 0
        private set

    override suspend fun initialize() {
        initializeCalls += 1
    }
}

internal class FakeHistoryDiagnosticsDetailLoader : DiagnosticsDetailLoader {
    var nextDetail: DiagnosticSessionDetail? = null
    var sessionDetailLoads = 0
        private set

    override suspend fun loadSessionDetail(sessionId: String): DiagnosticSessionDetail {
        sessionDetailLoads++
        return requireNotNull(nextDetail) { "Missing fake detail for $sessionId" }
    }

    override suspend fun loadApproachDetail(
        kind: BypassApproachKind,
        id: String,
    ): BypassApproachDetail = throw UnsupportedOperationException("Unused in history tests")
}

internal data class HistoryRepositorySnapshot(
    val connectionSessions: List<DiagnosticConnectionSession> = emptyList(),
    val scanSessions: List<DiagnosticScanSession> = emptyList(),
    val nativeEvents: List<DiagnosticEvent> = emptyList(),
)

internal fun HistoryUiStateFactory.buildUiState(
    repositorySnapshot: HistoryRepositorySnapshot,
    selectedSection: HistorySection,
    connectionFilters: HistoryConnectionFilterState,
    diagnosticsFilters: HistoryDiagnosticsFilterState,
    eventFilters: HistoryEventFilterState,
    detailState: HistoryDetailState,
): HistoryUiState =
    combineHistory(
        connections(repositorySnapshot.connectionSessions, connectionFilters),
        scans(repositorySnapshot.scanSessions, diagnosticsFilters, detailState),
        events(repositorySnapshot.nativeEvents, eventFilters, detailState.selectedEventId),
        details(detailState),
        selectedSection,
    )

internal fun historyDispatchers() =
    com.poyka.ripdpi.data.runtime.AppCoroutineDispatchers(
        kotlinx.coroutines.Dispatchers.Main,
        kotlinx.coroutines.Dispatchers.Main,
        kotlinx.coroutines.Dispatchers.Main,
    )
