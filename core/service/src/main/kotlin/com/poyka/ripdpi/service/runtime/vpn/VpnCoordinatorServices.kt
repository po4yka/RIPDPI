package com.poyka.ripdpi.service.runtime.vpn

import com.poyka.ripdpi.data.AppSettingsRepository
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.service.packetbackend.PacketBackendRuntime
import com.poyka.ripdpi.service.platform.device.ScreenStateObserver
import com.poyka.ripdpi.service.relay.model.TransportFailoverApplyTracker
import com.poyka.ripdpi.service.runtime.policy.DirectPathPolicyTelemetryConsumer
import com.poyka.ripdpi.service.runtime.proxy.ProxyRuntimeSupervisorBundle
import com.poyka.ripdpi.service.runtime.receipt.AutolearnActivationReceiptPublisher
import com.poyka.ripdpi.service.runtime.receipt.RuntimeConfigurationLifecycle
import com.poyka.ripdpi.service.runtime.status.ServiceStatusReporter
import javax.inject.Inject

internal class VpnCoordinatorServices
    @Inject
    constructor(
        val supervisors: ProxyRuntimeSupervisorBundle,
        val autolearnActivationReceiptPublisher: AutolearnActivationReceiptPublisher,
        val statusReporter: ServiceStatusReporter,
        val appSettingsRepository: AppSettingsRepository,
        val configurationLifecycle: RuntimeConfigurationLifecycle,
        val transportFailoverApplyTracker: TransportFailoverApplyTracker,
        val screenStateObserver: ScreenStateObserver,
        val directPathPolicyTelemetryConsumer: DirectPathPolicyTelemetryConsumer,
        val packetBackendRuntime: PacketBackendRuntime,
    ) {
        val proxyRuntimeStack = supervisors.createStack(statusReporter)

        fun exitHandler(failAndStop: (FailureReason?) -> Unit) =
            VpnSupervisorExitHandler(
                proxyRuntimeStack = proxyRuntimeStack,
                upstreamRelaySupervisor = supervisors.upstreamRelaySupervisor,
                warpRuntimeSupervisor = supervisors.warpRuntimeSupervisor,
                amneziaWgRuntimeSupervisor = supervisors.amneziaWgRuntimeSupervisor,
                markForeignRelayFailed = statusReporter::markForeignRelayFailed,
                failAndStop = failAndStop,
            )
    }
