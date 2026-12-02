package com.poyka.ripdpi.ui.screens.diagnostics.evidence

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.poyka.ripdpi.R
import com.poyka.ripdpi.ui.components.indicators.StatusIndicator
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDnsIntegrityDomainUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDnsIntegrityDoqUiModel
import com.poyka.ripdpi.ui.feature.diagnostics.model.DiagnosticsDohBootstrapUiModel
import com.poyka.ripdpi.ui.screens.diagnostics.widgets.statusTone
import com.poyka.ripdpi.ui.screens.diagnostics.widgets.tone
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens

@Composable
internal fun DnsIntegrityDomainRows(rows: List<DiagnosticsDnsIntegrityDomainUiModel>) {
    val colors = RipDpiThemeTokens.colors
    val spacing = RipDpiThemeTokens.spacing
    if (rows.isNotEmpty()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            rows.forEach { row ->
                StatusIndicator(label = "${row.domain}: ${row.verdict}", tone = statusTone(row.tone))
                DiagnosticsDnsResponseCards(row.dnsResponses)
                androidx.compose.material3.Text(
                    text = "UDP ${row.udpAnswer} · DoH ${row.dohAnswer}",
                    style = RipDpiThemeTokens.type.monoSmall,
                    color = colors.mutedForeground,
                )
            }
        }
    }
}

@Composable
internal fun DnsIntegrityDoqRows(rows: List<DiagnosticsDnsIntegrityDoqUiModel>) {
    val colors = RipDpiThemeTokens.colors
    val spacing = RipDpiThemeTokens.spacing
    if (rows.isNotEmpty()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            rows.forEach { row ->
                StatusIndicator(
                    label =
                        stringResource(
                            R.string.diagnostics_dns_integrity_doq_label,
                            row.provider,
                            row.domain,
                            row.verdict,
                        ),
                    tone = statusTone(row.tone),
                )
                androidx.compose.material3.Text(
                    text = "${row.endpoint} · ${row.resolvedIps} · ${row.detail}",
                    style = RipDpiThemeTokens.type.monoSmall,
                    color = colors.mutedForeground,
                )
            }
        }
    }
}

@Composable
internal fun DnsIntegrityDohBootstrapRows(rows: List<DiagnosticsDohBootstrapUiModel>) {
    val colors = RipDpiThemeTokens.colors
    val spacing = RipDpiThemeTokens.spacing
    if (rows.isNotEmpty()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(spacing.xs),
        ) {
            rows.forEach { row ->
                StatusIndicator(
                    label =
                        stringResource(
                            R.string.diagnostics_dns_integrity_doh_bootstrap_label,
                            row.provider,
                            row.verdict,
                        ),
                    tone = statusTone(row.tone),
                )
                androidx.compose.material3.Text(
                    text = "${row.hostname} · ${row.detail}",
                    style = RipDpiThemeTokens.type.monoSmall,
                    color = colors.mutedForeground,
                )
            }
        }
    }
}
