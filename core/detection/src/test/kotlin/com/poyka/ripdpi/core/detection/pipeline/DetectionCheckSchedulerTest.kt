package com.poyka.ripdpi.core.detection.pipeline

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.util.Log
import com.poyka.ripdpi.core.detection.BypassResult
import com.poyka.ripdpi.core.detection.CategoryResult
import com.poyka.ripdpi.core.detection.DetectionCheckResult
import com.poyka.ripdpi.core.detection.DetectionCheckRunner
import com.poyka.ripdpi.core.detection.DetectionHistoryEntry
import com.poyka.ripdpi.core.detection.DetectionHistoryRepository
import com.poyka.ripdpi.core.detection.DetectionProgress
import com.poyka.ripdpi.core.detection.DetectionRunnerConfig
import com.poyka.ripdpi.core.detection.R
import com.poyka.ripdpi.core.detection.Verdict
import com.poyka.ripdpi.data.DefaultServiceStateStore
import com.poyka.ripdpi.data.LogTags
import com.poyka.ripdpi.data.network.NetworkFingerprint
import com.poyka.ripdpi.data.network.NetworkFingerprintProvider
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.data.status.Mode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@OptIn(ExperimentalCoroutinesApi::class)
class DetectionCheckSchedulerTest {
    @Test
    fun `same-key underlay handover during check does not save stale result`() =
        runTest {
            val context = RuntimeEnvironment.getApplication()
            val state = DefaultServiceStateStore().apply { setStatus(AppStatus.Running, Mode.VPN) }
            val fingerprint =
                object : NetworkFingerprintProvider {
                    var current = network("wifi").copy(directDnsUnderlayGeneration = 1L)

                    override fun capture(): NetworkFingerprint = current
                }
            val history = mutableListOf<DetectionHistoryEntry>()
            var runs = 0
            val runner =
                object : DetectionCheckRunner {
                    override suspend fun run(
                        context: Context,
                        config: DetectionRunnerConfig,
                        onProgress: (suspend (DetectionProgress) -> Unit)?,
                    ): DetectionCheckResult {
                        runs++
                        fingerprint.current = fingerprint.current.copy(directDnsUnderlayGeneration = 2L)
                        return cleanResult()
                    }
                }
            val scheduler = DetectionCheckScheduler(context, state, fingerprint, runner, recordingHistory(history))

            scheduler.startObserving(context, this)
            advanceUntilIdle()

            assertEquals(1, runs)
            assertTrue(history.isEmpty())
            scheduler.stopObserving()
        }

    @Test
    fun `VPN restart during a check cancels it and runs a fresh check for the new session`() =
        runTest {
            val context = RuntimeEnvironment.getApplication()
            val state = DefaultServiceStateStore().apply { setStatus(AppStatus.Running, Mode.VPN) }
            val fingerprint =
                object : NetworkFingerprintProvider {
                    override fun capture(): NetworkFingerprint = network("wifi")
                }
            val firstCheckGate = CompletableDeferred<Unit>()
            val history = mutableListOf<DetectionHistoryEntry>()
            var runs = 0
            var completedRuns = 0
            val runner =
                object : DetectionCheckRunner {
                    override suspend fun run(
                        context: Context,
                        config: DetectionRunnerConfig,
                        onProgress: (suspend (DetectionProgress) -> Unit)?,
                    ): DetectionCheckResult {
                        runs++
                        if (runs == 1) firstCheckGate.await()
                        completedRuns++
                        return cleanResult()
                    }
                }
            val scheduler = DetectionCheckScheduler(context, state, fingerprint, runner, recordingHistory(history))

            scheduler.startObserving(context, this)
            runCurrent()
            state.setStatus(AppStatus.Halted, Mode.VPN)
            runCurrent()
            state.setStatus(AppStatus.Running, Mode.VPN)
            runCurrent()
            firstCheckGate.complete(Unit)
            advanceUntilIdle()

            assertEquals(2, runs)
            assertEquals(1, completedRuns)
            assertEquals(1, history.size)
            scheduler.stopObserving()
        }

