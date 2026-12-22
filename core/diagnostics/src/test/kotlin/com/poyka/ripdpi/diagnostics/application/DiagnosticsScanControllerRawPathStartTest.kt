package com.poyka.ripdpi.diagnostics.application

import com.poyka.ripdpi.data.DiagnosticsInPathRouteLease
import com.poyka.ripdpi.data.InPathRouteLeaseAcquisition
import com.poyka.ripdpi.data.InPathRouteUnavailableReason
import com.poyka.ripdpi.data.diagnostics.DiagnosticsScanRuntimeCoordinator
import com.poyka.ripdpi.data.status.RawPathExecutionResult
import com.poyka.ripdpi.diagnostics.contract.profile.seedDefaultProfile
import com.poyka.ripdpi.diagnostics.evidence.context.FakeAppSettingsRepository
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsContextProvider
import com.poyka.ripdpi.diagnostics.evidence.context.FakeDiagnosticsHistoryStores
import com.poyka.ripdpi.diagnostics.evidence.context.FakeNetworkDiagnosticsBridgeFactory
import com.poyka.ripdpi.diagnostics.evidence.context.FakeNetworkMetadataProvider
import com.poyka.ripdpi.diagnostics.evidence.context.FakeServiceStateStore
import com.poyka.ripdpi.diagnostics.evidence.context.TestContext
import com.poyka.ripdpi.diagnostics.evidence.context.completedRawPathExecutionResult
import com.poyka.ripdpi.diagnostics.evidence.context.diagnosticsTestJson
import com.poyka.ripdpi.diagnostics.export.createDiagnosticsServices
import com.poyka.ripdpi.diagnostics.model.ScanPathMode
import com.poyka.ripdpi.diagnostics.model.scan.DiagnosticsManualScanStartResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DiagnosticsScanControllerRawPathStartTest {
    private val json = diagnosticsTestJson()

    @Test
    fun `raw-path scan starts bridge inside raw path runner`() =
        runTest {
            val stores = FakeDiagnosticsHistoryStores().apply { seedDefaultProfile(json) }
            val bridgeFactory = FakeNetworkDiagnosticsBridgeFactory(json)
            var rawPathRunnerEntered = false
            val runtimeCoordinator =
                object : DiagnosticsScanRuntimeCoordinator {
                    override suspend fun runBackgroundRawPathScan(block: suspend () -> Unit) = runRawPathScan(block)

                    override suspend fun acquireInPathRouteLease(): InPathRouteLeaseAcquisition =
                        InPathRouteLeaseAcquisition.Unavailable(InPathRouteUnavailableReason.RuntimeAbsent)

                    override fun validateInPathRouteLease(
                        lease: DiagnosticsInPathRouteLease,
                    ): InPathRouteLeaseAcquisition.Unavailable =
                        InPathRouteLeaseAcquisition.Unavailable(InPathRouteUnavailableReason.RuntimeAbsent)

                    override suspend fun runRawPathScan(block: suspend () -> Unit): RawPathExecutionResult {
                        rawPathRunnerEntered = true
                        assertNull(bridgeFactory.bridge.startedRequestJson)
                        block()
                        assertTrue(bridgeFactory.bridge.startedRequestJson != null)
                        return completedRawPathExecutionResult()
                    }

                    override suspend fun runAutomaticRawPathScan(block: suspend () -> Unit): RawPathExecutionResult {
                        block()
                        return completedRawPathExecutionResult()
                    }
                }
            val services =
                createDiagnosticsServices(
                    context = TestContext(),
                    appSettingsRepository = FakeAppSettingsRepository(),
                    stores = stores,
                    networkMetadataProvider = FakeNetworkMetadataProvider(),
                    diagnosticsContextProvider = FakeDiagnosticsContextProvider(),
                    networkDiagnosticsBridgeFactory = bridgeFactory,
                    runtimeCoordinator = runtimeCoordinator,
                    serviceStateStore = FakeServiceStateStore(),
                    scope = backgroundScope,
                    controllerScope = this,
                    json = json,
                )

            val result = services.scanController.startScan(ScanPathMode.RAW_PATH)
            assertTrue(result is DiagnosticsManualScanStartResult.Started)
            val sessionId = (result as DiagnosticsManualScanStartResult.Started).sessionId
            advanceUntilIdle()

            assertTrue(rawPathRunnerEntered)
            assertEquals("completed", stores.getScanSession(sessionId)?.status)
        }
}
