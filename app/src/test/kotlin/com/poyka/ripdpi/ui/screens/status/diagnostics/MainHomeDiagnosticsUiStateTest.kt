package com.poyka.ripdpi.ui.screens.status.diagnostics

import com.poyka.ripdpi.R
import com.poyka.ripdpi.activities.FakeStringResolver
import com.poyka.ripdpi.data.AppSettingsSerializer
import com.poyka.ripdpi.data.network.DirectModeReasonCode
import com.poyka.ripdpi.data.network.DirectModeVerdictResult
import com.poyka.ripdpi.data.status.AppStatus
import com.poyka.ripdpi.diagnostics.domain.DiagnosticScanSession
import com.poyka.ripdpi.diagnostics.model.ConnectivityAssessment
import com.poyka.ripdpi.diagnostics.model.ConnectivityAssessmentCode
import com.poyka.ripdpi.diagnostics.model.DirectModeVerdict
import com.poyka.ripdpi.diagnostics.model.home.DiagnosticsHomeCompositeOutcome
import com.poyka.ripdpi.diagnostics.model.home.HomeNetworkCharacterSummary
import com.poyka.ripdpi.diagnostics.model.probe.ConnectivityActivePathCoverage
import com.poyka.ripdpi.diagnostics.model.probe.ConnectivityComparedStage
import com.poyka.ripdpi.diagnostics.model.probe.ConnectivityPathComparison
import com.poyka.ripdpi.diagnostics.model.probe.ConnectivityStageMeasurement
import com.poyka.ripdpi.diagnostics.model.probe.ConnectivityStageOutcome
import com.poyka.ripdpi.ui.feature.connection.runtime.message
import com.poyka.ripdpi.ui.feature.diagnostics.home.StatusConfidenceLevel
import com.poyka.ripdpi.ui.feature.diagnostics.home.StatusDiagnosticsAuditSource
import com.poyka.ripdpi.ui.feature.diagnostics.home.StatusDiagnosticsRunUiStatus
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsRemediationActionKindUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.summary
import com.poyka.ripdpi.ui.feature.home.ConnectionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MainHomeDiagnosticsUiStateTest {
    @Test
    fun `analysis sheet shows paired HTTP outcomes and recovery separately from strategy confidence`() {
        val evidence =
            ConnectivityPathComparison(
                completeRawReports = 1,
                incompleteRawReports = 0,
                activePathCoverage = ConnectivityActivePathCoverage.COMPLETE,
                activePathIsVpn = true,
                stages =
                    listOf(
                        ConnectivityComparedStage(
                            target = "video.example",
                            stage = "http",
                            control = false,
                            raw = ConnectivityStageMeasurement(ConnectivityStageOutcome.FAILED, 1),
                            inPath = ConnectivityStageMeasurement(ConnectivityStageOutcome.SUCCEEDED, 1),
                        ),
                    ),
                httpRecoveredTargets = listOf("video.example"),
            )
        val outcome =
            DiagnosticsHomeCompositeOutcome(
                runId = "audit",
                actionable = false,
                headline = "Analysis",
                summary = "Analysis complete",
                confidenceSummary = "Confidence low (25)",
                connectivityAssessment =
                    ConnectivityAssessment(
                        assessmentCode = ConnectivityAssessmentCode.RAW_NETWORK_SELECTIVE_BLOCKING,
                        assessmentSummary = "Observed pattern",
                        confidence = "medium",
                        pathComparison = evidence,
                    ),
            )
        val state =
            buildHomeDiagnosticsUiState(
                settings = AppSettingsSerializer.defaultValue,
                appStatus = AppStatus.Halted,
                connectionState = ConnectionState.Disconnected,
                runtime = HomeDiagnosticsRuntimeState(latestCompositeOutcome = outcome, analysisSheetVisible = true),
                stringResolver = FakeStringResolver(),
            )
        val sheet = requireNotNull(state.analysisSheet)
        val comparison = requireNotNull(sheet.connectivityComparison)

        assertEquals(StatusConfidenceLevel.LOW, sheet.confidenceLevel)
        assertEquals(R.string.diagnostics_audit_confidence_medium.toString(), comparison.confidence)
        assertEquals(listOf("video.example"), comparison.recoveredTargets)
        assertTrue(comparison.recoveryLabel.contains(R.string.logs_mode_vpn.toString()))
        assertTrue(
            comparison.stageRows
                .single()
                .value
                .contains(R.string.diagnostics_stages_failed.toString()),
        )
        assertTrue(
            comparison.stageRows
                .single()
                .value
                .contains(R.string.diagnostics_stages_succeeded.toString()),
        )
    }

    @Test
    fun `analysis sheet hides sign-in guidance from a different network`() {
        val outcome =
            DiagnosticsHomeCompositeOutcome(
                runId = "audit",
                fingerprintHash = "previous-wifi",
                actionable = false,
                headline = "Analysis",
                summary = "Analysis complete",
                networkCharacter = HomeNetworkCharacterSummary(captivePortalDetected = true, networkValidated = false),
            )

        val state =
            buildHomeDiagnosticsUiState(
                settings = AppSettingsSerializer.defaultValue,
                appStatus = AppStatus.Halted,
                connectionState = ConnectionState.Disconnected,
                runtime =
                    HomeDiagnosticsRuntimeState(
                        latestCompositeOutcome = outcome,
                        currentFingerprintHash = "current-cellular",
                        analysisSheetVisible = true,
                    ),
                stringResolver = FakeStringResolver(),
            )

        assertNull(requireNotNull(state.analysisSheet).localNetworkNotice)
    }

    @Test
    fun `latest composite metadata stays with its run and nullable network match`() {
        val state =
            buildHomeDiagnosticsUiState(
                settings = AppSettingsSerializer.defaultValue,
                appStatus = AppStatus.Halted,
                connectionState = ConnectionState.Disconnected,
                runtime =
                    HomeDiagnosticsRuntimeState(
                        latestCompositeOutcome =
                            DiagnosticsHomeCompositeOutcome(
                                runId = "audit-123",
                                fingerprintHash = "measured-network",
                                actionable = false,
                                headline = "Partial",
                                summary = "One stage failed",
                                confidenceSummary = "Confidence low (25)",
                                coverageSummary = "Partial coverage",
                                completedStageCount = 2,
                                failedStageCount = 1,
                            ),
                        currentFingerprintHash = null,
                    ),
                stringResolver = FakeStringResolver(),
            )
        assertEquals(StatusDiagnosticsAuditSource.Composite, state.latestAudit?.source)
        assertEquals("audit-123", state.latestAudit?.evidenceId)
        assertEquals(StatusConfidenceLevel.LOW, state.latestAudit?.confidenceLevel)
        assertEquals("Partial coverage", state.latestAudit?.coverageSummary)
        assertEquals(null, state.latestAudit?.networkMatches)
    }

    @Test
    fun `quick and full analysis fallbacks describe their actual scope for visible and spoken status`() {
        listOf(
            true to R.string.diagnostics_simple_funnel_verdict_running,
            false to R.string.status_diagnostics_analysis_running,
        ).forEach { (quickScan, message) ->
            val uiState =
                buildHomeDiagnosticsUiState(
                    settings = AppSettingsSerializer.defaultValue,
                    appStatus = AppStatus.Halted,
                    connectionState = ConnectionState.Disconnected,
                    runtime = HomeDiagnosticsRuntimeState(activeRunId = "run", quickScanActive = quickScan),
                    stringResolver = FakeStringResolver(),
                )

            assertEquals(message.toString(), uiState.analysisAction.supportingText)
            assertEquals(message.toString(), uiState.analysisAction.stageAnnouncement)
        }
    }

    @Test
    fun `quick analysis startup keeps generic diagnostics admission copy`() {
        val uiState =
            buildHomeDiagnosticsUiState(
                settings = AppSettingsSerializer.defaultValue,
                appStatus = AppStatus.Halted,
                connectionState = ConnectionState.Disconnected,
                runtime = HomeDiagnosticsRuntimeState(analysisStarting = true, quickScanActive = true),
                stringResolver = FakeStringResolver(),
            )

        assertEquals(R.string.status_diagnostics_analysis_starting.toString(), uiState.analysisAction.supportingText)
        assertEquals(R.string.status_diagnostics_analysis_starting.toString(), uiState.analysisAction.stageAnnouncement)
    }

    @Test
    fun `unknown audit or current network gives explicit rerun reason`() {
        listOf(null to "fp-1", "fp-1" to null).forEach { (auditFingerprint, currentFingerprint) ->
            val uiState =
                buildHomeDiagnosticsUiState(
                    settings = AppSettingsSerializer.defaultValue,
                    appStatus = AppStatus.Halted,
                    connectionState = ConnectionState.Disconnected,
                    runtime =
                        HomeDiagnosticsRuntimeState(
                            latestCompositeOutcome =
                                DiagnosticsHomeCompositeOutcome(
                                    runId = "audit",
                                    fingerprintHash = auditFingerprint,
                                    actionable = true,
                                    headline = "Completed",
                                    summary = "Completed checks",
                                ),
                            currentFingerprintHash = currentFingerprint,
                        ),
                    stringResolver = FakeStringResolver(),
                )
            assertFalse(uiState.verifiedVpnAction.enabled)
            assertEquals(R.string.status_diagnostics_run_again.toString(), uiState.verifiedVpnAction.supportingText)
        }
    }

    @Test
    fun `connected connecting and reconnecting transitions keep verified start disabled with reason`() {
        val states =
            listOf(
                AppStatus.Halted to ConnectionState.Connected,
                AppStatus.Halted to ConnectionState.Connecting,
                AppStatus.Reconnecting to ConnectionState.Disconnected,
                AppStatus.Running to ConnectionState.Disconnected,
            )
        states.forEach { (status, connection) ->
            val uiState =
                buildHomeDiagnosticsUiState(
                    settings = AppSettingsSerializer.defaultValue,
                    appStatus = status,
                    connectionState = connection,
                    runtime =
                        HomeDiagnosticsRuntimeState(
                            latestCompositeOutcome =
                                DiagnosticsHomeCompositeOutcome(
                                    runId = "audit",
                                    fingerprintHash = "fp-1",
                                    actionable = true,
                                    headline = "Completed",
                                    summary = "Completed checks",
                                ),
                            currentFingerprintHash = "fp-1",
                        ),
                    stringResolver = FakeStringResolver(),
                )
            assertFalse(uiState.verifiedVpnAction.enabled)
            assertEquals(
                R.string.status_diagnostics_disconnect_first.toString(),
                uiState.verifiedVpnAction.supportingText,
            )
        }
    }

    @Test
    fun `cancelled analysis start is exposed as a terminal cancelled state`() {
        val uiState =
            buildHomeDiagnosticsUiState(
                settings = AppSettingsSerializer.defaultValue,
                appStatus = AppStatus.Halted,
                connectionState = ConnectionState.Disconnected,
                runtime = HomeDiagnosticsRuntimeState(analysisStartCancelled = true),
                stringResolver = FakeStringResolver(),
            )

        assertEquals(StatusDiagnosticsRunUiStatus.CANCELLED, uiState.analysisRunStatus)
    }

    @Test
    fun `buildHomeDiagnosticsUiState exposes latest manual scan when no composite audit exists`() {
        val uiState =
            buildHomeDiagnosticsUiState(
                settings = AppSettingsSerializer.defaultValue,
                appStatus = AppStatus.Halted,
                connectionState = ConnectionState.Disconnected,
                runtime =
                    HomeDiagnosticsRuntimeState(
                        latestManualDiagnosticSession =
                            DiagnosticScanSession(
                                id = "manual-session",
                                profileId = "default",
                                pathMode = "RAW_PATH",
                                serviceMode = null,
                                status = "completed",
                                summary = "18 completed · 18 healthy",
                                startedAt = 10L,
                                finishedAt = 20L,
                            ),
                    ),
                stringResolver = FakeStringResolver(),
            )

        assertEquals("18 completed · 18 healthy", uiState.latestAudit?.headline)
        assertEquals("default · RAW_PATH", uiState.latestAudit?.summary)
    }

    @Test
    fun `buildHomeDiagnosticsUiState exposes owned stack browser target from composite verdict`() {
        val uiState =
            buildHomeDiagnosticsUiState(
                settings = AppSettingsSerializer.defaultValue,
                appStatus = AppStatus.Halted,
                connectionState = ConnectionState.Disconnected,
                runtime =
                    HomeDiagnosticsRuntimeState(
                        latestCompositeOutcome =
                            DiagnosticsHomeCompositeOutcome(
                                runId = "home-run",
                                fingerprintHash = "fp-1",
                                actionable = true,
                                headline = "Owned stack required",
                                summary = "Open the owned-stack browser.",
                                directModeVerdict =
                                    DirectModeVerdict(
                                        result = DirectModeVerdictResult.OWNED_STACK_ONLY,
                                        reasonCode = DirectModeReasonCode.OWNED_STACK_REQUIRED,
                                        authority = "example.org:443",
                                    ),
                            ),
                        currentFingerprintHash = "fp-1",
                    ),
                stringResolver = FakeStringResolver(),
            )

        assertEquals("https://example.org:443/", uiState.latestAudit?.ownedStackLaunchUrl)
        assertEquals(
            DiagnosticsRemediationActionKindUiModel.OPEN_OWNED_STACK_BROWSER,
            uiState.remediationLadder?.primaryAction?.kind,
        )
        assertEquals("https://example.org:443/", uiState.remediationLadder?.primaryAction?.targetUrl)
    }
}
