package com.poyka.ripdpi.ui.screens.diagnostics.state

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import com.poyka.ripdpi.activities.StubDiagnosticsBootstrapper
import com.poyka.ripdpi.activities.StubDiagnosticsDetailLoader
import com.poyka.ripdpi.activities.StubDiagnosticsResolverActions
import com.poyka.ripdpi.activities.StubDiagnosticsScanController
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.network.NetworkFingerprint
import com.poyka.ripdpi.data.network.NetworkFingerprintProvider
import com.poyka.ripdpi.data.network.NetworkHandoverEvent
import com.poyka.ripdpi.data.network.NetworkHandoverMonitor
import com.poyka.ripdpi.data.runtime.AppCoroutineDispatchers
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.diagnostics.DiagnosticsActiveConnectionPolicySource
import com.poyka.ripdpi.diagnostics.DiagnosticsBootstrapper
import com.poyka.ripdpi.diagnostics.DiagnosticsDetailLoader
import com.poyka.ripdpi.diagnostics.DiagnosticsRememberedPolicySource
import com.poyka.ripdpi.diagnostics.DiagnosticsResolverActions
import com.poyka.ripdpi.diagnostics.DiagnosticsScanController
import com.poyka.ripdpi.diagnostics.DiagnosticsTimelineSource
import com.poyka.ripdpi.diagnostics.domain.DiagnosticActiveConnectionPolicy
import com.poyka.ripdpi.diagnostics.domain.DiagnosticsRememberedPolicy
import com.poyka.ripdpi.diagnostics.dpi.DpiAssetLoader
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsAvailabilitySurvey
import com.poyka.ripdpi.diagnostics.dpi.dns.DnsIntegrityChecker
import com.poyka.ripdpi.diagnostics.dpi.ech.EchTlsEndpoint
import com.poyka.ripdpi.diagnostics.dpi.ech.EchTlsHandshake
import com.poyka.ripdpi.diagnostics.dpi.ech.EchTlsHandshakeResult
import com.poyka.ripdpi.diagnostics.dpi.reach.DomainReachabilityScanner
import com.poyka.ripdpi.diagnostics.dpi.reach.HttpCompressionProber
import com.poyka.ripdpi.diagnostics.dpi.reach.TlsKeylogRunFinalizer
import com.poyka.ripdpi.diagnostics.dpi.rkn.RknLayeredProbePipeline
import com.poyka.ripdpi.diagnostics.dpi.rkn.SelfInfoFetcher
import com.poyka.ripdpi.diagnostics.dpi.subnet.Ipv4WhitelistedSubnetDiscoverer
import com.poyka.ripdpi.diagnostics.dpi.subnet.RipeStatPrefixSource
import com.poyka.ripdpi.diagnostics.dpi.subnet.SubnetAliveProbe
import com.poyka.ripdpi.diagnostics.dpi.subnet.SubnetAliveProbeResult
import com.poyka.ripdpi.diagnostics.dpi.subnet.SubnetsCache
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16FatHeaderProbe
import com.poyka.ripdpi.platform.AndroidStringResolver
import com.poyka.ripdpi.platform.SystemAppClock
import com.poyka.ripdpi.service.check.acceptance.RemoteDeviceAcceptanceGate
import com.poyka.ripdpi.service.check.acceptance.RemoteDeviceAcceptanceReport
import com.poyka.ripdpi.testsupport.FakeServiceStateStore
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsUiFactorySupport
import com.poyka.ripdpi.ui.screens.diagnostics.state.sections.DiagnosticsApproachesUiStateFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.sections.DiagnosticsEventsUiStateFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.sections.DiagnosticsLiveUiStateFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.sections.DiagnosticsOverviewUiStateFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.sections.DiagnosticsScanUiStateFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.sections.DiagnosticsSessionsUiStateFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.sections.DiagnosticsShareUiStateFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.session.DiagnosticsPerformanceUiStateFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.session.DiagnosticsSessionDetailUiFactory
import com.poyka.ripdpi.ui.screens.diagnostics.state.tools.DiagnosticsProbeDependencies
import com.poyka.ripdpi.ui.screens.diagnostics.state.tools.DiagnosticsRemoteDeviceAcceptance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.robolectric.RuntimeEnvironment
import java.io.File

internal val DiagnosticsTestNetwork =
    NetworkFingerprint(
        transport = "wifi",
        networkValidated = true,
        captivePortalDetected = false,
        privateDnsMode = "off",
        dnsServers = listOf("192.0.2.53"),
    )

internal fun fixedNetworkFingerprintProvider(network: NetworkFingerprint?): NetworkFingerprintProvider =
    object : NetworkFingerprintProvider {
        override fun capture(): NetworkFingerprint? = network
    }

