package com.poyka.ripdpi.services

import com.poyka.ripdpi.data.runtime.state.PauseAuthorityRef
import com.poyka.ripdpi.data.runtime.state.ProfileActivationReceipt
import com.poyka.ripdpi.data.runtime.state.RuntimeActivationReceipt
import com.poyka.ripdpi.data.runtime.state.RuntimeAuthoritySnapshot
import com.poyka.ripdpi.data.runtime.state.RuntimeStopReceipt
import com.poyka.ripdpi.data.status.Mode
import com.poyka.ripdpi.service.lifecycle.controller.ServiceController
import com.poyka.ripdpi.service.lifecycle.controller.ServiceIntentArbiter
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartPreflightResult
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartRejectionReason
import com.poyka.ripdpi.service.lifecycle.controller.ServiceStartResult
import com.poyka.ripdpi.service.lifecycle.controller.reserveOwnedStop
import com.poyka.ripdpi.service.relay.model.TransportFailoverTarget

abstract class TestSynchronousServiceController : ServiceController {
    val testAuthority =
        com.poyka.ripdpi.data
            .testPauseAuthority()
    val intentArbiter = ServiceIntentArbiter(testAuthority)

    abstract fun recordStart(
        mode: Mode,
        receipt: RuntimeActivationReceipt?,
    ): ServiceStartResult

    abstract fun recordStop()

    override suspend fun captureRuntimeSnapshot() = testAuthority.snapshotAuthority()

    override suspend fun prepareStart(mode: Mode) = testAuthority.reserveStart(mode)

    override suspend fun prepareStop() = testAuthority.reserveStop()

    override suspend fun prepareStopIfCurrent(expected: RuntimeAuthoritySnapshot) =
        testAuthority.reserveStopIfCurrent(expected)

    override fun preflight(mode: Mode): ServiceStartPreflightResult = ServiceStartPreflightResult.Allowed

    override suspend fun authorizeBootPolicyStart(
        mode: Mode,
        expected: RuntimeAuthoritySnapshot,
    ): RuntimeActivationReceipt? =
        if (preflight(mode) is ServiceStartPreflightResult.Rejected) {
            null
        } else {
            intentArbiter.recovery { testAuthority.authorizeBootPolicyStart(mode, expected) }
        }

    override fun startBootPolicy(
        mode: Mode,
        receipt: RuntimeActivationReceipt,
    ) = startPrepared(mode, receipt)

    override suspend fun start(mode: Mode) = startPrepared(mode, prepareStart(mode))

    override suspend fun stop() {
        stopPrepared(prepareStop())
    }

    override fun startProfileActivation(
        mode: Mode,
        receipt: ProfileActivationReceipt,
    ): ServiceStartResult {
        val bound =
            testAuthority.bindProfileActivation(receipt, mode)
                ?: return ServiceStartResult.Rejected(mode, ServiceStartRejectionReason.Superseded)
        return startPrepared(mode, bound)
    }

    override fun startPrepared(
        mode: Mode,
        receipt: RuntimeActivationReceipt,
    ): ServiceStartResult {
        if (receipt.mode != mode) return ServiceStartResult.Rejected(mode, ServiceStartRejectionReason.Superseded)
        val lease =
            intentArbiter.dispatchExplicit(receipt)
                ?: return ServiceStartResult.Rejected(mode, ServiceStartRejectionReason.Superseded)
        if (!intentArbiter.isCurrent(lease)) {
            return ServiceStartResult.Rejected(mode, ServiceStartRejectionReason.Superseded)
        }
        val preflight = preflight(mode)
        if (preflight is ServiceStartPreflightResult.Rejected) {
            return ServiceStartResult.Rejected(mode, preflight.reason)
        }
        return recordStart(mode, receipt)
    }

    override fun stopPrepared(receipt: RuntimeStopReceipt): Boolean {
        val lease = intentArbiter.dispatchExplicit(receipt) ?: return false
        val snapshot = testAuthority.snapshotAuthority()
        if (!intentArbiter.isCurrent(lease) || snapshot.command?.commandId != receipt.commandId ||
            snapshot.reference != receipt.authority
        ) {
            return false
        }
        recordStop()
        return true
    }

    override fun finishOwnedRuntime(receipt: RuntimeActivationReceipt): Boolean {
        val stopped = testAuthority.reserveOwnedStop(receipt) ?: return false
        return stopPrepared(stopped)
    }

    override fun startForBootRecovery(
        mode: Mode,
        broadcastAction: String,
        reference: RuntimeAuthoritySnapshot,
    ) = startRecovery(mode, reference)

    override fun startForProcessDeathRecovery(
        mode: Mode,
        reference: RuntimeAuthoritySnapshot,
    ) = startRecovery(mode, reference)

    override fun restartVpnForTransportFailover(
        requestId: Long,
        expectedTarget: TransportFailoverTarget,
        reference: PauseAuthorityRef,
    ): ServiceStartResult {
        if (!intentArbiter.isDurableCurrent(reference)) {
            return ServiceStartResult.Rejected(Mode.VPN, ServiceStartRejectionReason.Superseded)
        }
        val preflight = preflight(Mode.VPN)
        if (preflight is ServiceStartPreflightResult.Rejected) {
            return ServiceStartResult.Rejected(Mode.VPN, preflight.reason)
        }
        return recordStart(Mode.VPN, null)
    }

    override fun startForDiagnostics(
        mode: Mode,
        reference: RuntimeAuthoritySnapshot,
    ) = startRecovery(mode, reference)

    override fun stopForDiagnostics(reference: RuntimeAuthoritySnapshot) {
        if (testAuthority.snapshotAuthority() == reference) recordStop()
    }

    override fun stopForDiagnosticsCompensation(reference: RuntimeAuthoritySnapshot) {
        if (testAuthority.snapshotAuthority() == reference) recordStop()
    }

    private fun startRecovery(
        mode: Mode,
        reference: RuntimeAuthoritySnapshot,
    ): ServiceStartResult {
        val receipt =
            testAuthority.authorizeRecovery(mode, reference)
                ?: return ServiceStartResult.Rejected(mode, ServiceStartRejectionReason.Superseded)
        return startPrepared(mode, receipt)
    }
}
