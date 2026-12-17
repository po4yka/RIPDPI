package com.poyka.ripdpi.ui.screens.status

import com.poyka.ripdpi.data.ProxyGroupRepository
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.network.NetworkHandoverMonitor
import com.poyka.ripdpi.data.runtime.evidence.LatestDirectModeOutcomeStore
import com.poyka.ripdpi.data.runtime.evidence.StrategyPackStateStore
import com.poyka.ripdpi.diagnostics.DiagnosticsScanController
import com.poyka.ripdpi.diagnostics.DiagnosticsTimelineSource
import com.poyka.ripdpi.diagnostics.evidence.runtime.NetworkPathValidationSource
import com.poyka.ripdpi.platform.AppClock
import com.poyka.ripdpi.platform.PermissionPlatformBridge
import com.poyka.ripdpi.platform.TrafficStatsReader
import com.poyka.ripdpi.platform.permissions.PermissionCoordinator
import com.poyka.ripdpi.platform.permissions.PermissionStatusProvider
import com.poyka.ripdpi.service.lifecycle.controller.ServiceController
import com.poyka.ripdpi.service.vpn.killswitch.AndroidHardKillSwitchStateStore
import com.poyka.ripdpi.startup.AppStartupReadiness
import com.poyka.ripdpi.startup.ReadyAppStartupReadiness
import com.poyka.ripdpi.subscription.SubscriptionExpiryClock
import com.poyka.ripdpi.ui.feature.connection.xray.ConnectionExternalProviders
import com.poyka.ripdpi.ui.feature.settings.hosts.HostPackCatalogUiStateCoordinator
import com.poyka.ripdpi.ui.feature.settings.hosts.HostPackCatalogUiStateStore
import com.poyka.ripdpi.ui.screens.status.diagnostics.StatusDiagnosticsServices
import com.poyka.ripdpi.ui.screens.status.lifecycle.MainAppLockLifecycleCoordinator
import com.poyka.ripdpi.ui.screens.status.lifecycle.MainCrashReportCoordinator
import com.poyka.ripdpi.ui.screens.status.lifecycle.MainSettingsDismissCoordinator
import com.poyka.ripdpi.ui.screens.status.lifecycle.MainStartupSideEffectsCoordinator
import com.poyka.ripdpi.ui.screens.status.lifecycle.RecentWarningTracker
import javax.inject.Inject

class MainServiceDependencies
    @Inject
    constructor(
        val serviceStateStore: ServiceStateStore,
        val serviceController: ServiceController,
        val trafficStatsReader: TrafficStatsReader,
        val hardKillSwitchStateStore: AndroidHardKillSwitchStateStore,
        val appliedConfigurationSource: com.poyka.ripdpi.data.runtime.state.AppliedRuntimeConfigurationSource,
        val reconnectCoordinator: com.poyka.ripdpi.service.runtime.coordinator.RunningServiceReconnect,
        val recentWarningTracker: RecentWarningTracker,
        val externalProviders: ConnectionExternalProviders,
    )

class MainPermissionDependencies
    @Inject
    constructor(
        val permissionPlatformBridge: PermissionPlatformBridge,
        val permissionStatusProvider: PermissionStatusProvider,
        val permissionCoordinator: PermissionCoordinator,
    )

class MainDiagnosticsDependencies
    @Inject
    constructor(
        val diagnosticsTimelineSource: DiagnosticsTimelineSource,
        val diagnosticsScanController: DiagnosticsScanController,
        val homeDiagnosticsServices: StatusDiagnosticsServices,
        val latestDirectModeOutcomeStore: LatestDirectModeOutcomeStore,
        val networkPathValidationSource: NetworkPathValidationSource,
        val networkHandoverMonitor: NetworkHandoverMonitor,
    )

class MainControlPlaneDependencies
    @Inject
    constructor(
        val hostPackCatalogUiStateStore: HostPackCatalogUiStateStore,
        val hostPackCatalogUiStateCoordinator: HostPackCatalogUiStateCoordinator,
        val strategyPackStateStore: StrategyPackStateStore,
        val proxyGroupRepository: ProxyGroupRepository,
        val subscriptionExpiryClock: SubscriptionExpiryClock,
        val clock: AppClock,
    )

class MainLifecycleDependencies
    @Inject
    constructor(
        val appLockLifecycleCoordinator: MainAppLockLifecycleCoordinator,
        val startupSideEffectsCoordinator: MainStartupSideEffectsCoordinator,
        val settingsDismissCoordinator: MainSettingsDismissCoordinator,
        val crashReportCoordinator: MainCrashReportCoordinator,
        val appStartupReadiness: AppStartupReadiness,
    ) {
        constructor(
            appLockLifecycleCoordinator: MainAppLockLifecycleCoordinator,
            startupSideEffectsCoordinator: MainStartupSideEffectsCoordinator,
            settingsDismissCoordinator: MainSettingsDismissCoordinator,
            crashReportCoordinator: MainCrashReportCoordinator,
        ) : this(
            appLockLifecycleCoordinator = appLockLifecycleCoordinator,
            startupSideEffectsCoordinator = startupSideEffectsCoordinator,
            settingsDismissCoordinator = settingsDismissCoordinator,
            crashReportCoordinator = crashReportCoordinator,
            appStartupReadiness = ReadyAppStartupReadiness,
        )
    }
