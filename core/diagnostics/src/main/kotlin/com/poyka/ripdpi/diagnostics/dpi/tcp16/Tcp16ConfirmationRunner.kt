package com.poyka.ripdpi.diagnostics.dpi.tcp16

import com.poyka.ripdpi.data.network.NumericIp
import inet.ipaddr.IPAddress
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

enum class Tcp16TransferDirection { DOWNLOAD, REQUEST_TRAIN }

enum class Tcp16ByteBasis { BODY, HTTP1_HEADERS }

enum class Tcp16TransferOutcome { COMPLETE, STALLED, FAILED }

data class Tcp16TransferAttempt(
    val direction: Tcp16TransferDirection,
    val stage: Tcp16Stage,
    val outcome: Tcp16TransferOutcome,
    val txBytes: Long? = null,
    val rxBytes: Long? = null,
    val txElapsedMs: Long? = null,
    val rxElapsedMs: Long? = null,
    val peerIp: String? = null,
    val byteBasis: Tcp16ByteBasis = Tcp16ByteBasis.BODY,
)

enum class Tcp16RepeatVerdict { ISOLATED, REPRODUCED, INCONCLUSIVE }

enum class Tcp16RepeatReason { NETWORK_SCOPE, TARGET_IDENTITY, CONTROL_UNAVAILABLE, RETRY_NOT_COMPARABLE }

data class Tcp16Confirmation(
    val verdict: Tcp16RepeatVerdict,
    val original: Tcp16TransferAttempt,
    val retry: Tcp16TransferAttempt?,
    val control: Tcp16TransferAttempt?,
    val reason: Tcp16RepeatReason? = null,
)

data class Tcp16RetryObservation(
    val attempt: Tcp16TransferAttempt,
    val comparable: Boolean = true,
)

class Tcp16ConfirmationRunner(
    private val scopeFactory: () -> (() -> Boolean)?,
    private val controlDownload: suspend () -> Tcp16TransferAttempt,
) {
    fun scope(): (() -> Boolean)? = scopeFactory()

    suspend fun confirm(
        scope: (() -> Boolean)?,
        targetHost: String,
        original: Tcp16TransferAttempt,
        retry: suspend () -> Tcp16RetryObservation?,
    ): Tcp16Confirmation {
        val initial = Tcp16Confirmation(Tcp16RepeatVerdict.INCONCLUSIVE, original, retry = null, control = null)
        val peer = original.peerIp?.let(NumericIp::parseAddress)
        return when {
            scope == null || !scope() -> {
                initial.copy(reason = Tcp16RepeatReason.NETWORK_SCOPE)
            }

            peer == null -> {
                initial.copy(reason = Tcp16RepeatReason.TARGET_IDENTITY)
            }

            original.outcome != Tcp16TransferOutcome.STALLED -> {
                initial.copy(reason = Tcp16RepeatReason.RETRY_NOT_COMPARABLE)
            }

            else -> {
                val observation = boundedAttempt(RetryBudgetMs, retry)
                val measured = initial.copy(retry = observation?.attempt)
                measured.checkControl(scope, targetHost, peer, observation)
            }
        }
    }

    private suspend fun Tcp16Confirmation.checkControl(
        scope: () -> Boolean,
        targetHost: String,
        peer: IPAddress,
        observation: Tcp16RetryObservation?,
    ): Tcp16Confirmation =
        when {
            !scope() -> {
                copy(reason = Tcp16RepeatReason.NETWORK_SCOPE)
            }

            targetHost.trimEnd('.').equals(ControlHost, ignoreCase = true) -> {
                copy(reason = Tcp16RepeatReason.CONTROL_UNAVAILABLE)
            }

            else -> {
                val result = copy(control = boundedAttempt(ControlBudgetMs, controlDownload))
                if (scope()) {
                    result.compare(peer, observation)
                } else {
                    result.copy(reason = Tcp16RepeatReason.NETWORK_SCOPE)
                }
            }
        }

    private fun Tcp16Confirmation.compare(
        peer: IPAddress,
        observation: Tcp16RetryObservation?,
    ): Tcp16Confirmation {
        val target = observation?.attempt
        val sameMeasurement = target?.direction == original.direction && target.byteBasis == original.byteBasis
        return when {
            control?.isIndependentControl(peer) != true -> {
                copy(reason = Tcp16RepeatReason.CONTROL_UNAVAILABLE)
            }

            target == null -> {
                copy(reason = Tcp16RepeatReason.RETRY_NOT_COMPARABLE)
            }

            target.peerIp?.let(NumericIp::parseAddress) != peer -> {
                copy(reason = Tcp16RepeatReason.TARGET_IDENTITY)
            }

            !observation.comparable || !sameMeasurement -> {
                copy(reason = Tcp16RepeatReason.RETRY_NOT_COMPARABLE)
            }

            target.outcome == Tcp16TransferOutcome.COMPLETE -> {
                copy(verdict = Tcp16RepeatVerdict.ISOLATED)
            }

            target.outcome == Tcp16TransferOutcome.STALLED && target.stage == original.stage -> {
                copy(verdict = Tcp16RepeatVerdict.REPRODUCED)
            }

            else -> {
                copy(reason = Tcp16RepeatReason.RETRY_NOT_COMPARABLE)
            }
        }
    }

    private fun Tcp16TransferAttempt.isIndependentControl(target: IPAddress): Boolean {
        val remote = peerIp?.let(NumericIp::parseAddress) ?: return false
        val completeBody = byteBasis == Tcp16ByteBasis.BODY && rxBytes == ControlBodyBytes
        val completedRead = stage == Tcp16Stage.READ_RESPONSE && outcome == Tcp16TransferOutcome.COMPLETE
        return remote != target && direction == Tcp16TransferDirection.DOWNLOAD && completeBody && completedRead
    }

    private suspend fun <T> boundedAttempt(
        budgetMs: Long,
        attempt: suspend () -> T?,
    ): T? =
        try {
            withTimeoutOrNull(budgetMs) { attempt() }
        } catch (_: IOException) {
            null
        }

    companion object {
        const val ControlBodyBytes = 32_768L
        const val ControlHost = "speed.cloudflare.com"
        private const val RetryBudgetMs = 12_000L
        private const val ControlBudgetMs = 6_000L
    }
}
