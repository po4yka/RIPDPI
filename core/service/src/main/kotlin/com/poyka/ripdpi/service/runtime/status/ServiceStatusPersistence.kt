package com.poyka.ripdpi.service.runtime.status

import com.poyka.ripdpi.data.ServiceStateStore
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.data.status.Sender
import com.poyka.ripdpi.data.status.ServiceStatus

internal class ServiceStatusPersistence(
    private val mode: Mode,
    private val sender: Sender,
    private val serviceStateStore: ServiceStateStore,
) {
    fun applyStatus(
        newStatus: ServiceStatus,
        failureReason: FailureReason?,
        retainedBarrier: Boolean = false,
    ) {
        if (retainedBarrier) serviceStateStore.setStatus(AppStatus.Blocked, mode)
        if (newStatus == ServiceStatus.Failed) {
            serviceStateStore.emitFailed(
                sender,
                failureReason ?: FailureReason.Unexpected(IllegalStateException("Unknown failure")),
            )
        }
        if (!retainedBarrier) serviceStateStore.setStatus(statusFor(newStatus), mode)
    }

    private fun statusFor(newStatus: ServiceStatus): AppStatus =
        when (newStatus) {
            ServiceStatus.Connected -> AppStatus.Running

            ServiceStatus.Failed,
            ServiceStatus.Disconnected,
            -> AppStatus.Halted
        }
}
