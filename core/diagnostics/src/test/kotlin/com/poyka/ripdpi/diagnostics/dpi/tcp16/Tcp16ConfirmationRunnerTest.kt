package com.poyka.ripdpi.diagnostics.dpi.tcp16

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Tcp16ConfirmationRunnerTest {
    private val target =
        Tcp16TransferAttempt(
            Tcp16TransferDirection.DOWNLOAD,
            Tcp16Stage.READ_RESPONSE,
            Tcp16TransferOutcome.STALLED,
            rxBytes = 18_432,
            peerIp = "192.0.2.1",
        )
    private val control =
        target.copy(
            outcome = Tcp16TransferOutcome.COMPLETE,
            rxBytes = 32_768,
            peerIp = "198.51.100.1",
        )

    @Test
    fun successfulRepeatAndRepeatedStallRemainDifferentObservations() =
        runTest {
            val runner = Tcp16ConfirmationRunner({ { true } }, { control })
            val success = target.copy(outcome = Tcp16TransferOutcome.COMPLETE, rxBytes = 65_536)
            val isolated = runner.confirm(runner.scope(), "target.example", target) { Tcp16RetryObservation(success) }
            assertEquals(Tcp16Confirmation(Tcp16RepeatVerdict.ISOLATED, target, success, control), isolated)
            val repeated = runner.confirm(runner.scope(), "target.example", target) { Tcp16RetryObservation(target) }
            assertEquals(Tcp16Confirmation(Tcp16RepeatVerdict.REPRODUCED, target, target, control), repeated)
        }

    @Test
    fun unavailableOrRelatedControlAndChangedTargetCannotCorroborate() =
        runTest {
            for (bad in listOf(
                control.copy(outcome = Tcp16TransferOutcome.FAILED),
                control.copy(rxBytes = 2048),
                control.copy(stage = Tcp16Stage.WRITE_REQUEST),
                control.copy(byteBasis = Tcp16ByteBasis.HTTP1_HEADERS),
                control.copy(peerIp = target.peerIp),
            )) {
                val runner = Tcp16ConfirmationRunner({ { true } }, { bad })
                val result = runner.confirm(runner.scope(), "target.example", target) { Tcp16RetryObservation(target) }
                assertEquals(Tcp16RepeatVerdict.INCONCLUSIVE, result.verdict)
                assertEquals(Tcp16RepeatReason.CONTROL_UNAVAILABLE, result.reason)
                assertEquals(bad, result.control)
            }
            val runner = Tcp16ConfirmationRunner({ { true } }, { control })
            assertEquals(
                Tcp16RepeatReason.TARGET_IDENTITY,
                runner
                    .confirm(runner.scope(), "target.example", target) {
                        Tcp16RetryObservation(target.copy(peerIp = "192.0.2.2"))
                    }.reason,
            )
            assertEquals(
                Tcp16RepeatReason.RETRY_NOT_COMPARABLE,
                runner
                    .confirm(runner.scope(), "target.example", target) {
                        Tcp16RetryObservation(target.copy(stage = Tcp16Stage.CONNECT))
                    }.reason,
            )
        }

    @Test
    fun changingScopeRetainsCompletedMeasurementsAndCannotConfirm() =
        runTest {
            var current = true
            val runner =
                Tcp16ConfirmationRunner({ { current } }, {
                    current = false
                    control
                })
            val result = runner.confirm(runner.scope(), "target.example", target) { Tcp16RetryObservation(target) }
            assertEquals(Tcp16RepeatReason.NETWORK_SCOPE, result.reason)
            assertEquals(control, result.control)
            val unknown = runner.confirm(null, "target.example", target) { error("unverifiable scope") }
            assertEquals(Tcp16RepeatReason.NETWORK_SCOPE, unknown.reason)
            assertNull(unknown.retry)
        }

    @Test
    fun retryBudgetExpiresAndCallerCancellationPropagates() =
        runTest {
            val runner = Tcp16ConfirmationRunner({ { true } }, { control })
            val result = runner.confirm(runner.scope(), "target.example", target) { awaitCancellation() }
            assertEquals(Tcp16RepeatVerdict.INCONCLUSIVE, result.verdict)
            assertNull(result.retry)
            org.junit.Assert.assertThrows(CancellationException::class.java) {
                kotlinx.coroutines.runBlocking {
                    runner.confirm(runner.scope(), "target.example", target) { throw CancellationException() }
                }
            }
        }
}
