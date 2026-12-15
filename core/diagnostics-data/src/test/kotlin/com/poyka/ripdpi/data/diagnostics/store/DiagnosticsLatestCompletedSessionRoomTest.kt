package com.poyka.ripdpi.data.diagnostics.store

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DiagnosticsLatestCompletedSessionRoomTest : DiagnosticsRoomStoreTestBase() {
    @Test
    fun `recovery includes hidden sessions beyond the timeline window`() =
        runTest {
            val store = RoomDiagnosticsScanRecordStore(db, dao)
            val hidden = scanSession("local", startedAt = 1, finishedAt = null)
            store.upsertScanSession(hidden.copy(status = "running", launchOrigin = "home_detection_local"))
            repeat(51) { index ->
                store.upsertScanSession(hidden.copy(id = "other-$index", status = "running"))
            }
            store.interruptRunningScans("interrupted", 100)
            for (id in listOf("local") + List(51) { "other-$it" }) {
                assertEquals("failed", store.getScanSession(id)?.status)
                assertEquals(100L, store.getScanSession(id)?.finishedAt)
            }
        }

    @Test
    fun `late cancellation cannot overwrite a terminal report`() =
        runTest {
            val store = RoomDiagnosticsScanRecordStore(db, dao)
            val running = scanSession("background", startedAt = 1, finishedAt = null).copy(status = "running")
            store.upsertScanSession(running)
            store.updateRunningSummary(running.id, "stopping")
            assertEquals("stopping", store.getScanSession(running.id)?.summary)
            val completed = running.copy(status = "completed", finishedAt = 2, reportJson = "{}", summary = "done")
            store.upsertScanSession(completed)
            store.updateRunningSummary(running.id, "cancelled")
            assertEquals(completed, store.getScanSession(running.id))
        }

    @Test
    fun `latest completion beats later starts even with an oversized report`() =
        runTest {
            val store = RoomDiagnosticsScanRecordStore(db, dao)
            val oversizedJson = "{\"summary\":\"${"x".repeat(1_500_001)}\"}"
            dao.upsertScanSession(scanSession("old-completion", startedAt = 15, finishedAt = 20))
            dao.upsertScanSession(
                scanSession("latest-completion", startedAt = 10, finishedAt = 25).copy(reportJson = oversizedJson),
            )
            dao.upsertScanSession(
                scanSession(
                    "local-collection",
                    startedAt = 26,
                    finishedAt = 27,
                ).copy(launchOrigin = "home_detection_local"),
            )
            dao.upsertScanSession(scanSession("failed-scan", startedAt = 28, finishedAt = 29).copy(status = "failed"))
            repeat(51) { index ->
                dao.upsertScanSession(
                    scanSession("running-$index", startedAt = 100L + index, finishedAt = null).copy(status = "running"),
                )
            }

            val selected = store.getLatestCompletedScanSession()

            assertEquals("latest-completion", selected?.id)
            assertEquals(25L, selected?.finishedAt)
            assertNull(selected?.reportJson)
        }
}
