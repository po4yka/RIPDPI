package com.poyka.ripdpi.ui.feature.connection.runtime

import com.poyka.ripdpi.service.runtime.coordinator.RunningReconnectState

enum class ConnectionRuntimeOperation {
    Starting,
    Stopping,
    Reconnecting,
}

internal fun RunningReconnectState.isConfigPending(): Boolean =
    this is RunningReconnectState.Starting || this is RunningReconnectState.Stopping