internal class SilentNetworkHandoverMonitor : NetworkHandoverMonitor {
    override val events = MutableSharedFlow<NetworkHandoverEvent>()
}

internal fun createDiagnosticsViewModel(
    appContext: Context = RuntimeEnvironment.getApplication(),
    diagnosticsTimelineSource: DiagnosticsTimelineSource,
    appSettingsRepository: AppSettingsRepository,
    diagnosticsBootstrapper: DiagnosticsBootstrapper = StubDiagnosticsBootstrapper(),
    diagnosticsScanController: DiagnosticsScanController = StubDiagnosticsScanController(),
    diagnosticsDetailLoader: DiagnosticsDetailLoader = StubDiagnosticsDetailLoader(),
    diagnosticsResolverActions: DiagnosticsResolverActions = StubDiagnosticsResolverActions(),
    rememberedPolicySource: DiagnosticsRememberedPolicySource = EmptyRememberedNetworkPolicySource(),
    activeConnectionPolicySource: DiagnosticsActiveConnectionPolicySource = EmptyActiveConnectionPolicySource(),
    serviceStateStore: ServiceStateStore = FakeServiceStateStore(),
    currentNetwork: NetworkFingerprint? = DiagnosticsTestNetwork,
    probeDependencies: DiagnosticsProbeDependencies = defaultDiagnosticsProbeDependencies(appContext),
    savedStateHandle: SavedStateHandle = SavedStateHandle(),
    initialize: Boolean = true,
): DiagnosticsViewModel =
    DiagnosticsUiFactorySupport(appContext).let { support ->
        val uiStateFactory =
            DiagnosticsUiStateFactory(
                support = support,
                sessionDetailUiMapper = DiagnosticsSessionDetailUiFactory(support),
                resolver = DiagnosticsUiInputResolver(support),
                overviewFactory = DiagnosticsOverviewUiStateFactory(support),
                scanFactory = DiagnosticsScanUiStateFactory(support),
                liveFactory = DiagnosticsLiveUiStateFactory(support),
                sessionsFactory = DiagnosticsSessionsUiStateFactory(support),
                approachesFactory = DiagnosticsApproachesUiStateFactory(support),
                eventsFactory = DiagnosticsEventsUiStateFactory(support),
                shareFactory = DiagnosticsShareUiStateFactory(support),
                performanceFactory = DiagnosticsPerformanceUiStateFactory(com.poyka.ripdpi.platform.SystemAppClock),
            )
        DiagnosticsViewModel(
            savedStateHandle = savedStateHandle,
            diagnosticsInteractionDependencies =
                DiagnosticsInteractionDependencies(
                    diagnosticsTimelineSource = diagnosticsTimelineSource,
                    diagnosticsScanController = diagnosticsScanController,
                    diagnosticsDetailLoader = diagnosticsDetailLoader,
                    diagnosticsResolverActions = diagnosticsResolverActions,
                ),
            diagnosticsContextDependencies =
                DiagnosticsContextDependencies(
                    appSettingsRepository = appSettingsRepository,
                    rememberedPolicySource = rememberedPolicySource,
                    activeConnectionPolicySource = activeConnectionPolicySource,
                    serviceStateStore = serviceStateStore,
                    networkFingerprintProvider = fixedNetworkFingerprintProvider(currentNetwork),
                    networkHandoverMonitor = SilentNetworkHandoverMonitor(),
                ),
            diagnosticsBootstrapper = diagnosticsBootstrapper,
            appSettingsRepository = appSettingsRepository,
            serviceStateStore = serviceStateStore,
            xrayProviderProbeCoordinator =
                com.poyka.ripdpi.data.profile.xray
                    .DefaultXrayProviderProbeCoordinator(),
            probeDependencies = probeDependencies,
            diagnosticsFiles = DiagnosticsFiles(appContext),
            stringResolver = AndroidStringResolver(appContext),
            diagnosticsUiStateAssembler =
                DiagnosticsUiStateAssembler(
                    uiStateFactory = uiStateFactory,
                    dispatchers = AppCoroutineDispatchers(Dispatchers.Main, Dispatchers.Main, Dispatchers.Main),
                ),
            uiStateFactory = uiStateFactory,
            clock = SystemAppClock,
        ).also { viewModel ->
            if (initialize) {
                viewModel.initialize()
            }
        }
    }

