package com.poyka.ripdpi.ui.screens.settings.main

import com.poyka.ripdpi.core.detection.community.CommunityComparisonStore
import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.network.NativeNetworkSnapshotProvider
import com.poyka.ripdpi.data.runtime.evidence.StrategyPackStateStore
import com.poyka.ripdpi.data.warp.WarpPayloadGenCatalog
import com.poyka.ripdpi.diagnostics.DiagnosticsRememberedPolicySource
import com.poyka.ripdpi.platform.LauncherIconController
import com.poyka.ripdpi.platform.StartOnBootController
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.security.PinLockoutManager
import com.poyka.ripdpi.security.PinVerifier
import com.poyka.ripdpi.service.routing.app.RoutingProtectionCatalogService
import com.poyka.ripdpi.service.session.config.EnginePlatformCapabilities
import com.poyka.ripdpi.service.session.config.HostAutolearnStoreController
import com.poyka.ripdpi.service.telemetry.snapshot.TelemetryInstallSaltStore
import com.poyka.ripdpi.strategy.StrategyPackService
import com.poyka.ripdpi.ui.feature.settings.hosts.HostPackCatalogUiStateCoordinator
import com.poyka.ripdpi.ui.feature.settings.hosts.HostPackCatalogUiStateStore
import com.poyka.ripdpi.ui.feature.settings.hosts.LearnedHostsEraser
import javax.inject.Inject

class SettingsUiDependencies
    @Inject
    constructor(
        val appSettingsRepository: AppSettingsRepository,
        val rememberedPolicySource: DiagnosticsRememberedPolicySource,
        val serviceStateStore: ServiceStateStore,
        val hostAutolearnStoreController: HostAutolearnStoreController,
        val routingProtectionCatalogService: RoutingProtectionCatalogService,
        val warpPayloadGenCatalog: WarpPayloadGenCatalog,
        val networkSnapshotProvider: NativeNetworkSnapshotProvider,
        val enginePlatformCapabilities: EnginePlatformCapabilities,
    )

class SettingsActionDependencies
    @Inject
    constructor(
        val hostPackCatalogUiStateCoordinator: HostPackCatalogUiStateCoordinator,
        val hostPackCatalogUiStateStore: HostPackCatalogUiStateStore,
        val strategyPackStateStore: StrategyPackStateStore,
        val launcherIconController: LauncherIconController,
        val startOnBootController: StartOnBootController,
        val stringResolver: StringResolver,
        val learnedHostsEraser: LearnedHostsEraser,
        val telemetrySaltStore: TelemetryInstallSaltStore,
        val strategyPackService: StrategyPackService,
        val pinVerifier: PinVerifier,
        val pinLockoutManager: PinLockoutManager,
        val rememberedPolicySource: DiagnosticsRememberedPolicySource,
        val serviceStateStore: ServiceStateStore,
        val communityComparisonStore: CommunityComparisonStore,
    )
