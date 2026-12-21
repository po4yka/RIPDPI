package com.poyka.ripdpi.diagnostics

import androidx.work.ListenableWorker
import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsHistoryRetentionStore
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveClock
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveExporter
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveFileStore
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveRequest
import com.poyka.ripdpi.proto.AppSettings
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.nio.file.Files

class DiagnosticsRetentionWorkerTest {
    @Test
    fun `only changes to a positive history limit schedule cleanup`() =
        runTest {
            fun settings(days: Int) = AppSettings.newBuilder().setDiagnosticsHistoryRetentionDays(days).build()

            val changes =
                flowOf(
                    settings(14),
                    settings(14).toBuilder().setDiagnosticsMonitorEnabled(true).build(),
                    settings(7),
                    settings(0),
                    settings(7),
                    settings(30),
                )
            assertEquals(listOf(7, 7, 30), retentionChanges(changes).toList())
        }

    @Test
    fun `a new retention limit survives a transient settings failure`() =
        runTest {
            var firstRead = true
            val changes =
                flow {
                    if (firstRead) {
                        firstRead = false
                        emit(AppSettings.newBuilder().setDiagnosticsHistoryRetentionDays(14).build())
                        throw java.io.IOException("temporary read failure")
                    }
                    emit(AppSettings.newBuilder().setDiagnosticsHistoryRetentionDays(7).build())
                }

            assertEquals(listOf(7), retentionChanges(changes).toList())
        }

    @Test
    fun `pending history receives at most three retries and can finish early`() =
        runTest {
            val store = RecordingRetentionStore()
            val exporter =
                object : DiagnosticsArchiveExporter {
                    override suspend fun createArchive(request: DiagnosticsArchiveRequest) = error("Unexpected export")

                    override suspend fun cleanupCache() = Unit
                }
            store.complete = false
            repeat(3) { attempt ->
                assertEquals(ListenableWorker.Result.retry(), trimDiagnosticsHistory(7, store, exporter, attempt))
            }
            assertEquals(ListenableWorker.Result.success(), trimDiagnosticsHistory(7, store, exporter, 3))
            store.complete = true
            assertEquals(ListenableWorker.Result.success(), trimDiagnosticsHistory(7, store, exporter, 1))
        }

    @Test
    fun `retention runs without monitor or VPN lifecycle`() =
        runTest {
            val store = RecordingRetentionStore()

            val cacheDir = Files.createTempDirectory("periodic-retention").toFile()
            try {
                val capture = cacheDir.resolve("expired.pcap").apply { writeText("expired") }
                val archive =
                    cacheDir.resolve("diagnostics-archives/ripdpi-diagnostics-old.zip").apply {
                        parentFile!!.mkdirs()
                        writeText("expired")
                        check(setLastModified(1L))
                    }
                val files =
                    DiagnosticsArchiveFileStore(
                        cacheDir,
                        DiagnosticsArchiveClock { 1_700_000_000_000L },
                        cleanupCaptureStorage = { check(capture.delete()) },
                    )
                val exporter =
                    object : DiagnosticsArchiveExporter {
                        override suspend fun createArchive(request: DiagnosticsArchiveRequest) =
                            error("Unexpected export")

                        override suspend fun cleanupCache() {
                            files.cleanup()
                            files.cleanupPcapFiles()
                        }
                    }
                store.complete = false
                assertEquals(ListenableWorker.Result.retry(), trimDiagnosticsHistory(17, store, exporter, 0))
                assertEquals(listOf(17), store.calls)
                assertFalse(archive.exists())
                assertFalse(capture.exists())
            } finally {
                cacheDir.deleteRecursively()
            }
        }

    private class RecordingRetentionStore : DiagnosticsHistoryRetentionStore {
        val calls = mutableListOf<Int>()
        var complete = true

        override suspend fun trimOldData(retentionDays: Int): Boolean {
            calls += retentionDays
            return complete
        }
    }
}
