package com.poyka.ripdpi.service.runtime.wiring

import com.poyka.ripdpi.data.network.NetworkFingerprintProvider
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.Sender
import com.poyka.ripdpi.service.packetbackend.PacketBackendRuntime
import com.poyka.ripdpi.service.platform.device.ScreenStateObserver
import com.poyka.ripdpi.service.relay.selector.SelectorRuntimeLifecycleListener
import com.poyka.ripdpi.service.runtime.coordinator.ServiceRuntimeEnvironment
import com.poyka.ripdpi.service.runtime.policy.DirectPathPolicyTelemetryConsumer
import com.poyka.ripdpi.service.runtime.proxy.ProxyRuntimeSupervisorBundle
import com.poyka.ripdpi.service.runtime.proxy.ProxyServiceRuntimeCoordinator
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
    fun provideProxyCoordinator(
        selectorListeners: Set<@JvmSuppressWildcards SelectorRuntimeLifecycleListener>,
        host: ServiceCoordinatorHost,
        environment: ServiceRuntimeEnvironment,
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
            environment = environment,
            supervisors = supervisors,
            autolearnActivationReceiptPublisher = receipts.autolearn,
            statusReporter = statusReporter,
            configurationLifecycle = receipts.configurations,
            screenStateObserver = screenStateObserver,
            directPathPolicyTelemetryConsumer = directPathPolicyTelemetryConsumer,
            packetBackendRuntime = packetBackendRuntime,
        )
}
