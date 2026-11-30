package com.poyka.ripdpi.service.lifecycle.command

import com.poyka.ripdpi.data.FailureReason

internal val RuntimeCleanupIncompleteFailure = FailureReason.NativeError("Runtime cleanup is incomplete")

internal const val TerminalTelemetryCaptureAttempts = 2

internal const val TerminalTelemetryAttemptTimeoutMillis = 2_000L

internal const val TerminalTelemetryRetryDelayMillis = 50L

/** Evaluated under the lifecycle mutex before any teardown side effect. */
internal class RuntimeStopGuard(
    val isCurrent: () -> Boolean,
    val failureReason: FailureReason? = null,
)

internal enum class RuntimeStopDisposition { StopService, RetainPausedShell }

enum class RuntimeStopOutcome { FullyReleased, Superseded, CleanupPending }