    @Test
    fun `failed background check logs a safe warning and the next check succeeds`() =
        runTest {
            val context = RuntimeEnvironment.getApplication()
            val state = DefaultServiceStateStore().apply { setStatus(AppStatus.Running, Mode.VPN) }
            val fingerprint =
                object : NetworkFingerprintProvider {
                    override fun capture(): NetworkFingerprint = network("wifi")
                }
            val history = mutableListOf<DetectionHistoryEntry>()
            val outcomes =
                ArrayDeque(
                    listOf(
                        Result.failure(IOException("Private network identifier")),
                        Result.success(cleanResult()),
                    ),
                )
            val runner =
                object : DetectionCheckRunner {
                    override suspend fun run(
                        context: Context,
                        config: DetectionRunnerConfig,
                        onProgress: (suspend (DetectionProgress) -> Unit)?,
                    ): DetectionCheckResult = outcomes.removeFirst().getOrThrow()
                }
            val scheduler = DetectionCheckScheduler(context, state, fingerprint, runner, recordingHistory(history))

            scheduler.startObserving(context, this)
            runCurrent()

            val warnings = ShadowLog.getLogsForTag(LogTags.DIAGNOSTICS).filter { it.type == Log.WARN }
            assertEquals(listOf("Background detection check failed"), warnings.map { it.msg })
            assertNull(warnings.single().throwable)
            assertTrue(history.isEmpty())

            state.setStatus(AppStatus.Halted, Mode.VPN)
            runCurrent()
            state.setStatus(AppStatus.Running, Mode.VPN)
            runCurrent()

            assertEquals(1, history.size)
            scheduler.stopObserving()
        }

    @Test
    fun `VPN stop cancels a check started by a network handover`() =
        runTest {
            val context = RuntimeEnvironment.getApplication()
            val state = DefaultServiceStateStore().apply { setStatus(AppStatus.Running, Mode.VPN) }
            val fingerprint =
                object : NetworkFingerprintProvider {
                    override fun capture(): NetworkFingerprint = network("wifi")
                }
            val checkGate = CompletableDeferred<Unit>()
            val handovers = MutableSharedFlow<Unit>()
            var runs = 0
            var completedRuns = 0
            val runner =
                object : DetectionCheckRunner {
                    override suspend fun run(
                        context: Context,
                        config: DetectionRunnerConfig,
                        onProgress: (suspend (DetectionProgress) -> Unit)?,
                    ): DetectionCheckResult {
                        runs++
                        checkGate.await()
                        completedRuns++
                        return cleanResult()
                    }
                }
            val scheduler =
                DetectionCheckScheduler(context, state, fingerprint, runner, recordingHistory(mutableListOf()))

            scheduler.observeNetworkChanges(context, this, handovers)
            runCurrent()
            handovers.emit(Unit)
            runCurrent()
            state.setStatus(AppStatus.Halted, Mode.VPN)
            runCurrent()
            checkGate.complete(Unit)
            advanceUntilIdle()

            assertEquals(1, runs)
            assertEquals(0, completedRuns)
            scheduler.stopObserving()
        }

