package com.poyka.ripdpi.data.diagnostics

import com.poyka.ripdpi.data.status.RawPathExecutionResult

fun interface BackgroundRawPathScanRunner {
    suspend fun runBackgroundRawPathScan(block: suspend () -> Unit): RawPathExecutionResult
}
