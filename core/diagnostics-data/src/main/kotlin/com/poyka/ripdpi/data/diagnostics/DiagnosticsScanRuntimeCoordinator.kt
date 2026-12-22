package com.poyka.ripdpi.data.diagnostics

import com.poyka.ripdpi.data.DiagnosticsRuntimeCoordinator
import com.poyka.ripdpi.data.status.RawPathExecutionResult

interface DiagnosticsScanRuntimeCoordinator : DiagnosticsRuntimeCoordinator {
    suspend fun runBackgroundRawPathScan(block: suspend () -> Unit): RawPathExecutionResult
}
