package com.poyka.ripdpi.ui.screens.diagnostics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.poyka.ripdpi.R
import com.poyka.ripdpi.service.check.tlsfallback.TlsAttemptOutcome
import com.poyka.ripdpi.service.check.tlsfallback.TlsFallbackDelayMs
import com.poyka.ripdpi.service.check.tlsfallback.TlsRoundResult
import com.poyka.ripdpi.ui.components.buttons.RipDpiButton
import com.poyka.ripdpi.ui.components.buttons.RipDpiButtonVariant
import com.poyka.ripdpi.ui.screens.diagnostics.state.TlsFallbackState
import com.poyka.ripdpi.ui.screens.diagnostics.state.TlsFallbackUiState
import com.poyka.ripdpi.ui.theme.RipDpiThemeTokens

@Composable
internal fun TlsFallbackMeasurementSection(
    state: TlsFallbackUiState,
    onAction: () -> Unit,
) {
    val measuring = state.fallback == TlsFallbackState.Measuring
    RipDpiButton(
        text =
            if (measuring) {
                stringResource(
                    R.string.tls_fallback_cancel,
                )
            } else {
                stringResource(R.string.tls_fallback_measure, TlsFallbackDelayMs)
            },
        onClick = onAction,
        enabled = measuring || state.target != null,
        variant = RipDpiButtonVariant.Outline,
        modifier = Modifier.fillMaxWidth(),
    )
    when (val fallback = state.fallback) {
        is TlsFallbackState.Complete -> {
            val (baseline, delayed) = fallback.report
            RoundSummary(stringResource(R.string.tls_fallback_baseline), baseline)
            RoundSummary(stringResource(R.string.tls_fallback_delayed, TlsFallbackDelayMs), delayed)
            if (delayed.attempts.size == 1) {
                Text(
                    stringResource(
                        R.string.tls_fallback_backup,
                        stringResource(R.string.diagnostics_probe_status_skipped),
                    ),
                )
            }
            val singleTime = baseline.elapsedToSuccessMs
            val delayedTime = delayed.elapsedToSuccessMs
            if (singleTime != null && delayedTime != null) {
                Text(stringResource(R.string.tls_fallback_time_change, delayedTime - singleTime))
            }
            Text(stringResource(R.string.tls_fallback_byte_change, delayed.totalBytes() - baseline.totalBytes()))
        }

        TlsFallbackState.NetworkUnavailable -> {
            Text(stringResource(R.string.node_check_no_vantage))
        }

        TlsFallbackState.Failed -> {
            Text(stringResource(R.string.tls_fallback_error))
        }

        TlsFallbackState.Measuring, TlsFallbackState.Idle -> {
            Unit
        }
    }
}

private fun TlsRoundResult.totalBytes() = attempts.sumOf { it.sentBytes + it.receivedBytes }

@Composable
private fun RoundSummary(
    title: String,
    round: TlsRoundResult,
) {
    val type = RipDpiThemeTokens.type
    Column(verticalArrangement = Arrangement.spacedBy(RipDpiThemeTokens.spacing.xs)) {
        Text(title, modifier = Modifier.semantics { heading() }, style = type.bodyEmphasis)
        val time = round.elapsedToSuccessMs
        val winner = round.winner
        Text(
            if (time == null || winner == null) {
                stringResource(R.string.tls_fallback_no_handshake)
            } else {
                stringResource(R.string.tls_fallback_success_time, time, winner + 1)
            },
        )
        Text(stringResource(R.string.tls_fallback_connections, round.attempts.size))
        Text(
            stringResource(
                R.string.tls_fallback_bytes,
                round.attempts.sumOf {
                    it.sentBytes
                },
                round.attempts.sumOf { it.receivedBytes },
            ),
        )
        round.attempts.forEachIndexed { index, attempt ->
            val label = if (index == 0) R.string.tls_fallback_primary else R.string.tls_fallback_backup
            Column(modifier = Modifier.semantics(mergeDescendants = true) {}) {
                Text(stringResource(label, stringResource(attempt.outcome.label())))
                if (round.winner != null && round.winner != index) {
                    Text(stringResource(R.string.tls_fallback_bytes, attempt.sentBytes, attempt.receivedBytes))
                }
            }
        }
    }
}

private fun TlsAttemptOutcome.label(): Int =
    when (this) {
        TlsAttemptOutcome.Success -> R.string.diagnostics_approach_metric_success
        TlsAttemptOutcome.Timeout -> R.string.diagnostics_ip_timeout
        TlsAttemptOutcome.PeerAlert -> R.string.diagnostics_tls_hop_outcome_tls_alert
        TlsAttemptOutcome.CertificateError -> R.string.diagnostics_dpi_suite_ech_certificate_failure
        TlsAttemptOutcome.Failed -> R.string.diagnostics_replay_error_tls_handshake_failed
        TlsAttemptOutcome.Cancelled -> R.string.diagnostics_stages_cancelled
    }
