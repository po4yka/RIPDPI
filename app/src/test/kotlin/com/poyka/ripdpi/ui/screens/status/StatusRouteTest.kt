package com.poyka.ripdpi.ui.screens.status

import android.content.Intent
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.SavedStateHandle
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
import com.poyka.ripdpi.activities.StubDiagnosticsHomeCompositeRunService
import com.poyka.ripdpi.activities.StubDiagnosticsHomeWorkflowService
import com.poyka.ripdpi.activities.StubDiagnosticsScanController
import com.poyka.ripdpi.activities.StubDiagnosticsTimelineSource
import com.poyka.ripdpi.activities.TestEmptyProxyGroupRepository
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.diagnostics.model.NetworkPathValidationEvidence
import com.poyka.ripdpi.platform.SystemAppClock
import com.poyka.ripdpi.platform.permissions.PermissionCoordinator
import com.poyka.ripdpi.proto.AppSettings
import com.poyka.ripdpi.service.platform.network.NetworkCondition
import com.poyka.ripdpi.services.AndroidPausePlatform
import com.poyka.ripdpi.testsupport.MainDispatcherRule
import com.poyka.ripdpi.ui.feature.connection.xray.NoExternalProviders
import com.poyka.ripdpi.ui.screens.diagnostics.state.SilentNetworkHandoverMonitor
import com.poyka.ripdpi.ui.screens.status.diagnostics.StatusDiagnosticsServices
import com.poyka.ripdpi.ui.screens.status.lifecycle.MainAppLockLifecycleCoordinator
import com.poyka.ripdpi.ui.screens.status.lifecycle.MainCrashReportCoordinator
import com.poyka.ripdpi.ui.screens.status.lifecycle.MainSettingsDismissCoordinator
import com.poyka.ripdpi.ui.screens.status.lifecycle.MainStartupSideEffectsCoordinator
import com.poyka.ripdpi.ui.screens.status.lifecycle.RecentWarningTracker
import com.poyka.ripdpi.ui.screens.status.pause.StatusPauseViewModel
import com.poyka.ripdpi.ui.testing.RipDpiTestTags
import com.poyka.ripdpi.ui.theme.RipDpiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class StatusRouteTest {
    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `pcap toggle routes through main view model`() {
        val viewModel =
            createViewModel(
                appSettingsRepository =
                    FakeAppSettingsRepository(
                        AppSettings
                            .newBuilder()
                            .setOnboardingComplete(true)
                            .setPcapCaptureEnabled(true)
                            .build(),
                    ),
            )

        showHome(viewModel)

        composeRule.waitUntil(timeoutMillis = 5_000) {
            viewModel.homeDiagnosticsUiState.value.pcapToggleVisible
        }
        assertFalse(viewModel.homeDiagnosticsUiState.value.pcapRecordingRequested)

        composeRule
            .onNodeWithTag(RipDpiTestTags.StatusModesDiagnosticsHeader)
            .performScrollTo()
            .performClick()
        composeRule
            .onNodeWithTag(RipDpiTestTags.StatusDiagnosticsPcapToggle)
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.runOnIdle {
            assertFalse(viewModel.homeDiagnosticsUiState.value.pcapRecordingRequested)
        }
    }

    @Test
    fun `network sign-in on Home opens Android network settings`() {
        val evidence =
            FakeNetworkPathValidationSource(
                NetworkPathValidationEvidence(
                    captureStatus = "captured",
                    underlayPresent = true,
                    underlayCaptivePortal = true,
                ),
            )
        val settings =
            AppSettings
                .newBuilder()
                .setOnboardingComplete(true)
                .setRipdpiMode("proxy")
                .build()
        val viewModel = createViewModel(FakeAppSettingsRepository(settings), evidence)
        showHome(viewModel)
        composeRule.waitUntil(timeoutMillis = 5_000) {
            viewModel.uiState.value.networkCondition == NetworkCondition.SignInRequired
        }
        val application = RuntimeEnvironment.getApplication()
        composeRule
            .onNodeWithText(application.getString(R.string.status_network_condition_captive_action))
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertEquals(Settings.ACTION_WIRELESS_SETTINGS, shadowOf(application).nextStartedActivity?.action)
    }

    private fun showHome(viewModel: MainViewModel) {
        composeRule.setContent {
            RipDpiTheme {
                StatusRoute(
                    onOpenDiagnostics = {},
                    onOpenHistory = {},
                    onOpenConnectionHealth = {},
                    onOpenAdvancedSettings = {},
                    onOpenModeEditor = {},
                    onOpenOwnedStackBrowser = {},
                    onOpenLocalBypassConfig = {},
                    onOpenVpnConfig = {},
                    viewModel = viewModel,
                    pauseViewModel = createPauseViewModel(),
                )
            }
        }
    }

    private fun createPauseViewModel(): StatusPauseViewModel {
        val authority =
            com.poyka.ripdpi.testsupport
                .testPauseAuthority()
        val state =
            com.poyka.ripdpi.data
                .DefaultServiceStateStore()
        val controller =
            com.poyka.ripdpi.services.TimedPauseController(
                AndroidPausePlatform(RuntimeEnvironment.getApplication()),
                authority,
                com.poyka.ripdpi.testsupport
                    .TestBackupMutationCoordinator(),
                state,
                com.poyka.ripdpi.service.vpn.killswitch
                    .LiveVpnLockdownReader(),
                com.poyka.ripdpi.service.lifecycle.controller
                    .ServiceIntentArbiter(authority),
            )
        return StatusPauseViewModel(controller, authority, state)
    }

    private fun createViewModel(
        appSettingsRepository: AppSettingsRepository,
        networkPath: FakeNetworkPathValidationSource = FakeNetworkPathValidationSource(),
    ): MainViewModel {
        val crashReportReader =
            com.poyka.ripdpi.diagnostics.evidence.runtime.crash.CrashReportReader(
                java.io.File(System.getProperty("java.io.tmpdir"), "ripdpi-test-crash-reports"),
            )
        return MainViewModel(
            appSettingsRepository = appSettingsRepository,
            mainServiceDependencies = homeRouteServiceDependencies(),
            mainPermissionDependencies = homeRoutePermissionDependencies(),
            mainDiagnosticsDependencies = homeRouteDiagnosticsDependencies(networkPath),
            mainControlPlaneDependencies = homeRouteControlPlaneDependencies(),
            mainLifecycleDependencies = homeRouteLifecycleDependencies(appSettingsRepository, crashReportReader),
            stringResolver = FakeStringResolver(),
            activeTransportProvider = java.util.Optional.empty(),
            pcapCaptureRuntimeController = null,
            savedStateHandle = SavedStateHandle(),
        ).also(MainViewModel::initialize)
    }
}

