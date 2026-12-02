package com.poyka.ripdpi.ui.screens.diagnostics.state

import com.poyka.ripdpi.activities.FakeAppSettingsRepository
import com.poyka.ripdpi.diagnostics.domain.DiagnosticProfile
import com.poyka.ripdpi.diagnostics.model.DiagnosticProfileFamily
import com.poyka.ripdpi.diagnostics.model.DiagnosticsProfileProjection
import com.poyka.ripdpi.diagnostics.model.ScanKind
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsManualScanStartResult
import com.poyka.ripdpi.testsupport.MainDispatcherRule
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSection
import com.poyka.ripdpi.ui.screens.diagnostics.state.session.SelectiveMatrixProfileId
import com.poyka.ripdpi.ui.screens.diagnostics.state.session.canOpenSelectiveMatrix
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class DiagnosticsSelectiveMatrixLaunchTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun toolsOpensTheMatrixWithoutStartingUntilTheUserChoosesAPath() =
        runTest {
            val manager = FakeDiagnosticsManager()
            val defaultProfile =
                DiagnosticProfile(
                    "default",
                    "Default",
                    "bundled",
                    1,
                    request = DiagnosticsProfileProjection(ScanKind.CONNECTIVITY, DiagnosticProfileFamily.GENERAL),
                    updatedAt = 0L,
                )
            manager.profilesState.value = listOf(defaultProfile)
            val started = mutableListOf<Pair<ScanPathMode, String?>>()
            var cancelled = false
            manager.scanController.onStartScan = { path, id ->
                started += path to id
                DiagnosticsManualScanStartResult.Started("matrix-session")
            }
            manager.scanController.onCancel = { cancelled = true }

            val viewModel =
                createDiagnosticsViewModel(RuntimeEnvironment.getApplication(), manager, FakeAppSettingsRepository())
            backgroundScope.launch { viewModel.uiState.collect {} }
            advanceUntilIdle()
            assertFalse(viewModel.uiState.value.scan.canOpenSelectiveMatrix)
            viewModel.selectionActions.openSelectiveMatrix()
            advanceUntilIdle()
            assertTrue(started.isEmpty())

            manager.profilesState.value += defaultProfile.copy(id = SelectiveMatrixProfileId, name = "Matrix")
            advanceUntilIdle()
            assertTrue(viewModel.uiState.value.scan.canOpenSelectiveMatrix)
            viewModel.selectionActions.openSelectiveMatrix()
            advanceUntilIdle()
            assertTrue(started.isEmpty())
            assertEquals(DiagnosticsSection.Scan, viewModel.uiState.value.selectedSection)
            assertEquals(
                SelectiveMatrixProfileId,
                viewModel.uiState.value.scan.selectedProfile
                    ?.id,
            )
            viewModel.scanActions.startRawScan()
            advanceUntilIdle()
            assertEquals(listOf(ScanPathMode.RAW_PATH to "selective-availability-matrix"), started)
            viewModel.scanActions.cancelScan()
            advanceUntilIdle()
            assertTrue(cancelled)
        }
}
