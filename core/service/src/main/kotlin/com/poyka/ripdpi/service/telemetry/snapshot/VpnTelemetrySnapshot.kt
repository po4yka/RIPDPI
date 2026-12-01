package com.poyka.ripdpi.service.telemetry.snapshot

import com.poyka.ripdpi.data.NativeRuntimeSnapshot
import com.poyka.ripdpi.data.status.FailureReason
import com.poyka.ripdpi.data.status.RuntimeTelemetryOutcome
import com.poyka.ripdpi.data.status.RuntimeTelemetryState
import com.poyka.ripdpi.data.status.RuntimeTelemetryStatus
import com.poyka.ripdpi.data.status.classifyFailureReason
import com.poyka.ripdpi.data.status.toRuntimeException
import com.poyka.ripdpi.service.policy.DirectPathLearningOrigin

internal data class VpnTelemetrySnapshot(
    val proxyTelemetry: NativeRuntimeSnapshot,
    val proxyTelemetryStatus: RuntimeTelemetryStatus,
    val relayTelemetry: NativeRuntimeSnapshot,
    val relayTelemetryStatus: RuntimeTelemetryStatus,
    val warpTelemetry: NativeRuntimeSnapshot,
    val warpTelemetryStatus: RuntimeTelemetryStatus,
    val awgTelemetry: NativeRuntimeSnapshot,
    val awgTelemetryStatus: RuntimeTelemetryStatus,
    val tunnelTelemetry: NativeRuntimeSnapshot,
    val tunnelTelemetryStatus: RuntimeTelemetryStatus,
    val directPathLearningOrigin: DirectPathLearningOrigin? = null,
    val tunnelGeneration: Long? = null,
) {
    fun failureReason(): FailureReason? =
        if (tunnelTelemetryStatus.state == RuntimeTelemetryState.EngineError) {
            classifyFailureReason(tunnelTelemetryStatus.toRuntimeException(), isTunnelContext = true)
        } else {
            null
        }
}

internal fun RuntimeTelemetryOutcome.snapshotOrIdle(source: String): NativeRuntimeSnapshot =
    when (this) {
        is RuntimeTelemetryOutcome.Snapshot -> snapshot

        RuntimeTelemetryOutcome.NoData,
        is RuntimeTelemetryOutcome.EngineError,
        -> NativeRuntimeSnapshot.idle(source = source)
    }
