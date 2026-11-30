package com.poyka.ripdpi.service.runtime.status

import com.poyka.ripdpi.service.lifecycle.permission.PermissionChangeEvent
import com.poyka.ripdpi.service.lifecycle.permission.PermissionWatchdog
import com.poyka.ripdpi.service.lifecycle.permission.PermissionWatchdogCoordinator
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope

internal class ServiceRuntimeLoopOwner(
    scope: CoroutineScope,
    dispatcher: CoroutineDispatcher,
    permissionWatchdog: PermissionWatchdog,
    onPermissionRevoked: suspend (runtimeId: String, PermissionChangeEvent) -> Unit,
) {
    private val telemetryLoopCoordinator =
        ServiceTelemetryLoopCoordinator(
            scope = scope,
            dispatcher = dispatcher,
        )
    private val permissionWatchdogCoordinator =
        PermissionWatchdogCoordinator(
            scope = scope,
            dispatcher = dispatcher,
            permissionWatchdog = permissionWatchdog,
            onPermissionRevoked = onPermissionRevoked,
        )

    fun startPermissionWatchdog(runtimeId: String) {
        permissionWatchdogCoordinator.start(runtimeId)
    }

    fun replaceTelemetryJob(block: suspend CoroutineScope.() -> Unit) {
        telemetryLoopCoordinator.replace(block)
    }

    fun cancelPermissionWatchdog() {
        permissionWatchdogCoordinator.cancel()
    }

    fun cancelTelemetry() {
        telemetryLoopCoordinator.cancel()
    }
}
