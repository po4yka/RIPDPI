package com.poyka.ripdpi.ui.screens.diagnostics.state

import com.poyka.ripdpi.activities.FakeAppSettingsRepository
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsManualScanStartResult
import com.poyka.ripdpi.testsupport.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class DiagnosticsScanDoubleTapTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `a second tap while the first scan start is in flight starts nothing`() =
        runTest {
            val firstStartGate = CompletableDeferred<Unit>()
            var startCalls = 0
            val manager =
                FakeDiagnosticsManager().apply {
                    scanController.onStartScan = { pathMode, _ ->
                        startCalls += 1
                        firstStartGate.await()
                        DiagnosticsManualScanStartResult.Started("session-${pathMode.name}")
                    }
                }
            val viewModel =
                createDiagnosticsViewModel(RuntimeEnvironment.getApplication(), manager, FakeAppSettingsRepository())
            val collector = backgroundScope.launch { viewModel.uiState.collect {} }
            advanceUntilIdle()

            viewModel.scanActions.startRawScan()
            runCurrent()
            viewModel.scanActions.startRawScan()
            runCurrent()
            firstStartGate.complete(Unit)
            advanceUntilIdle()

            assertEquals(1, startCalls)
            collector.cancel()
        }
}