private fun homeRouteServiceDependencies(): MainServiceDependencies =
    MainServiceDependencies(
        externalProviders = NoExternalProviders,
        appliedConfigurationSource = FakeAppliedRuntimeConfigurationSource(),
        reconnectCoordinator = FakeRunningServiceReconnect(),
        recentWarningTracker = RecentWarningTracker(now = { 0L }),
        serviceStateStore = FakeServiceStateStore(),
        serviceController = FakeServiceController(),
        trafficStatsReader = FakeTrafficStatsReader(),
        hardKillSwitchStateStore = FakeAndroidHardKillSwitchStateStore(),
    )

private fun homeRoutePermissionDependencies(): MainPermissionDependencies =
    MainPermissionDependencies(
        permissionPlatformBridge =
            FakePermissionPlatformBridge(
                vpnPermissionIntent = Intent("fake.vpn.permission"),
            ),
        permissionStatusProvider = FakePermissionStatusProvider(),
        permissionCoordinator = PermissionCoordinator(),
    )

private fun homeRouteDiagnosticsDependencies(
    networkPath: FakeNetworkPathValidationSource,
): MainDiagnosticsDependencies =
    MainDiagnosticsDependencies(
        diagnosticsTimelineSource = StubDiagnosticsTimelineSource(),
        diagnosticsScanController = StubDiagnosticsScanController(),
        homeDiagnosticsServices =
            StatusDiagnosticsServices(
                workflowService = StubDiagnosticsHomeWorkflowService(),
                compositeRunService = StubDiagnosticsHomeCompositeRunService(),
            ),
        latestDirectModeOutcomeStore = FakeLatestDirectModeOutcomeStore(),
        networkPathValidationSource = networkPath,
        networkHandoverMonitor = SilentNetworkHandoverMonitor(),
    )

private fun homeRouteControlPlaneDependencies(): MainControlPlaneDependencies =
    MainControlPlaneDependencies(
        hostPackCatalogUiStateStore =
            com.poyka.ripdpi.ui.feature.settings.hosts
                .HostPackCatalogUiStateStore(),
        hostPackCatalogUiStateCoordinator =
            com.poyka.ripdpi.ui.feature.settings.hosts.HostPackCatalogUiStateCoordinator(
                repository = EmptyHostPackCatalogRepository,
                clock =
                    com.poyka.ripdpi.hosts
                        .HostPackCatalogClock { 0L },
                stateStore =
                    com.poyka.ripdpi.ui.feature.settings.hosts
                        .HostPackCatalogUiStateStore(),
            ),
        strategyPackStateStore =
            com.poyka.ripdpi.data.runtime.evidence
                .InMemoryStrategyPackStateStore(),
        proxyGroupRepository = TestEmptyProxyGroupRepository,
        subscriptionExpiryClock =
            com.poyka.ripdpi.subscription
                .SubscriptionExpiryClock { 0L },
        clock = SystemAppClock,
    )

private fun homeRouteLifecycleDependencies(
    appSettingsRepository: AppSettingsRepository,
    crashReportReader: com.poyka.ripdpi.diagnostics.evidence.runtime.crash.CrashReportReader,
): MainLifecycleDependencies =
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
        settingsDismissCoordinator = MainSettingsDismissCoordinator(appSettingsRepository = appSettingsRepository),
        crashReportCoordinator = MainCrashReportCoordinator(crashReportReader = crashReportReader),
    )

private object EmptyHostPackCatalogRepository : com.poyka.ripdpi.hosts.HostPackCatalogRepository {
    override suspend fun loadSnapshot(): com.poyka.ripdpi.hosts.HostPackCatalogLoadResult =
        com.poyka.ripdpi.hosts
            .HostPackCatalogLoadResult(
                snapshot =
                    com.poyka.ripdpi.data
                        .HostPackCatalogSnapshot(),
            )

    override suspend fun refreshSnapshot(): com.poyka.ripdpi.data.HostPackCatalogSnapshot =
        com.poyka.ripdpi.data
            .HostPackCatalogSnapshot()
}
