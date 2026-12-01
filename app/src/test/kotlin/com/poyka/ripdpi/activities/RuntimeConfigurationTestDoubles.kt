package com.poyka.ripdpi.activities

import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.runtime.state.AppliedRuntimeConfiguration
import com.poyka.ripdpi.data.runtime.state.AppliedRuntimeConfigurationSource
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationApplication
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationApplyReason
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationDns
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationPendingStatus
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationSelection
import com.poyka.ripdpi.data.runtime.state.RuntimeConfigurationStrategy
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartResult
import com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectFailure
import com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectResult
import com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectState
import com.poyka.ripdpi.service.runtime.coordinator.RunningServiceReconnect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal class FakeAppliedRuntimeConfigurationSource : AppliedRuntimeConfigurationSource {
    override val applications =
        MutableStateFlow(
            Mode.entries.associateWith<Mode, RuntimeConfigurationApplication> {
                RuntimeConfigurationApplication.Unknown
            },
        )
    override val pendingChanges =
        MutableStateFlow(Mode.entries.associateWith { RuntimeConfigurationPendingStatus.Unknown })
}

/** A VPN session that carries traffic through [selection] now. */
internal fun runningOn(selection: RuntimeConfigurationSelection): Map<Mode, RuntimeConfigurationApplication> {
    val configuration =
        AppliedRuntimeConfiguration(
            runtimeId = "runtime",
            revision = 1L,
            appliedAt = 0L,
            mode = Mode.VPN,
            requestedSelection = selection,
            effectiveSelection = selection,
            dns = RuntimeConfigurationDns("plain_udp", "system"),
            strategy = RuntimeConfigurationStrategy(enabled = false),
            reason = RuntimeConfigurationApplyReason.InitialStart,
        )
    return mapOf(Mode.VPN to RuntimeConfigurationApplication.Applied(configuration))
}

/** UI action test double. Positive provider readiness is exercised by core service tests. */
internal class FakeRunningServiceReconnect(
    private val controller: com.poyka.ripdpi.services.TestSynchronousServiceController? = null,
    private val service: ServiceStateStore? = null,
) : RunningServiceReconnect {
    override val reconnectState = MutableStateFlow<RunningReconnectState>(RunningReconnectState.Idle)
    val requestedModes = mutableListOf<Mode>()

    override fun cancelReconnect() = Unit

    override suspend fun reconnect(
        request: com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectRequest,
    ): RunningReconnectResult {
        val mode = request.mode
        requestedModes += mode
        return if (controller == null || service == null) {
            RunningReconnectResult.NotRunning
        } else {
            controller.stop()
            val stopped = withTimeoutOrNull(10_000) { service.status.first { it.first == AppStatus.Halted } }
            if (stopped == null) {
                RunningReconnectResult.Failed(RunningReconnectFailure.StopTimedOut)
            } else {
                when (controller.start(mode)) {
                    is ServiceStartResult.Accepted -> {
                        RunningReconnectResult.NotRunning
                    }

                    is ServiceStartResult.MaintenanceAccepted -> {
                        RunningReconnectResult.Failed(RunningReconnectFailure.StartRejected)
                    }

                    is ServiceStartResult.Rejected -> {
                        RunningReconnectResult.Failed(
                            RunningReconnectFailure.StartRejected,
                        )
                    }
                }
            }
        }
    }
}
