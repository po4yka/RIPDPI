package com.poyka.ripdpi.ui.screens.diagnostics.logs

import com.poyka.ripdpi.ui.feature.connection.runtime.message
import com.poyka.ripdpi.ui.feature.logs.LogEntry
import com.poyka.ripdpi.ui.feature.logs.LogSeverity
import com.poyka.ripdpi.ui.feature.logs.LogSubsystem
import com.poyka.ripdpi.ui.feature.logs.LogType
import com.poyka.ripdpi.ui.feature.logs.LogsUiState
import com.poyka.ripdpi.ui.feature.logs.classifyLogType
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableSet
import org.junit.Assert.assertEquals
import org.junit.Test

class LogsViewModelTest {
    @Test
    fun `classifyLogType detects dns entries`() {
        assertEquals(LogType.DNS, classifyLogType("DNS resolver switched to 1.1.1.1"))
    }

    @Test
    fun `classifyLogType detects warning entries`() {
        assertEquals(LogType.WARN, classifyLogType("Warning: fallback resolver is active"))
    }

    @Test
    fun `classifyLogType detects error entries`() {
        assertEquals(LogType.ERR, classifyLogType("Proxy service failed to start"))
    }

    @Test
    fun `classifyLogType falls back to connection entries`() {
        assertEquals(LogType.CONN, classifyLogType("VPN service started"))
    }

    @Test
    fun `filteredLogs keeps only selected subsystem and severity`() {
        val proxyEntry = sampleLogEntry(id = "1", subsystem = LogSubsystem.Proxy, severity = LogSeverity.Info)
        val errorEntry = sampleLogEntry(id = "2", subsystem = LogSubsystem.Service, severity = LogSeverity.Error)

        val uiState =
            LogsUiState(
                logs = persistentListOf(proxyEntry, errorEntry),
                activeSubsystems = setOf(LogSubsystem.Service).toImmutableSet(),
                activeSeverities = setOf(LogSeverity.Error).toImmutableSet(),
            )

        assertEquals(listOf(errorEntry), uiState.filteredLogs)
    }

    @Test
    fun `filteredLogs can restrict to active session only`() {
        val inactive = sampleLogEntry(id = "1", isActiveSession = false)
        val active = sampleLogEntry(id = "2", isActiveSession = true)

        val uiState =
            LogsUiState(
                logs = persistentListOf(inactive, active),
                showActiveSessionOnly = true,
            )

        assertEquals(listOf(active), uiState.filteredLogs)
    }

    @Test
    fun `latestLog returns newest entry in buffer`() {
        val firstEntry = sampleLogEntry(id = "1", createdAtMs = 1)
        val latestEntry = sampleLogEntry(id = "2", createdAtMs = 2)

        val uiState = LogsUiState(logs = persistentListOf(firstEntry, latestEntry))

        assertEquals(latestEntry, uiState.latestLog)
    }
}

private fun sampleLogEntry(
    id: String,
    createdAtMs: Long = id.toLong(),
    subsystem: LogSubsystem = LogSubsystem.Diagnostics,
    severity: LogSeverity = LogSeverity.Info,
    message: String = "entry-$id",
    isActiveSession: Boolean = true,
): LogEntry =
    LogEntry(
        id = id,
        createdAtMs = createdAtMs,
        timestamp = "12:00:${id.takeLast(2)}",
        subsystem = subsystem,
        severity = severity,
        message = message,
        source = "test",
        isActiveSession = isActiveSession,
    )
