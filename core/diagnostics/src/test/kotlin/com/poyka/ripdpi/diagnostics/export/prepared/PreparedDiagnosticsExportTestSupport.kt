package com.poyka.ripdpi.diagnostics.export.prepared

import android.content.Context
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsExportRecordStore
import com.poyka.ripdpi.diagnostics.evidence.context.FakeLogcatSnapshotCollector
import com.poyka.ripdpi.diagnostics.evidence.runtime.log.DiagnosticsLogRedactor
import com.poyka.ripdpi.diagnostics.evidence.runtime.log.LogcatSnapshotCollector
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveZipWriter
import kotlinx.serialization.json.Json

internal fun preparedExportManagerForTest(
    context: Context,
    records: DiagnosticsExportRecordStore,
    json: Json,
    clock: PreparedExportClock = PreparedExportClock { PreparedExportTime(1_700_000_000_000L, 1000L, 1) },
    logcat: LogcatSnapshotCollector = FakeLogcatSnapshotCollector(snapshot = null),
    deleteFile: (java.io.File) -> Boolean = java.io.File::delete,
): DiagnosticsPreparedExportManager =
    DiagnosticsPreparedExportManager(
        files = DiagnosticsPreparedFileStore(context.filesDir, json, deleteFile),
        records = records,
        clock = clock,
        zipWriter = DiagnosticsArchiveZipWriter(),
        logcatCollector = logcat,
        logRedactor = DiagnosticsLogRedactor(),
    )
