package com.poyka.ripdpi.service.runtime.wiring

import com.poyka.ripdpi.data.diagnostics.store.RememberedNetworkPolicyStore
import com.poyka.ripdpi.data.network.NativeNetworkSnapshotProvider
import com.poyka.ripdpi.data.network.NetworkFingerprintProvider
import com.poyka.ripdpi.data.runtime.AppCoroutineDispatchers
import com.poyka.ripdpi.data.runtime.evidence.PolicyHandoverEventStore
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.Sender
import com.poyka.ripdpi.service.lifecycle.permission.PermissionWatchdog
import com.poyka.ripdpi.service.packetbackend.PacketBackendRuntime
import com.poyka.ripdpi.service.platform.device.ScreenStateObserver
import com.poyka.ripdpi.service.platform.network.NetworkHandoverMonitor
import com.poyka.ripdpi.service.policy.ConnectionPolicyResolver
import com.poyka.ripdpi.service.provider.awg.AmneziaWgRuntimeSupervisor
import com.poyka.ripdpi.service.provider.awg.AmneziaWgRuntimeSupervisorFactory
import com.poyka.ripdpi.service.provider.warp.WarpRuntimeSupervisor
import com.poyka.ripdpi.service.provider.warp.WarpRuntimeSupervisorFactory
import com.poyka.ripdpi.service.relay.config.RelayRuntimeNetworkMode
import com.poyka.ripdpi.service.relay.selector.SelectorRuntimeLifecycleListener
import com.poyka.ripdpi.service.relay.supervisor.UpstreamRelaySupervisor
import com.poyka.ripdpi.service.relay.supervisor.UpstreamRelaySupervisorFactory
import com.poyka.ripdpi.service.runtime.policy.DirectPathPolicyTelemetryConsumer
import com.poyka.ripdpi.service.runtime.proxy.ProxyRuntimeSupervisor
import com.poyka.ripdpi.service.runtime.proxy.ProxyRuntimeSupervisorBundle
import com.poyka.ripdpi.service.runtime.proxy.ProxyRuntimeSupervisorFactory
import com.poyka.ripdpi.service.runtime.proxy.ProxyServiceRuntimeCoordinator
import com.poyka.ripdpi.service.runtime.session.ServiceRuntimeRegistry
import com.poyka.ripdpi.service.runtime.status.ServiceStatusReporter
import com.poyka.ripdpi.service.runtime.status.ServiceStatusReporterFactory
import com.poyka.ripdpi.service.session.ProxyServiceSessionComponent
import com.poyka.ripdpi.service.session.ServiceCoordinatorHost
import com.poyka.ripdpi.service.session.ServiceSessionScope
import com.poyka.ripdpi.service.telemetry.snapshot.TelemetryFingerprintHasher
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn

@Module
@InstallIn(ProxyServiceSessionComponent::class)
internal object ProxyServiceSessionModule {
    @Provides
    @ServiceSessionScope
    fun provideUpstreamRelaySupervisor(
        host: ServiceCoordinatorHost,
        factory: UpstreamRelaySupervisorFactory,
        dispatchers: AppCoroutineDispatchers,
    ): UpstreamRelaySupervisor =
        factory.create(
            scope = host.serviceScope,
            dispatcher = dispatchers.io,
            networkMode = RelayRuntimeNetworkMode.Proxy,
        )

    @Provides
    @ServiceSessionScope
    fun provideWarpRuntimeSupervisor(
        host: ServiceCoordinatorHost,
        factory: WarpRuntimeSupervisorFactory,
        dispatchers: AppCoroutineDispatchers,
    ): WarpRuntimeSupervisor =
        factory.create(
            scope = host.serviceScope,
            dispatcher = dispatchers.io,
            networkMode = RelayRuntimeNetworkMode.Proxy,
        )

    @Provides
    @ServiceSessionScope
    fun provideProxyAmneziaWgRuntimeSupervisor(
        host: ServiceCoordinatorHost,
        factory: AmneziaWgRuntimeSupervisorFactory,
        dispatchers: AppCoroutineDispatchers,
    ): AmneziaWgRuntimeSupervisor = factory.create(scope = host.serviceScope, dispatcher = dispatchers.io)

