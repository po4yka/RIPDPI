package com.poyka.ripdpi.service.runtime.wiring

import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.Sender
import com.poyka.ripdpi.service.protect.VpnProtectFailureMonitor
import com.poyka.ripdpi.service.relay.selector.SelectorRuntimeLifecycleListener
import com.poyka.ripdpi.service.relay.supervisor.InitialRelayRacePolicy
import com.poyka.ripdpi.service.runtime.coordinator.ServiceRuntimeEnvironment
import com.poyka.ripdpi.service.runtime.session.VpnCoordinatorHost
import com.poyka.ripdpi.service.runtime.status.ServiceStatusReporter
import com.poyka.ripdpi.service.runtime.vpn.VpnCoordinatorServices
import com.poyka.ripdpi.service.runtime.vpn.VpnServiceRuntimeCoordinator
import com.poyka.ripdpi.service.runtime.vpn.VpnServiceRuntimeDependencies
import com.poyka.ripdpi.service.runtime.vpn.VpnServiceRuntimeStatusDependencies
import com.poyka.ripdpi.service.runtime.vpn.tunnel.VpnTunnelRuntime
import com.poyka.ripdpi.service.runtime.vpn.xray.XrayProviderSessionController
import com.poyka.ripdpi.service.session.ServiceSessionScope
import com.poyka.ripdpi.service.session.VpnServiceSessionComponent
import com.poyka.ripdpi.service.vpn.dns.VpnEncryptedDnsFailoverController
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import java.util.Optional

@Module
@InstallIn(VpnServiceSessionComponent::class)
internal object VpnCoordinatorModule {
    @Provides
    @ServiceSessionScope
    fun provideVpnEncryptedDnsFailoverController(
        runtimeDependencies: VpnServiceRuntimeDependencies,
        statusDependencies: VpnServiceRuntimeStatusDependencies,
    ): VpnEncryptedDnsFailoverController =
        VpnEncryptedDnsFailoverController(
            resolverOverrideStore = runtimeDependencies.resolverOverrideStore,
            networkDnsPathPreferenceStore = runtimeDependencies.dnsDependencies.networkDnsPathPreferenceStore,
            networkDnsBlockedPathStore = runtimeDependencies.dnsDependencies.networkDnsBlockedPathStore,
            networkFingerprintProvider = statusDependencies.networkFingerprintProvider,
        )

    @Provides
    @ServiceSessionScope
    fun provideVpnStatusReporter(
        dependencies: VpnServiceRuntimeStatusDependencies,
        stateInitializer: ServiceSessionStateInitializer,
    ): ServiceStatusReporter =
        dependencies.serviceStatusReporterFactory.create(
            mode = Mode.VPN,
            sender = Sender.VPN,
            serviceStateStore = stateInitializer.requireInitialized(),
            networkFingerprintProvider = dependencies.networkFingerprintProvider,
            telemetryFingerprintHasher = dependencies.telemetryFingerprintHasher,
        )

    @Provides
    @ServiceSessionScope
    fun provideVpnCoordinator(
        selectorListeners: Set<@JvmSuppressWildcards SelectorRuntimeLifecycleListener>,
        host: VpnCoordinatorHost,
        runtimeDependencies: VpnServiceRuntimeDependencies,
        environment: ServiceRuntimeEnvironment,
        vpnProtectFailureMonitor: VpnProtectFailureMonitor,
        vpnTunnelRuntime: VpnTunnelRuntime,
        encryptedDnsFailoverController: VpnEncryptedDnsFailoverController,
        xrayProviderSessionController: XrayProviderSessionController,
        services: VpnCoordinatorServices,
        initialRelayRacePolicy: Optional<InitialRelayRacePolicy> = Optional.empty(),
    ): VpnServiceRuntimeCoordinator =
        VpnServiceRuntimeCoordinator(
            selectorListeners = selectorListeners,
            vpnHost = host,
            environment = environment,
            resolverOverrideStore = runtimeDependencies.resolverOverrideStore,
            vpnProtectFailureMonitor = vpnProtectFailureMonitor,
            vpnTunnelRuntime = vpnTunnelRuntime,
            resolverRefreshPlanner = runtimeDependencies.dnsDependencies.resolverRefreshPlanner,
            encryptedDnsFailoverController = encryptedDnsFailoverController,
            services = services,
            xrayProviderSessionController = xrayProviderSessionController,
            initialRelayRacePolicy = initialRelayRacePolicy.orElse(null),
        )
}
