package com.poyka.ripdpi.ui.feature.diagnostics.network

import androidx.annotation.StringRes
import com.poyka.ripdpi.R
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16ByteBasis
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16Confirmation
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16ConfirmationRunner
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16RepeatReason
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16RepeatVerdict
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16Stage
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16TransferAttempt
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16TransferDirection
import com.poyka.ripdpi.diagnostics.dpi.tcp16.Tcp16TransferOutcome
import com.poyka.ripdpi.platform.StringResolver

internal fun String.withTransferEvidence(
    transfer: Tcp16TransferAttempt?,
    confirmation: Tcp16Confirmation?,
    strings: StringResolver,
): String =
    buildList {
        add(this@withTransferEvidence)
        if (confirmation != null) {
            add(strings.getString(confirmation.verdict.labelRes()))
            confirmation.reason?.let { add(strings.getString(it.labelRes())) }
            add(
                confirmation.original.attemptLabel(
                    strings.getString(R.string.diagnostics_tcp16_initial_attempt),
                    strings,
                ),
            )
            add(confirmation.retry.attemptLabel(strings.getString(R.string.diagnostics_tcp16_repeat_attempt), strings))
            val controlLabel =
                strings.getString(
                    R.string.diagnostics_tcp16_control,
                    Tcp16ConfirmationRunner.ControlHost,
                    Tcp16ConfirmationRunner.ControlBodyBytes / BytesPerKibibyte,
                )
            add(confirmation.control.attemptLabel(controlLabel, strings))
        } else if (transfer != null) {
            add(transfer.attemptLabel(strings.getString(R.string.diagnostics_tcp16_initial_attempt), strings))
        }
    }.joinToString("\n")

private fun Tcp16TransferAttempt?.attemptLabel(
    label: String,
    strings: StringResolver,
): String {
    val missing = strings.getString(R.string.diagnostics_value_na)
    if (this == null) return "$label · $missing"
    val directionLabel =
        when (direction) {
            Tcp16TransferDirection.DOWNLOAD -> R.string.diagnostics_telegram_download
            Tcp16TransferDirection.REQUEST_TRAIN -> R.string.diagnostics_tcp16_request_train
        }
    val basis =
        when (byteBasis) {
            Tcp16ByteBasis.BODY -> R.string.diagnostics_tcp16_basis_body
            Tcp16ByteBasis.HTTP1_HEADERS -> R.string.diagnostics_tcp16_basis_headers
        }
    val counts =
        strings.getString(
            R.string.diagnostics_tcp16_tx_rx,
            txBytes?.let { strings.getString(R.string.diagnostics_tcp16_bytes, it) } ?: missing,
            txElapsedMs?.let { strings.getString(R.string.diagnostics_transfer_ms, it) } ?: missing,
            rxBytes?.let { strings.getString(R.string.diagnostics_tcp16_bytes, it) } ?: missing,
            rxElapsedMs?.let { strings.getString(R.string.diagnostics_transfer_ms, it) } ?: missing,
        )
    return listOf(
        label,
        strings.getString(directionLabel),
        strings.getString(stage.labelRes()),
        strings.getString(outcome.labelRes()),
    ).joinToString(" · ") +
        "\n${strings.getString(basis)} · $counts"
}

@StringRes
private fun Tcp16RepeatVerdict.labelRes(): Int =
    when (this) {
        Tcp16RepeatVerdict.ISOLATED -> R.string.diagnostics_tcp16_isolated_stall
        Tcp16RepeatVerdict.REPRODUCED -> R.string.diagnostics_tcp16_reproduced_stall
        Tcp16RepeatVerdict.INCONCLUSIVE -> R.string.diagnostics_matrix_inconclusive
    }

@StringRes
private fun Tcp16RepeatReason.labelRes(): Int =
    when (this) {
        Tcp16RepeatReason.NETWORK_SCOPE -> R.string.diagnostics_tcp16_network_scope
        Tcp16RepeatReason.TARGET_IDENTITY -> R.string.diagnostics_tcp16_target_identity
        Tcp16RepeatReason.CONTROL_UNAVAILABLE -> R.string.diagnostics_tcp16_control_unavailable
        Tcp16RepeatReason.RETRY_NOT_COMPARABLE -> R.string.diagnostics_tcp16_retry_not_comparable
    }

@StringRes
private fun Tcp16Stage.labelRes(): Int =
    when (this) {
        Tcp16Stage.SETUP -> R.string.diagnostics_tcp16_setup
        Tcp16Stage.CONNECT -> R.string.diagnostics_stages_tcp
        Tcp16Stage.TLS_HANDSHAKE -> R.string.diagnostics_stages_tls
        Tcp16Stage.WRITE_REQUEST -> R.string.diagnostics_tcp16_write_request
        Tcp16Stage.READ_RESPONSE -> R.string.diagnostics_tcp16_read_response
    }

@StringRes
private fun Tcp16TransferOutcome.labelRes(): Int =
    when (this) {
        Tcp16TransferOutcome.COMPLETE -> R.string.diagnostics_tool_state_complete
        Tcp16TransferOutcome.STALLED -> R.string.diagnostics_telegram_status_stalled
        Tcp16TransferOutcome.FAILED -> R.string.diagnostics_tool_state_failed
    }

private const val BytesPerKibibyte = 1024