    @Provides
    @ServiceSessionScope
    fun provideProxyRuntimeSupervisor(
        host: ServiceCoordinatorHost,
        factory: ProxyRuntimeSupervisorFactory,
        networkSnapshotProvider: NativeNetworkSnapshotProvider,
        dispatchers: AppCoroutineDispatchers,
    ): ProxyRuntimeSupervisor =
        factory.create(
            scope = host.serviceScope,
            dispatcher = dispatchers.io,
            networkSnapshotProvider = networkSnapshotProvider,
            appliesPendingHostAutolearnErase = true,
        )

    @Provides
    @ServiceSessionScope
    fun provideProxyStatusReporter(
        stateInitializer: ServiceSessionStateInitializer,
        networkFingerprintProvider: NetworkFingerprintProvider,
        telemetryFingerprintHasher: TelemetryFingerprintHasher,
        factory: ServiceStatusReporterFactory,
    ): ServiceStatusReporter =
        factory.create(
            mode = Mode.Proxy,
            sender = Sender.Proxy,
            serviceStateStore = stateInitializer.requireInitialized(),
            networkFingerprintProvider = networkFingerprintProvider,
            telemetryFingerprintHasher = telemetryFingerprintHasher,
        )

    @Provides
    @ServiceSessionScope
    fun provideProxyRuntimeSupervisorBundle(
        upstreamRelaySupervisor: UpstreamRelaySupervisor,
        warpRuntimeSupervisor: WarpRuntimeSupervisor,
        amneziaWgRuntimeSupervisor: AmneziaWgRuntimeSupervisor,
        proxyRuntimeSupervisor: ProxyRuntimeSupervisor,
    ): ProxyRuntimeSupervisorBundle =
        ProxyRuntimeSupervisorBundle(
            upstreamRelaySupervisor = upstreamRelaySupervisor,
            warpRuntimeSupervisor = warpRuntimeSupervisor,
            amneziaWgRuntimeSupervisor = amneziaWgRuntimeSupervisor,
            proxyRuntimeSupervisor = proxyRuntimeSupervisor,
        )

    @Provides
    @ServiceSessionScope
    fun provideProxyCoordinator(
        selectorListeners: Set<@JvmSuppressWildcards SelectorRuntimeLifecycleListener>,
        host: ServiceCoordinatorHost,
        connectionPolicyResolver: ConnectionPolicyResolver,
        serviceRuntimeRegistry: ServiceRuntimeRegistry,
        rememberedNetworkPolicyStore: RememberedNetworkPolicyStore,
        networkHandoverMonitor: NetworkHandoverMonitor,
        policyHandoverEventStore: PolicyHandoverEventStore,
        permissionWatchdog: PermissionWatchdog,
        supervisors: ProxyRuntimeSupervisorBundle,
        receipts: com.poyka.ripdpi.service.runtime.receipt.RuntimeStartReceiptPublishers,
        statusReporter: ServiceStatusReporter,
        screenStateObserver: ScreenStateObserver,
        directPathPolicyTelemetryConsumer: DirectPathPolicyTelemetryConsumer,
        packetBackendRuntime: PacketBackendRuntime,
    ): ProxyServiceRuntimeCoordinator =
        ProxyServiceRuntimeCoordinator(
            selectorListeners = selectorListeners,
            host = host,
            connectionPolicyResolver = connectionPolicyResolver,
            serviceRuntimeRegistry = serviceRuntimeRegistry,
            rememberedNetworkPolicyStore = rememberedNetworkPolicyStore,
            networkHandoverMonitor = networkHandoverMonitor,
            policyHandoverEventStore = policyHandoverEventStore,
            permissionWatchdog = permissionWatchdog,
            supervisors = supervisors,
            autolearnActivationReceiptPublisher = receipts.autolearn,
            statusReporter = statusReporter,
            configurationLifecycle = receipts.configurations,
            screenStateObserver = screenStateObserver,
            directPathPolicyTelemetryConsumer = directPathPolicyTelemetryConsumer,
            packetBackendRuntime = packetBackendRuntime,
        )
}
