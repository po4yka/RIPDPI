package com.poyka.ripdpi.diagnostics

import com.poyka.ripdpi.data.diagnostics.store.DiagnosticsHistoryRetentionStore
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveClock
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveExporter
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveFileStore
import com.poyka.ripdpi.diagnostics.export.DiagnosticsArchiveRequest
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.nio.file.Files

class DiagnosticsRetentionWorkerTest {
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
                trimDiagnosticsHistory(17, store, exporter)
                assertEquals(listOf(17), store.calls)
                assertFalse(archive.exists())
                assertFalse(capture.exists())
            } finally {
                cacheDir.deleteRecursively()
            }
        }

    private class RecordingRetentionStore : DiagnosticsHistoryRetentionStore {
        val calls = mutableListOf<Int>()

        override suspend fun trimOldData(retentionDays: Int) {
            calls += retentionDays
        }
    }
}
