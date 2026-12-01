package com.poyka.ripdpi.service.testsupport

import com.poyka.ripdpi.data.runtime.PauseIntentAuthority
import com.poyka.ripdpi.data.runtime.state.RuntimeAppliedIntent
import com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.service.lifecycle.controller.ServiceDispatchLease
import com.poyka.ripdpi.service.lifecycle.controller.ServiceIntentArbiter
import com.poyka.ripdpi.service.lifecycle.controller.ServiceShellDelegate

/** A real checked command captured before delivery; delayed delivery never reserves newer authority. */
internal class TestCapturedServiceCommand private constructor(
    private val lease: ServiceDispatchLease,
    private val activation: RuntimeAppliedIntent?,
    private val stop: RuntimeAuthoritySnapshot?,
) {
    fun deliver(
        shell: ServiceShellDelegate,
        action: String,
        startId: Int,
    ): Int =
        shell.onStartCommand(
            action,
            startId,
            explicitUserIntentGeneration = lease.processGeneration,
            durableReference = lease.durable.authority,
            activation = activation,
            stopSnapshot = stop,
        )

    companion object {
        fun start(
            authority: PauseIntentAuthority,
            arbiter: ServiceIntentArbiter,
            mode: Mode,
        ): TestCapturedServiceCommand {
            val receipt = authority.reserveStart(mode)
            val lease = checkNotNull(arbiter.dispatchExplicit(receipt))
            return TestCapturedServiceCommand(lease, RuntimeAppliedIntent.Activation(receipt), null)
        }

        fun stop(
            authority: PauseIntentAuthority,
            arbiter: ServiceIntentArbiter,
        ): TestCapturedServiceCommand {
            val receipt = authority.reserveStop()
            val lease = checkNotNull(arbiter.dispatchExplicit(receipt))
            return TestCapturedServiceCommand(lease, null, authority.snapshotAuthority())
        }
    }
}
