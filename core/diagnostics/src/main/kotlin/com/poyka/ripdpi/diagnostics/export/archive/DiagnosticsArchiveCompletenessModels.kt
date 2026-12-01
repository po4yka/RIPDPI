package com.poyka.ripdpi.diagnostics.export.archive

import com.poyka.ripdpi.diagnostics.evidence.runtime.log.FileLogWriter
import kotlinx.serialization.Serializable

private const val DefaultStartupJournalBytes = 32 * 1024

@Serializable
internal data class DiagnosticsArchiveAppliedLimits(
    val telemetrySamples: Int,
    val nativeEvents: Int,
    val snapshots: Int,
    val logcatBytes: Int,
    val appLogBytes: Long = FileLogWriter.MAX_LOG_FILE_BYTES,
    val startupJournalBytes: Int = DefaultStartupJournalBytes,
)

@Serializable
internal data class DiagnosticsArchiveTruncation(
    val telemetrySamples: Boolean = false,
    val nativeEvents: Boolean = false,
    val snapshots: Boolean = false,
    val contexts: Boolean = false,
    val logcat: Boolean = false,
    val appLog: Boolean = false,
    val startupJournal: Boolean = false,
)

@Serializable
internal data class DiagnosticsArchiveLogcatByteAccounting(
    val sourceBytes: Long,
    val retainedBytes: Long,
    val droppedBytes: Long,
    val entryBytes: Int,
)

@Serializable
internal data class DiagnosticsArchiveLogcatCompleteness(
    val captureScope: String,
    val collection: DiagnosticsArchiveLogcatByteAccounting,
    val postRedaction: DiagnosticsArchiveLogcatByteAccounting,
    val earliestRetainedTimestamp: String? = null,
    val latestRetainedTimestamp: String? = null,
    val preCollectionRingLoss: String,
)
