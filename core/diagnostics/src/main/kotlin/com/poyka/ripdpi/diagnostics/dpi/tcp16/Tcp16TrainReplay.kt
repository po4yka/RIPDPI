package com.poyka.ripdpi.diagnostics.dpi.tcp16

import okhttp3.HttpUrl
import okhttp3.TlsVersion

internal class TrainPlan(
    val url: HttpUrl,
    val host: String,
    val randomHost: Boolean,
) {
    val requests = mutableListOf<Tcp16FatHeaderRequest>()
}

internal class TrainRun(
    val result: Tcp16ProbeResult,
    val version: TlsVersion?,
) {
    fun comparableTo(first: TrainRun): Tcp16RetryObservation? {
        val observed = result.transfer ?: return null
        val original = first.result
        val samePeer = observed.peerIp != null && observed.peerIp == original.transfer?.peerIp
        val sameConnection = samePeer && version == first.version && result.connectionCount == 1
        val comparable =
            sameConnection && observed.txBytes != null &&
                (observed.outcome != Tcp16TransferOutcome.STALLED || sameStop(original))
        return Tcp16RetryObservation(observed, comparable)
    }

    private fun sameStop(original: Tcp16ProbeResult): Boolean {
        val sameStage = result.failedStage == Tcp16Stage.READ_RESPONSE && result.failedStage == original.failedStage
        val sameEnd = result.stallEndMode == original.stallEndMode && result.bytesAtStall == original.bytesAtStall
        val sameBytes =
            result.completedPaddingBytes == original.completedPaddingBytes &&
                result.transfer?.txBytes == original.transfer?.txBytes
        return sameStage && sameEnd && sameBytes
    }
}

internal fun Tcp16Verdict.outcome(): Tcp16TransferOutcome =
    when (this) {
        Tcp16Verdict.OK -> Tcp16TransferOutcome.COMPLETE
        Tcp16Verdict.PADDED_TRAIN_INTERRUPTED -> Tcp16TransferOutcome.STALLED
        else -> Tcp16TransferOutcome.FAILED
    }
