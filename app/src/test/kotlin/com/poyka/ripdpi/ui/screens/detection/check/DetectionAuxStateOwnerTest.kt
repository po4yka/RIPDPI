package com.poyka.ripdpi.ui.screens.detection.check

import com.poyka.ripdpi.R
import com.poyka.ripdpi.core.detection.CallTransportResult
import com.poyka.ripdpi.core.detection.CategoryResult
import com.poyka.ripdpi.core.detection.CheckExecutionStatus
import com.poyka.ripdpi.core.detection.Verdict
import com.poyka.ripdpi.core.detection.community.CommunityStats
import com.poyka.ripdpi.core.detection.community.CommunityStatsRefreshResult
import com.poyka.ripdpi.platform.SystemAppClock
import com.poyka.ripdpi.testsupport.MainDispatcherRule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DetectionAuxStateOwnerTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val testScope = CoroutineScope(UnconfinedTestDispatcher())

    @After
    fun tearDown() {
        testScope.cancel()
    }

    private fun reducer(
        initial: DetectionCheckUiState = DetectionCheckUiState(),
    ): Pair<MutableStateFlow<DetectionCheckUiState>, DetectionCheckStateReducer> {
        val flow = MutableStateFlow(initial)
        return flow to DetectionCheckStateReducer(flow)
    }

    @Test
    fun `observeDetectionSettings folds flags and reformats existing result`() =
        runTest {
            val result = detectionResult(Verdict.NOT_DETECTED)
            val (flow, red) = reducer(DetectionCheckUiState(result = result))
            val owner =
                DetectionAuxStateOwner(
                    scope = testScope,
                    reducer = red,
                    appSettingsRepository =
                        FakeDetectionAppSettingsRepository(
                            com.poyka.ripdpi.proto.AppSettings
                                .getDefaultInstance()
                                .toBuilder()
                                .apply {
                                    detectionCheckPrivacyModeEnabled = true
                                    detectionCheckDebugModeEnabled = true
                                    detectionCheckCdnPullingEnabled = true
                                }.build(),
                        ),
                    networkFingerprintProvider = FakeNetworkFingerprintProvider(),
                    historyStore = FakeDetectionHistoryRepository(),
                    communityStatsRepository = FakeCommunityStatsRepository(),
                    detectionCheckPreferences = FakeDetectionCheckPreferenceStore(),
                    clock = SystemAppClock,
                )

            owner.observeDetectionSettings()
            advanceUntilIdle()

            assertTrue(flow.value.privacyModeEnabled)
            assertTrue(flow.value.debugModeEnabled)
            assertTrue(flow.value.cdnPullingEnabled)
            assertTrue(flow.value.reportText != null)
            assertTrue(flow.value.debugReportText != null)
        }

    @Test
    fun `observeDetectionSettings leaves debugReport null when no result`() =
        runTest {
            val (flow, red) = reducer()
            val owner =
                DetectionAuxStateOwner(
                    scope = testScope,
                    reducer = red,
                    appSettingsRepository = FakeDetectionAppSettingsRepository(),
                    networkFingerprintProvider = FakeNetworkFingerprintProvider(),
                    historyStore = FakeDetectionHistoryRepository(),
                    communityStatsRepository = FakeCommunityStatsRepository(),
                    detectionCheckPreferences = FakeDetectionCheckPreferenceStore(),
                    clock = SystemAppClock,
                )

            owner.observeDetectionSettings()
            advanceUntilIdle()

            assertNull(flow.value.reportText)
            assertNull(flow.value.debugReportText)
        }

    @Test
    fun `loadCommunityState only writes when stats non-null`() =
        runTest {
            val (flow, red) = reducer()
            val withNull =
                DetectionAuxStateOwner(
                    scope = testScope,
                    reducer = red,
                    appSettingsRepository = FakeDetectionAppSettingsRepository(),
                    networkFingerprintProvider = FakeNetworkFingerprintProvider(),
                    historyStore = FakeDetectionHistoryRepository(),
                    communityStatsRepository = FakeCommunityStatsRepository(cachedOrLocal = null),
                    detectionCheckPreferences = FakeDetectionCheckPreferenceStore(),
                    clock = SystemAppClock,
                )
            withNull.loadCommunityState()
            advanceUntilIdle()
            assertNull(flow.value.communityStats)

            val (flow2, red2) = reducer()
            val withStats =
                DetectionAuxStateOwner(
                    scope = testScope,
                    reducer = red2,
                    appSettingsRepository = FakeDetectionAppSettingsRepository(),
                    networkFingerprintProvider = FakeNetworkFingerprintProvider(),
                    historyStore = FakeDetectionHistoryRepository(),
                    communityStatsRepository =
                        FakeCommunityStatsRepository(cachedOrLocal = CommunityStats(totalReports = 3)),
                    detectionCheckPreferences = FakeDetectionCheckPreferenceStore(),
                    clock = SystemAppClock,
                )
            withStats.loadCommunityState()
            advanceUntilIdle()
            assertEquals(3, flow2.value.communityStats?.totalReports)
        }

    @Test
    fun `refreshCommunityStats applies local then remote override and clears loading`() =
        runTest {
            val (flow, red) = reducer()
            val owner =
                DetectionAuxStateOwner(
                    scope = testScope,
                    reducer = red,
                    appSettingsRepository = FakeDetectionAppSettingsRepository(),
                    networkFingerprintProvider = FakeNetworkFingerprintProvider(),
                    historyStore = FakeDetectionHistoryRepository(),
                    communityStatsRepository =
                        FakeCommunityStatsRepository(
                            refreshResult =
                                CommunityStatsRefreshResult(
                                    localStats = CommunityStats(totalReports = 1),
                                    remoteStats = CommunityStats(totalReports = 9),
                                    remoteError = null,
                                ),
                        ),
                    detectionCheckPreferences = FakeDetectionCheckPreferenceStore(),
                    clock = SystemAppClock,
                )

            owner.refreshCommunityStats()
            advanceUntilIdle()

            assertEquals(9, flow.value.communityStats?.totalReports)
            assertFalse(flow.value.communityStatsLoading)
            assertNull(flow.value.communityStatsError)
        }

    @Test
    fun `refreshCommunityStats sets error only when no existing stats on null remote`() =
        runTest {
            val (flow, red) =
                reducer(DetectionCheckUiState(communityStats = CommunityStats(totalReports = 4)))
            val owner =
                DetectionAuxStateOwner(
                    scope = testScope,
                    reducer = red,
                    appSettingsRepository = FakeDetectionAppSettingsRepository(),
                    networkFingerprintProvider = FakeNetworkFingerprintProvider(),
                    historyStore = FakeDetectionHistoryRepository(),
                    communityStatsRepository =
                        FakeCommunityStatsRepository(
                            refreshResult =
                                CommunityStatsRefreshResult(
                                    localStats = CommunityStats(totalReports = 4),
                                    remoteStats = null,
                                    remoteError = IllegalStateException("boom"),
                                ),
                        ),
                    detectionCheckPreferences = FakeDetectionCheckPreferenceStore(),
                    clock = SystemAppClock,
                )

            owner.refreshCommunityStats()
            advanceUntilIdle()

            assertNull(flow.value.communityStatsError)
            assertFalse(flow.value.communityStatsLoading)
        }

    @Test
    fun `refreshCommunityStats exception path sets error only when no existing stats`() =
        runTest {
            val (flow, red) = reducer()
            val owner =
                DetectionAuxStateOwner(
                    scope = testScope,
                    reducer = red,
                    appSettingsRepository = FakeDetectionAppSettingsRepository(),
                    networkFingerprintProvider = FakeNetworkFingerprintProvider(),
                    historyStore = FakeDetectionHistoryRepository(),
                    communityStatsRepository =
                        FakeCommunityStatsRepository(refreshThrows = IllegalStateException()),
                    detectionCheckPreferences = FakeDetectionCheckPreferenceStore(),
                    clock = SystemAppClock,
                )

            owner.refreshCommunityStats()
            advanceUntilIdle()

            // A message-less exception must still produce a visible error.
            assertEquals(R.string.error_user_generic, flow.value.communityStatsError)
            assertFalse(flow.value.communityStatsLoading)
        }

    @Test
    fun `refreshCommunityStats rethrows cancellation`() =
        runTest {
            val (flow, red) = reducer()
            val owner =
                DetectionAuxStateOwner(
                    scope = testScope,
                    reducer = red,
                    appSettingsRepository = FakeDetectionAppSettingsRepository(),
                    networkFingerprintProvider = FakeNetworkFingerprintProvider(),
                    historyStore = FakeDetectionHistoryRepository(),
                    communityStatsRepository =
                        FakeCommunityStatsRepository(refreshThrows = CancellationException("cancel")),
                    detectionCheckPreferences = FakeDetectionCheckPreferenceStore(),
                    clock = SystemAppClock,
                )

            owner.refreshCommunityStats()
            advanceUntilIdle()

            // Cancellation must not be converted into an error state.
            assertNull(flow.value.communityStatsError)
        }

    @Test
    fun `dismissOnboarding marks shown and clears flag`() =
        runTest {
            val (flow, red) = reducer(DetectionCheckUiState(showOnboarding = true))
            val prefs = FakeDetectionCheckPreferenceStore()
            val owner =
                DetectionAuxStateOwner(
                    scope = testScope,
                    reducer = red,
                    appSettingsRepository = FakeDetectionAppSettingsRepository(),
                    networkFingerprintProvider = FakeNetworkFingerprintProvider(),
                    historyStore = FakeDetectionHistoryRepository(),
                    communityStatsRepository = FakeCommunityStatsRepository(),
                    detectionCheckPreferences = prefs,
                    clock = SystemAppClock,
                )

            owner.dismissOnboarding()

            assertEquals(1, prefs.markOnboardingShownCount)
            assertFalse(flow.value.showOnboarding)
        }

    @Test
    fun `saveToHistory uses fingerprint scope key and reloads history`() =
        runTest {
            val (_, red) = reducer()
            val history = FakeDetectionHistoryRepository()
            val networkProvider = FakeNetworkFingerprintProvider(wifiFingerprint())
            val owner =
                DetectionAuxStateOwner(
                    scope = testScope,
                    reducer = red,
                    appSettingsRepository = FakeDetectionAppSettingsRepository(),
                    networkFingerprintProvider = networkProvider,
                    historyStore = history,
                    communityStatsRepository = FakeCommunityStatsRepository(),
                    detectionCheckPreferences = FakeDetectionCheckPreferenceStore(),
                    clock = SystemAppClock,
                )

            owner.saveToHistory(detectionResult(Verdict.NOT_DETECTED), score = 80)
            advanceUntilIdle()

            assertEquals(1, history.saved.size)
            assertEquals("wifi/wifi", history.saved.first().networkSummary)
            assertEquals(80, history.saved.first().stealthScore)
            assertTrue(history.saved.first().measurementsComplete)
            assertEquals(1, networkProvider.captureCount)
            assertTrue(history.loadLatestCount >= 1)
        }

    @Test
    fun `saveToHistory falls back to Unknown summary when no fingerprint`() =
        runTest {
            val (_, red) = reducer()
            val history = FakeDetectionHistoryRepository()
            val owner =
                DetectionAuxStateOwner(
                    scope = testScope,
                    reducer = red,
                    appSettingsRepository = FakeDetectionAppSettingsRepository(),
                    networkFingerprintProvider = FakeNetworkFingerprintProvider(null),
                    historyStore = history,
                    communityStatsRepository = FakeCommunityStatsRepository(),
                    detectionCheckPreferences = FakeDetectionCheckPreferenceStore(),
                    clock = SystemAppClock,
                )

            owner.saveToHistory(detectionResult(Verdict.NOT_DETECTED), score = 10)
            advanceUntilIdle()

            assertEquals("unknown", history.saved.first().networkFingerprint)
            assertEquals("Unknown", history.saved.first().networkSummary)
        }

    @Test
    fun `saved history preserves incomplete measurements without inventing a new verdict`() =
        runTest {
            val (_, red) = reducer()
            val history = FakeDetectionHistoryRepository()
            val owner =
                DetectionAuxStateOwner(
                    scope = testScope,
                    reducer = red,
                    appSettingsRepository = FakeDetectionAppSettingsRepository(),
                    networkFingerprintProvider = FakeNetworkFingerprintProvider(),
                    historyStore = history,
                    communityStatsRepository = FakeCommunityStatsRepository(),
                    detectionCheckPreferences = FakeDetectionCheckPreferenceStore(),
                    clock = SystemAppClock,
                )
            val missing =
                CategoryResult(
                    name = "Network check",
                    detected = false,
                    findings = emptyList(),
                    executionStatus = CheckExecutionStatus.INCONCLUSIVE,
                )
            val base = detectionResult(Verdict.DETECTED)
            for (result in listOf(
                base.copy(timingAnalysis = missing),
                base.copy(webRtcLeak = missing),
                base.copy(callTransport = CallTransportResult(missing)),
            )) {
                owner.saveToHistory(result, score = 100)
                advanceUntilIdle()
            }

            assertEquals(3, history.saved.size)
            assertTrue(history.saved.none { it.measurementsComplete })
            assertTrue(history.saved.all { it.verdict == Verdict.DETECTED.name })
        }
}
