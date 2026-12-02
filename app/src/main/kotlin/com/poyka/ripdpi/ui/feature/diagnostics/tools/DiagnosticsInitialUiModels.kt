package com.poyka.ripdpi.ui.feature.diagnostics.tools

import com.poyka.ripdpi.R
import com.poyka.ripdpi.platform.StringResolver
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsAllowlistSniToolUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsByohCompatibilityToolUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsCompressionProbeToolUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDnsAvailabilityToolUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDnsIntegrityToolUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDomainReachabilityToolUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDpiSuiteToolUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsLiveUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsOverviewUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsRknBlockDiagnosisToolUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsShareUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTcp16FatHeaderToolUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsUiState

internal fun initialDiagnosticsDnsIntegrityUiModel(strings: StringResolver) =
    DiagnosticsDnsIntegrityToolUiModel(
        summary = strings.getString(R.string.diagnostics_dns_integrity_idle_summary),
    )

internal fun initialDiagnosticsDnsAvailabilityUiModel(strings: StringResolver) =
    DiagnosticsDnsAvailabilityToolUiModel(
        summary = strings.getString(R.string.diagnostics_dns_availability_idle_summary),
    )

internal fun initialDiagnosticsDomainReachabilityUiModel(strings: StringResolver) =
    DiagnosticsDomainReachabilityToolUiModel(
        summary = strings.getString(R.string.diagnostics_domain_reachability_idle_summary),
    )

internal fun initialDiagnosticsRknBlockDiagnosisUiModel(strings: StringResolver) =
    DiagnosticsRknBlockDiagnosisToolUiModel(
        headline = strings.getString(R.string.diagnostics_rkn_idle_headline),
        confidenceNote = strings.getString(R.string.diagnostics_rkn_idle_confidence_note),
        summary = strings.getString(R.string.diagnostics_rkn_idle_summary),
    )

internal fun initialDiagnosticsCompressionProbeUiModel(strings: StringResolver) =
    DiagnosticsCompressionProbeToolUiModel(
        summary = strings.getString(R.string.diagnostics_compression_idle_summary),
    )

internal fun initialDiagnosticsTcp16FatHeaderUiModel(strings: StringResolver) =
    DiagnosticsTcp16FatHeaderToolUiModel(
        summary = strings.getString(R.string.diagnostics_tcp16_idle_summary),
    )

internal fun initialDiagnosticsAllowlistSniUiModel(strings: StringResolver) =
    DiagnosticsAllowlistSniToolUiModel(
        summary = strings.getString(R.string.diagnostics_allowlist_sni_idle_summary),
    )

internal fun initialDiagnosticsByohUiModel(strings: StringResolver) =
    DiagnosticsByohCompatibilityToolUiModel(
        summary = strings.getString(R.string.diagnostics_byoh_idle_summary),
        requirementsSummary = strings.getString(R.string.diagnostics_byoh_requirements_summary),
    )

internal fun initialDiagnosticsIpv4WhitelistUiModel(strings: StringResolver) =
    DiagnosticsIpv4WhitelistToolUiModel(
        summary = strings.getString(R.string.diagnostics_ipv4_whitelist_idle_summary),
    )

internal fun initialDiagnosticsDpiSuiteUiModel(strings: StringResolver) =
    DiagnosticsDpiSuiteToolUiModel(
        summary = strings.getString(R.string.diagnostics_dpi_suite_idle_summary),
    )

internal fun initialDiagnosticsUiState(strings: StringResolver): DiagnosticsUiState =
    DiagnosticsUiState(
        overview =
            DiagnosticsOverviewUiModel(
                headline = strings.getString(R.string.diagnostics_headline_no_data),
                body = strings.getString(R.string.diagnostics_body_idle),
            ),
        live =
            DiagnosticsLiveUiModel(
                statusLabel = strings.getString(R.string.diagnostics_metric_idle),
                freshnessLabel = strings.getString(R.string.diagnostics_live_no_telemetry),
                headline = strings.getString(R.string.diagnostics_live_headline_standby),
                body = strings.getString(R.string.diagnostics_live_body_waiting),
                signalLabel = strings.getString(R.string.diagnostics_live_no_transfer),
                eventSummaryLabel = strings.getString(R.string.diagnostics_live_feed_quiet),
            ),
        share =
            DiagnosticsShareUiModel(
                previewTitle = strings.getString(R.string.diagnostics_share_title),
                previewBody = strings.getString(R.string.diagnostics_share_no_session),
            ),
    )
