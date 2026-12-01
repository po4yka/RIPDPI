package com.poyka.ripdpi.service.provider.awg

import com.poyka.ripdpi.data.status.RuntimeTelemetryOutcome

internal suspend fun AmneziaWgRuntimeSupervisor.pollTelemetry(): RuntimeTelemetryOutcome {
    val runtime = runtime ?: return RuntimeTelemetryOutcome.NoData
    return runCatching { runtime.pollTelemetry() }
        .fold(
            onSuccess = { RuntimeTelemetryOutcome.Snapshot(it) },
            onFailure = { error ->
                RuntimeTelemetryOutcome.EngineError(
                    message = error.message ?: "AmneziaWG telemetry polling failed",
                    causeClass = error.javaClass.name,
                )
            },
        )
}
