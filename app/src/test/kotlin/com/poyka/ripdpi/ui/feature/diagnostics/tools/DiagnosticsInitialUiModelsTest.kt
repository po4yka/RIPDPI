package com.poyka.ripdpi.ui.feature.diagnostics.tools

import com.poyka.ripdpi.R
import com.poyka.ripdpi.activities.FakeStringResolver
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDpiToolsUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsLiveUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsOverviewUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsShareUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.summary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticsInitialUiModelsTest {
    @Test
    fun `ui model defaults do not embed English fallback copy`() {
        val dpiTools = DiagnosticsDpiToolsUiModel()
        val embeddedCopy =
            listOf(
                dpiTools.dnsIntegrity.summary,
                dpiTools.dnsAvailability.summary,
                dpiTools.domainReachability.summary,
                dpiTools.rknBlockDiagnosis.headline,
                dpiTools.rknBlockDiagnosis.confidenceNote,
                dpiTools.rknBlockDiagnosis.summary,
                dpiTools.compressionProbe.summary,
                dpiTools.tcp16FatHeader.summary,
                dpiTools.allowlistSni.summary,
                dpiTools.byohCompatibility.summary,
                dpiTools.byohCompatibility.requirementsSummary,
                dpiTools.dpiSuite.summary,
                DiagnosticsIpv4WhitelistToolUiModel().summary,
                DiagnosticsOverviewUiModel().headline,
                DiagnosticsOverviewUiModel().body,
                DiagnosticsLiveUiModel().statusLabel,
                DiagnosticsLiveUiModel().freshnessLabel,
                DiagnosticsLiveUiModel().headline,
                DiagnosticsLiveUiModel().body,
                DiagnosticsLiveUiModel().signalLabel,
                DiagnosticsLiveUiModel().eventSummaryLabel,
                DiagnosticsShareUiModel().previewTitle,
                DiagnosticsShareUiModel().previewBody,
            )

        assertTrue(embeddedCopy.all(String::isEmpty))
    }

    @Test
    fun `initial states resolve fallback copy through string resources`() {
        val strings = FakeStringResolver()
        val actual =
            listOf(
                initialDiagnosticsDnsIntegrityUiModel(strings).summary,
                initialDiagnosticsDnsAvailabilityUiModel(strings).summary,
                initialDiagnosticsDomainReachabilityUiModel(strings).summary,
                initialDiagnosticsRknBlockDiagnosisUiModel(strings).headline,
                initialDiagnosticsRknBlockDiagnosisUiModel(strings).confidenceNote,
                initialDiagnosticsRknBlockDiagnosisUiModel(strings).summary,
                initialDiagnosticsCompressionProbeUiModel(strings).summary,
                initialDiagnosticsTcp16FatHeaderUiModel(strings).summary,
                initialDiagnosticsAllowlistSniUiModel(strings).summary,
                initialDiagnosticsByohUiModel(strings).summary,
                initialDiagnosticsByohUiModel(strings).requirementsSummary,
                initialDiagnosticsIpv4WhitelistUiModel(strings).summary,
                initialDiagnosticsDpiSuiteUiModel(strings).summary,
            )
        val expected =
            listOf(
                R.string.diagnostics_dns_integrity_idle_summary,
                R.string.diagnostics_dns_availability_idle_summary,
                R.string.diagnostics_domain_reachability_idle_summary,
                R.string.diagnostics_rkn_idle_headline,
                R.string.diagnostics_rkn_idle_confidence_note,
                R.string.diagnostics_rkn_idle_summary,
                R.string.diagnostics_compression_idle_summary,
                R.string.diagnostics_tcp16_idle_summary,
                R.string.diagnostics_allowlist_sni_idle_summary,
                R.string.diagnostics_byoh_idle_summary,
                R.string.diagnostics_byoh_requirements_summary,
                R.string.diagnostics_ipv4_whitelist_idle_summary,
                R.string.diagnostics_dpi_suite_idle_summary,
            ).map(Int::toString)

        assertEquals(expected, actual)
    }

    @Test
    fun `diagnostics root initial state is resource backed`() {
        val initial = initialDiagnosticsUiState(FakeStringResolver())

        assertEquals(R.string.diagnostics_headline_no_data.toString(), initial.overview.headline)
        assertEquals(R.string.diagnostics_live_headline_standby.toString(), initial.live.headline)
        assertEquals(R.string.diagnostics_share_title.toString(), initial.share.previewTitle)
    }
}