    @Test
    fun `detected alert is localized and opens the detection check route`() =
        runTest {
            val context = RuntimeEnvironment.getApplication()
            val launcher = ComponentName(context, "com.example.Launcher")
            shadowOf(context.packageManager).apply {
                addActivityIfNotPresent(launcher)
                addIntentFilterForActivity(
                    launcher,
                    IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) },
                )
            }
            val state = DefaultServiceStateStore().apply { setStatus(AppStatus.Running, Mode.VPN) }
            val fingerprint =
                object : NetworkFingerprintProvider {
                    override fun capture(): NetworkFingerprint = network("wifi")
                }
            val runner =
                object : DetectionCheckRunner {
                    override suspend fun run(
                        context: Context,
                        config: DetectionRunnerConfig,
                        onProgress: (suspend (DetectionProgress) -> Unit)?,
                    ): DetectionCheckResult = cleanResult().copy(verdict = Verdict.DETECTED)
                }
            val history = mutableListOf(cleanEntry(network("wifi").scopeKey()))
            val scheduler = DetectionCheckScheduler(context, state, fingerprint, runner, recordingHistory(history))

            scheduler.startObserving(context, this)
            advanceUntilIdle()
            scheduler.stopObserving()

            val notification =
                shadowOf(
                    context.getSystemService(NotificationManager::class.java),
                ).allNotifications.single()
            val title = notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString()
            assertTrue(title, title.startsWith("VPN detected: score "))
            assertEquals(
                "Tap to open Detection check for details and fixes.",
                notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString(),
            )
            assertEquals(R.drawable.ic_notification, notification.smallIcon.resId)
            val opened = shadowOf(notification.contentIntent).savedIntent
            assertEquals(launcher, opened.component)
            assertEquals(Intent.ACTION_VIEW, opened.action)
            assertEquals(Uri.parse("ripdpi://detection-check"), opened.data)
        }

    @Test
    fun `automatic check on VPN start makes no third-party IP lookups`() =
        runTest {
            val context = RuntimeEnvironment.getApplication()
            val state = DefaultServiceStateStore()
            val fingerprint =
                object : NetworkFingerprintProvider {
                    override fun capture(): NetworkFingerprint = network("wifi")
                }
            val configs = mutableListOf<DetectionRunnerConfig>()
            val runner =
                object : DetectionCheckRunner {
                    override suspend fun run(
                        context: Context,
                        config: DetectionRunnerConfig,
                        onProgress: (suspend (DetectionProgress) -> Unit)?,
                    ): DetectionCheckResult {
                        configs += config
                        return cleanResult()
                    }
                }
            val scheduler =
                DetectionCheckScheduler(context, state, fingerprint, runner, recordingHistory(mutableListOf()))

            scheduler.startObserving(context, this)
            state.setStatus(AppStatus.Running, Mode.VPN)
            advanceUntilIdle()

            val config = configs.single()
            assertFalse(config.includeGeoIpCheck)
            assertFalse(config.includeIpComparisonCheck)
            assertFalse(config.includeIcmpSpoofingCheck)
            assertFalse(config.includeCdnPullingCheck)
            assertFalse(config.includeRttTriangulationCheck)
            assertFalse(config.includeCallTransportCheck)
            assertFalse(config.includeBypassCheck)
            scheduler.stopObserving()
        }

    @Test
    fun `first check on a network saves the result without an alert`() =
        runTest {
            val context = RuntimeEnvironment.getApplication()
            val state = DefaultServiceStateStore().apply { setStatus(AppStatus.Running, Mode.VPN) }
            val fingerprint =
                object : NetworkFingerprintProvider {
                    override fun capture(): NetworkFingerprint = network("wifi")
                }
            val runner =
                object : DetectionCheckRunner {
                    override suspend fun run(
                        context: Context,
                        config: DetectionRunnerConfig,
                        onProgress: (suspend (DetectionProgress) -> Unit)?,
                    ): DetectionCheckResult = cleanResult().copy(verdict = Verdict.DETECTED)
                }
            val history = mutableListOf<DetectionHistoryEntry>()
            val scheduler = DetectionCheckScheduler(context, state, fingerprint, runner, recordingHistory(history))

            scheduler.startObserving(context, this)
            advanceUntilIdle()
            scheduler.stopObserving()

            assertEquals(listOf(Verdict.DETECTED.name), history.map { it.verdict })
            assertTrue(
                shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.isEmpty(),
            )
        }

    private fun cleanEntry(networkKey: String) =
        DetectionHistoryEntry(
            networkFingerprint = networkKey,
            networkSummary = "wifi/system",
            timestamp = 0L,
            verdict = Verdict.NOT_DETECTED.name,
            stealthScore = 100,
            measurementsComplete = true,
            evidenceCount = 0,
        )

    private fun network(transport: String) = NetworkFingerprint(transport, true, false, "system", emptyList())

    private fun cleanResult(): DetectionCheckResult {
        val category = CategoryResult("clean", false, emptyList())
        return DetectionCheckResult(
            geoIp = category,
            directSigns = category,
            indirectSigns = category,
            locationSignals = category,
            bypassResult = BypassResult(null, null, null, null, findings = emptyList(), detected = false),
            verdict = Verdict.NOT_DETECTED,
        )
    }

    private fun recordingHistory(entries: MutableList<DetectionHistoryEntry>) =
        object : DetectionHistoryRepository {
            override suspend fun save(entry: DetectionHistoryEntry) {
                entries += entry
            }

            override suspend fun loadLatest(count: Int): List<DetectionHistoryEntry> = entries.take(count)

            override suspend fun findByFingerprint(fingerprint: String): DetectionHistoryEntry? =
                entries.firstOrNull { it.networkFingerprint == fingerprint }

            override suspend fun clear() {
                entries.clear()
            }
        }
}
