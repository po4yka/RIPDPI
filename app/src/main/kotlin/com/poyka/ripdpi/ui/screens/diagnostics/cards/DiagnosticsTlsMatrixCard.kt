package com.poyka.ripdpi.ui.screens.diagnostics.cards

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.text.BidiFormatter
import androidx.core.text.TextDirectionHeuristicsCompat
import com.poyka.ripdpi.R
import com.poyka.ripdpi.diagnostics.model.probe.tls.TlsMatrixCell
import com.poyka.ripdpi.diagnostics.model.probe.tls.TlsMatrixStatus
import com.poyka.ripdpi.ui.components.cards.RipDpiCard
import com.poyka.ripdpi.ui.feature.diagnostics.model.TlsMatrixResultUiModel
import com.poyka.ripdpi.ui.theme.state.RipDpiCardVariant

@Composable
internal fun TlsMatrixResultsCard(result: TlsMatrixResultUiModel) {
    val bidi = BidiFormatter.getInstance(LocalLayoutDirection.current == LayoutDirection.Rtl)
    RipDpiCard(variant = RipDpiCardVariant.Tonal) {
        TlsHopHeading(stringResource(R.string.diagnostics_tls_matrix_title))
        TlsHopText(stringResource(matrixSummary(result.evidence.status)))
        result.evidence.cells.chunked(2).forEachIndexed { addressIndex, cells ->
            val address = result.local?.addresses?.get(addressIndex)
            TlsHopHeading(
                address?.let { bidi.unicodeWrap(it, TextDirectionHeuristicsCompat.LTR) }
                    ?: stringResource(R.string.diagnostics_tls_matrix_address, addressIndex + 1),
            )
            cells.forEachIndexed { nameIndex, cell ->
                val role =
                    if (nameIndex == 0) {
                        R.string.diagnostics_tls_hop_control_sni
                    } else {
                        R.string.diagnostics_tls_hop_test_sni
                    }
                val localName = result.local?.names?.get(nameIndex)
                val name =
                    localName?.let { bidi.unicodeWrap(it, TextDirectionHeuristicsCompat.LTR) } ?: stringResource(role)
                TlsHopText(stringResource(R.string.diagnostics_tls_matrix_cell, name, stringResource(matrixCell(cell))))
            }
        }
        if (result.evidence.cells.any { it != TlsMatrixCell.OK && it != TlsMatrixCell.NOT_RUN }) {
            TlsHopText(stringResource(R.string.diagnostics_tls_matrix_limit))
        }
    }
}

@StringRes
private fun matrixCell(cell: TlsMatrixCell): Int =
    when (cell) {
        TlsMatrixCell.OK -> R.string.diagnostics_matrix_stage_ok
        TlsMatrixCell.CERTIFICATE_ERROR -> R.string.diagnostics_dpi_suite_ech_certificate_failure
        TlsMatrixCell.CONNECT_ERROR -> R.string.diagnostics_error_connect_failure
        TlsMatrixCell.TLS_ERROR -> R.string.diagnostics_replay_error_tls_handshake_failed
        TlsMatrixCell.TIMEOUT -> R.string.diagnostics_ip_timeout
        TlsMatrixCell.NOT_RUN -> R.string.diagnostics_matrix_stage_not_run
    }

@StringRes
private fun matrixSummary(status: TlsMatrixStatus): Int =
    when (status) {
        TlsMatrixStatus.ALL_OK -> R.string.diagnostics_tls_matrix_all_ok
        TlsMatrixStatus.NAME_PATTERN -> R.string.diagnostics_tls_matrix_name_pattern
        TlsMatrixStatus.ADDRESS_PATTERN -> R.string.diagnostics_tls_matrix_address_pattern
        TlsMatrixStatus.MIXED -> R.string.diagnostics_tls_matrix_mixed
        TlsMatrixStatus.INCONCLUSIVE -> R.string.diagnostics_tls_hop_inconclusive
        TlsMatrixStatus.UNSUPPORTED -> R.string.diagnostics_tls_hop_unsupported
        TlsMatrixStatus.CANCELLED -> R.string.diagnostics_tls_hop_cancelled
    }
