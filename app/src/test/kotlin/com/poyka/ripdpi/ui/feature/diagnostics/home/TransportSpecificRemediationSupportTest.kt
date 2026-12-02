package com.poyka.ripdpi.ui.feature.diagnostics.home

import com.poyka.ripdpi.activities.FakeStringResolver
import com.poyka.ripdpi.data.network.DirectModeReasonCode
import com.poyka.ripdpi.data.network.DirectModeVerdictResult
import com.poyka.ripdpi.data.network.DirectTransportClass
import com.poyka.ripdpi.diagnostics.model.StrategyProbeCompletionKind
import com.poyka.ripdpi.ui.feature.connection.config.TransportRemediationKind
import com.poyka.ripdpi.ui.feature.diagnostics.DiagnosticsUiFactorySupport
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsProfileOptionUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsRemediationActionKindUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsSessionRowUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsStrategyProbeRecommendationUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsStrategyProbeReportUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import com.poyka.ripdpi.ui.feature.diagnostics.model.StrategyProbeSuiteQuickV1
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class TransportSpecificRemediationSupportTest {
    @Test
    fun `transport remediation returns owned stack action when verdict requires owned stack`() {
        assertEquals(
            TransportRemediationKind.OWNED_STACK_ACTION,
            recommendTransportRemediation(
                result = DirectModeVerdictResult.OWNED_STACK_ONLY,
                reasonCode = DirectModeReasonCode.OWNED_STACK_REQUIRED,
                transportClass = null,
            ),
        )
    }

    @Test
    fun `transport remediation prefers browser fallback when TLS failure points away from QUIC`() {
        assertEquals(
            TransportRemediationKind.BROWSER_FALLBACK,
            recommendTransportRemediation(
                result = DirectModeVerdictResult.NO_DIRECT_SOLUTION,
                reasonCode = DirectModeReasonCode.TCP_POST_CLIENT_HELLO_FAILURE,
                transportClass = DirectTransportClass.SNI_TLS_SUSPECT,
            ),
        )
    }

    @Test
    fun `a failure after ClientHello alone does not recommend browser fallback`() {
        assertEquals(
            TransportRemediationKind.NO_RELIABLE_RELAY_HINT,
            recommendTransportRemediation(
                result = DirectModeVerdictResult.NO_DIRECT_SOLUTION,
                reasonCode = DirectModeReasonCode.TCP_POST_CLIENT_HELLO_FAILURE,
                transportClass = null,
            ),
        )
    }

    @Test
    fun `transport remediation falls back to no reliable hint when evidence is absent`() {
        assertEquals(
            TransportRemediationKind.NO_RELIABLE_RELAY_HINT,
            recommendTransportRemediation(
                result = DirectModeVerdictResult.NO_DIRECT_SOLUTION,
                reasonCode = DirectModeReasonCode.UNKNOWN_DIRECT_FAILURE,
                transportClass = null,
            ),
        )
    }

    @Test
    fun `transport remediation prefers quic fallback when saved evidence shows udp relay health`() {
        assertEquals(
            TransportRemediationKind.QUIC_FALLBACK,
            recommendTransportRemediation(
                result = DirectModeVerdictResult.NO_DIRECT_SOLUTION,
                reasonCode = DirectModeReasonCode.UNKNOWN_DIRECT_FAILURE,
                transportClass = null,
                evidence =
                    TransportRemediationEvidence(
                        quicUsable = true,
                        udpUsable = true,
                    ),
            ),
        )
    }

    @Test
    fun `scan remediation ladder opens mode editor for browser relay fallback`() {
        val support = DiagnosticsUiFactorySupport(RuntimeEnvironment.getApplication())

        val ladder =
            support.buildScanRemediationLadder(
                selectedProfile =
                    DiagnosticsProfileOptionUiModel(
                        id = "automatic-probing",
                        name = "Automatic probing",
                        source = "bundled",
                        kind = com.poyka.ripdpi.diagnostics.model.ScanKind.STRATEGY_PROBE,
                        strategyProbeSuiteId = StrategyProbeSuiteQuickV1,
                    ),
                workflowRestriction = null,
                resolverRecommendation = null,
                strategyProbeReport =
                    DiagnosticsStrategyProbeReportUiModel(
                        suiteId = StrategyProbeSuiteQuickV1,
                        suiteLabel = "Quick",
                        summaryMetrics = persistentListOf(),
                        completionKind = StrategyProbeCompletionKind.NORMAL,
                        recommendation =
                            DiagnosticsStrategyProbeRecommendationUiModel(
                                headline = "No winner",
                                rationale = "No winner",
                                fields = persistentListOf(),
                                signature = persistentListOf(),
                            ),
                        families = persistentListOf(),
                    ),
                latestSession =
                    DiagnosticsSessionRowUiModel(
                        id = "session-1",
                        profileId = "automatic-probing",
                        title = "Latest session",
                        subtitle = "VPN · now",
                        pathMode = "IN_PATH",
                        serviceMode = "VPN",
                        status = "completed",
                        startedAtLabel = "now",
                        summary = "Direct mode failed",
                        metrics = persistentListOf(),
                        tone = DiagnosticsTone.Warning,
                        directModeResult = DirectModeVerdictResult.NO_DIRECT_SOLUTION,
                        directModeReasonCode = DirectModeReasonCode.TCP_POST_CLIENT_HELLO_FAILURE,
                        directTransportClass = DirectTransportClass.SNI_TLS_SUSPECT,
                    ),
            )

        assertNotNull(ladder)
        assertEquals(
            DiagnosticsRemediationActionKindUiModel.OPEN_MODE_EDITOR,
            ladder?.primaryAction?.kind,
        )
    }

    @Test
    fun `home remediation ladder opens mode editor for quic relay fallback`() {
        val ladder =
            FakeStringResolver().buildHomeRemediationLadder(
                commandLineBlocked = false,
                fingerprintMismatch = false,
                latestOutcome =
                    StatusDiagnosticsLatestAuditUiState(
                        headline = "No direct solution",
                        summary = "Direct mode unavailable",
                        actionable = true,
                        directModeResult = DirectModeVerdictResult.NO_DIRECT_SOLUTION,
                        directModeReasonCode = DirectModeReasonCode.UNKNOWN_DIRECT_FAILURE,
                        transportRemediationEvidence =
                            TransportRemediationEvidence(
                                quicUsable = true,
                                udpUsable = true,
                            ),
                    ),
            )

        assertNotNull(ladder)
        assertEquals(
            DiagnosticsRemediationActionKindUiModel.OPEN_MODE_EDITOR,
            ladder?.primaryAction?.kind,
        )
    }

    @Test
    fun `transport remediation returns domestic direct relay foreign when IP is blocked`() {
        assertEquals(
            TransportRemediationKind.DOMESTIC_DIRECT_RELAY_FOREIGN,
            recommendTransportRemediation(
                result = DirectModeVerdictResult.NO_DIRECT_SOLUTION,
                reasonCode = DirectModeReasonCode.IP_BLOCKED,
                transportClass = DirectTransportClass.IP_BLOCK_SUSPECT,
            ),
        )
    }

    @Test
    fun `config relay preset suggestion emits domestic direct relay foreign reason when ip blocked`() {
        val kind =
            recommendTransportRemediation(
                result = DirectModeVerdictResult.NO_DIRECT_SOLUTION,
                reasonCode = DirectModeReasonCode.IP_BLOCKED,
                transportClass = DirectTransportClass.IP_BLOCK_SUSPECT,
            )
        assertEquals(TransportRemediationKind.DOMESTIC_DIRECT_RELAY_FOREIGN, kind)

        val suggestion =
            com.poyka.ripdpi.ui.feature.connection.config.resolveRelayPresetSuggestion(
                heuristicSuggestion =
                    com.poyka.ripdpi.data.RelayPresetSuggestion(
                        preset =
                            com.poyka.ripdpi.data.RelayPresetDefinition(
                                id = "ru-mobile-relay",
                                title = "Russian mobile relay",
                            ),
                        reason = "heuristic only",
                    ),
                serviceTelemetry =
                    com.poyka.ripdpi.data
                        .ServiceTelemetrySnapshot(),
                capabilityRecords = emptyList(),
                transportRemediation = kind,
            )
        assertTrue(
            "domestic-relay reason must mention foreign-destination relay",
            suggestion?.reason?.contains("foreign-destination") == true ||
                suggestion?.reason?.contains("domestic") == true,
        )
    }

    @Test
    fun `home remediation ladder opens owned stack browser when target is available`() {
        val ladder =
            FakeStringResolver().buildHomeRemediationLadder(
                commandLineBlocked = false,
                fingerprintMismatch = false,
                latestOutcome =
                    StatusDiagnosticsLatestAuditUiState(
                        headline = "Owned stack required",
                        summary = "Direct mode requires owned stack",
                        actionable = true,
                        directModeResult = DirectModeVerdictResult.OWNED_STACK_ONLY,
                        directModeReasonCode = DirectModeReasonCode.OWNED_STACK_REQUIRED,
                        ownedStackLaunchUrl = "https://example.org:443/",
                    ),
            )

        assertNotNull(ladder)
        assertEquals(
            DiagnosticsRemediationActionKindUiModel.OPEN_OWNED_STACK_BROWSER,
            ladder?.primaryAction?.kind,
        )
        assertEquals("https://example.org:443/", ladder?.primaryAction?.targetUrl)
    }
}
