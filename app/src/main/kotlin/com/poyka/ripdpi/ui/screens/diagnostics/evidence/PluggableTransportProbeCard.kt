package com.poyka.ripdpi.ui.screens.diagnostics.evidence

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.components.indicators.StatusIndicator
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsTone
import com.poyka.ripdpi.ui.feature.diagnostics.tools.DiagnosticsPluggableTransportState
import com.poyka.ripdpi.ui.feature.diagnostics.tools.DiagnosticsPluggableTransportToolUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.widgets.diagnosticToolStateLabelRes
import com.poyka.ripdpi.ui.screens.diagnostics.widgets.statusTone
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens
import com.poyka.ripdpi.ui.theme.state.RipDpiCardVariant

@Composable
internal fun PluggableTransportProbeCard(
    tool: DiagnosticsPluggableTransportToolUiModel,
    onRun: () -> Unit,
) {
    val colors = RipDpiThemeTokens.colors
    val spacing = RipDpiThemeTokens.spacing
    RipDpiCard(variant = RipDpiCardVariant.Tonal) {
        StatusIndicator(
            label = stringResource(diagnosticToolStateLabelRes(tool.state)),
            tone = statusTone(tool.state.tone()),
            pulsing = tool.state.running(),
        )
        androidx.compose.material3.Text(
            text = stringResource(R.string.diagnostics_pt_reachability_title),
            style = RipDpiThemeTokens.type.bodyEmphasis,
            color = colors.foreground,
        )
        androidx.compose.material3.Text(
            text =
                tool.errorMessage ?: tool.summaryResId?.let { stringResource(it) }
                    ?: tool.summary.ifBlank { stringResource(R.string.diagnostics_pt_idle) },
            style = RipDpiThemeTokens.type.secondaryBody,
            color = if (tool.errorMessage == null) colors.mutedForeground else colors.destructive,
        )
        if (tool.rows.isNotEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(spacing.xs),
            ) {
                tool.rows.forEach { row ->
                    val label = row.labelResId?.let { stringResource(it) } ?: row.label
                    val status = row.statusResId?.let { stringResource(it) } ?: row.status
                    StatusIndicator(
                        label = "$label: $status",
                        tone = statusTone(row.tone),
                    )
                    androidx.compose.material3.Text(
                        text = row.detailResId?.let { stringResource(it) } ?: row.detail,
                        style = RipDpiThemeTokens.type.monoSmall,
                        color = colors.mutedForeground,
                    )
                }
            }
        }
        RipDpiButton(
            text =
                if (tool.state == DiagnosticsPluggableTransportState.Running) {
                    stringResource(R.string.diagnostics_tool_checking)
                } else {
                    stringResource(R.string.diagnostics_pt_reachability_run)
                },
            enabled = tool.state != DiagnosticsPluggableTransportState.Running && !tool.privacyModeEnabled,
            onClick = onRun,
            variant = RipDpiButtonVariant.Outline,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private fun DiagnosticsPluggableTransportState.tone(): DiagnosticsTone =
    when (this) {
        DiagnosticsPluggableTransportState.Idle -> DiagnosticsTone.Neutral
        DiagnosticsPluggableTransportState.Running -> DiagnosticsTone.Info
        DiagnosticsPluggableTransportState.Complete -> DiagnosticsTone.Neutral
        DiagnosticsPluggableTransportState.Disabled -> DiagnosticsTone.Neutral
        DiagnosticsPluggableTransportState.Failed -> DiagnosticsTone.Negative
    }

private fun DiagnosticsPluggableTransportState.running(): Boolean = this == DiagnosticsPluggableTransportState.Running