internal fun createDiagnosticsViewModel(
    appContext: Context = RuntimeEnvironment.getApplication(),
    diagnosticsManager: FakeDiagnosticsManager,
    appSettingsRepository: AppSettingsRepository,
    rememberedPolicySource: DiagnosticsRememberedPolicySource = EmptyRememberedNetworkPolicySource(),
    activeConnectionPolicySource: DiagnosticsActiveConnectionPolicySource = EmptyActiveConnectionPolicySource(),
    serviceStateStore: ServiceStateStore = FakeServiceStateStore(),
    autoStartScan: Boolean = false,
    autoStartStrategyTest: Boolean = false,
    savedStateHandle: SavedStateHandle =
        SavedStateHandle(
            mapOf("auto_start_scan" to autoStartScan, "auto_start_strategy_test" to autoStartStrategyTest),
        ),
    initialize: Boolean = true,
): DiagnosticsViewModel =
    createDiagnosticsViewModel(
        appContext = appContext,
        diagnosticsBootstrapper = diagnosticsManager.bootstrapper,
        diagnosticsTimelineSource = diagnosticsManager.timelineSource,
        diagnosticsScanController = diagnosticsManager.scanController,
        diagnosticsDetailLoader = diagnosticsManager.detailLoader,
        diagnosticsResolverActions = diagnosticsManager.resolverActions,
        appSettingsRepository = appSettingsRepository,
        rememberedPolicySource = rememberedPolicySource,
        activeConnectionPolicySource = activeConnectionPolicySource,
        serviceStateStore = serviceStateStore,
        savedStateHandle = savedStateHandle,
        initialize = initialize,
    )

private fun defaultDiagnosticsProbeDependencies(appContext: Context): DiagnosticsProbeDependencies =
    DiagnosticsProbeDependencies(
        dnsIntegrityChecker = DnsIntegrityChecker(),
        domainReachabilityScanner = DomainReachabilityScanner(),
        dnsAvailabilitySurvey = DnsAvailabilitySurvey(),
        rknLayeredProbePipeline = RknLayeredProbePipeline(),
        selfInfoFetcher = SelfInfoFetcher(),
        httpCompressionProber = HttpCompressionProber(),
        ipv4WhitelistedSubnetDiscoverer = emptyIpv4WhitelistedSubnetDiscoverer(),
        tcp16FatHeaderProbe = Tcp16FatHeaderProbe(),
        assetLoader = DpiAssetLoader(appContext),
        tlsKeylogRunFinalizer = TlsKeylogRunFinalizer(),
        echTlsHandshake = StubEchTlsHandshake,
        remoteDeviceAcceptance =
            DiagnosticsRemoteDeviceAcceptance(
                gate = StubRemoteDeviceAcceptanceGate,
                stringResolver = AndroidStringResolver(appContext),
            ),
    )

private object StubRemoteDeviceAcceptanceGate : RemoteDeviceAcceptanceGate {
    override val report = MutableStateFlow(RemoteDeviceAcceptanceReport())

    override fun start(scope: kotlinx.coroutines.CoroutineScope) = Unit

    override fun renderRedactedReport(): String = "{}"
}

private object StubEchTlsHandshake : EchTlsHandshake {
    override suspend fun connect(
        endpoint: EchTlsEndpoint,
        echConfig: ByteArray,
    ): EchTlsHandshakeResult = EchTlsHandshakeResult(negotiatedEch = false, latencyMs = null)
}

internal class EmptyRememberedNetworkPolicySource : DiagnosticsRememberedPolicySource {
    private val policies = MutableStateFlow<List<DiagnosticsRememberedPolicy>>(emptyList())

    override fun observePolicies(limit: Int): Flow<List<DiagnosticsRememberedPolicy>> = policies

    override suspend fun deletePolicy(policy: DiagnosticsRememberedPolicy) {
        policies.value = policies.value.filterNot { it.id == policy.id }
    }

    override suspend fun clearAll() {
        policies.value = emptyList()
    }
}

internal class EmptyActiveConnectionPolicySource : DiagnosticsActiveConnectionPolicySource {
    override val activePolicies: StateFlow<Map<Mode, DiagnosticActiveConnectionPolicy>> =
        MutableStateFlow(emptyMap())
}

private fun emptyIpv4WhitelistedSubnetDiscoverer(): Ipv4WhitelistedSubnetDiscoverer =
    Ipv4WhitelistedSubnetDiscoverer(
        asns = emptyList(),
        ripeStat = RipeStatPrefixSource { emptyList() },
        cache =
            SubnetsCache(
                File
                    .createTempFile("ipv4-whitelist", ".json")
                    .also(File::delete),
            ),
        aliveProbe =
            object : SubnetAliveProbe {
                override suspend fun probe(
                    ip: String,
                    timeoutMs: Long,
                ): SubnetAliveProbeResult = SubnetAliveProbeResult.Unreachable
            },
    )
