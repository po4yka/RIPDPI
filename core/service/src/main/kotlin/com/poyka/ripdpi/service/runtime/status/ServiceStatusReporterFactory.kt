package com.poyka.ripdpi.service.runtime.status

import android.content.Context
import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.network.NetworkFingerprintProvider
import com.poyka.ripdpi.data.runtime.evidence.StartupJournal
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.Sender
import com.poyka.ripdpi.service.lifecycle.alert.showConnectionFailureAlert
import com.poyka.ripdpi.service.lifecycle.alert.warrantsConnectionAlert
import com.poyka.ripdpi.service.platform.device.ServiceClock
import com.poyka.ripdpi.service.platform.device.SystemServiceClock
import com.poyka.ripdpi.service.session.config.RuntimeExperimentSelectionProvider
import com.poyka.ripdpi.service.telemetry.snapshot.TelemetryFingerprintHasher
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

internal interface ServiceStatusReporterFactory {
    fun create(
        mode: Mode,
        sender: Sender,
        serviceStateStore: ServiceStateStore,
        networkFingerprintProvider: NetworkFingerprintProvider,
        telemetryFingerprintHasher: TelemetryFingerprintHasher,
        clock: ServiceClock = SystemServiceClock,
    ): ServiceStatusReporter
}

@Singleton
internal class DefaultServiceStatusReporterFactory
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val runtimeExperimentSelectionProvider: RuntimeExperimentSelectionProvider,
        private val startupJournal: StartupJournal,
    ) : ServiceStatusReporterFactory {
        override fun create(
            mode: Mode,
            sender: Sender,
            serviceStateStore: ServiceStateStore,
            networkFingerprintProvider: NetworkFingerprintProvider,
            telemetryFingerprintHasher: TelemetryFingerprintHasher,
            clock: ServiceClock,
        ): ServiceStatusReporter =
            ServiceStatusReporter(
                mode = mode,
                sender = sender,
                serviceStateStore = serviceStateStore,
                networkFingerprintProvider = networkFingerprintProvider,
                telemetryFingerprintHasher = telemetryFingerprintHasher,
                runtimeExperimentSelectionProvider = runtimeExperimentSelectionProvider,
                startupJournal = startupJournal,
                clock = clock,
                onFailed = { reason ->
                    if (reason.warrantsConnectionAlert()) {
                        showConnectionFailureAlert(
                            context,
                            trafficBlocked =
                                serviceStateStore.status.value.first == AppStatus.Blocked,
                        )
                    }
                },
            )
    }

@Module
@InstallIn(SingletonComponent::class)
internal abstract class ServiceStatusReporterFactoryModule {
    @Binds
    @Singleton
    abstract fun bindServiceStatusReporterFactory(
        factory: DefaultServiceStatusReporterFactory,
    ): ServiceStatusReporterFactory
}
